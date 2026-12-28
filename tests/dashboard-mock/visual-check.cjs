// Optional browser QA; not part of node --test. Set PLAYWRIGHT_MODULE if not installed locally.
'use strict';
const {chromium} = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const base = process.env.MOCK_URL || 'http://127.0.0.1:8787';
const output = path.resolve(__dirname, '../../docs/design/screens');
// Performance budgets (ROADMAP: CLS/INP in CI, web.dev thresholds). CLS < 0.1 is the
// web.dev "good" band. INP < 200ms is the web.dev "good" band; per web.dev methodology
// INP is a field metric at p75 across interactions, so the gate below uses the p75 of
// the scripted samples (at n=13-15 samples p95 == max, so p95 would let one
// load-sensitive handler decide pass/fail) while p95 and the max are still reported.
// These scripted samples are not field data. TARGET_MIN_PX: WCAG 2.2 SC 2.5.8 (AA) floor is 24px and the
// dashboard mobile design goal is 44px; 40px flags anything under the goal with a little
// tolerance — report-only for non-primary controls, failing for primary ones (button /
// [role=switch] / input / select), where the documented allowance is zero.
const CLS_BUDGET = 0.1, INP_BUDGET_MS = 200, TARGET_MIN_PX = 40;
// ---- Lite/full parity gate (ROADMAP: "Lite/full performance parity gate and
// edition-aware lazy init", harness half). The SAME budget measurements below
// (per-view overflow/CLS/targets, scripted INP, the 60 s poll budget) run under
// BOTH editions on the same mock phone and are reported side by side in
// perf.editions + perf.parity. Each edition must pass the absolute budgets on
// its own, and Lite must not drift from Full beyond these declared margins:
//   INP p75:  lite <= full * 1.5 + 25ms. Clean-run p75 baselines measured on
//     this harness are 72-136ms with single-sample contention spikes to
//     208-224ms (waves 11-12), so back-to-back runs on one machine differ by
//     tens of ms from CPU contention alone; 1.5x + 25ms fixed slack absorbs
//     that noise while still catching a Lite-only regression when Full is
//     fast (full 100ms -> lite limit 175ms, inside the 200ms absolute budget;
//     the absolute budget gates separately when Full itself is slow).
//   CLS max:  lite <= full + 0.05 (half the 0.1 budget). Warm clsMax baselines
//     are <=0.0124 and Lite serves a SMALLER catalog payload, so >0.05 growth
//     is a real layout shift, not decode jitter (views are warmed up first).
//   Poll total (60 s Overview window): lite <= full + 6. Honest boundary
//     jitter from the POLL cadences already derived below: the window edge can
//     capture one extra tick per family versus the other run — page tick =
//     settings+overview (2), dock tick = overview+backup/status (2) plus at
//     most one sub-tick fetch (update/ha fire on 1-in-6 / 1-in-3 dock ticks),
//     cluster tick (1) = 6 worst case. The absolute per-edition caps
//     (pollCaps/totalCap) gate simultaneously, so this margin only has to
//     absorb alignment, not hide a new poller.
// Edition switch mechanism (what the real dashboard reads): GET /api/settings
// carries `edition` (Dashboard.kt settings()) — consumed by the boot-snapshot
// keying (noteBootSettings -> bootEdition / ps.bootEdition) — GET /api/status
// carries it too, GET /api/cluster/edition reports {mode} for the cluster UI
// card, and catalog filtering is server-side (Dashboard.modules() serves
// apps.catalogFor(cfg.editionMode)). The mock mirrors all of it in server.cjs
// (editionSettings/editionModules; default Full, so older runs are unchanged),
// so the harness switches edition with the real POST /api/cluster/edition on
// a throwaway bootstrap login, verifies settings.edition, then measures in a
// fresh context (no cross-edition localStorage snapshot reuse).
const PARITY_INP_FACTOR = 1.5, PARITY_INP_SLACK_MS = 25, PARITY_CLS_SLACK = 0.05, PARITY_POLL_TOTAL_MARGIN = 6;
// ---- SWR warm gate (ROADMAP: "Paint before boot finishes", deferred harness
// part). A warm-profile load must paint the overview from the boot snapshot
// (ps.bootSnap.v1, seeded through the real save path) BEFORE the revalidating
// /api/overview resolves, within SWR_PAINT_BUDGET_MS of the navigation
// responseStart (commit proxy, performance.now timeline). Probe on this
// machine measured ~155ms nav-start-to-paint (~130ms after responseStart)
// with an 800ms-delayed overview, so 400ms leaves >2x headroom for CI noise
// while still proving paint is not serialized behind the network.
const SWR_PAINT_BUDGET_MS = 400, SWR_OVERVIEW_DELAY_MS = 800;
(async () => {
  fs.mkdirSync(output, {recursive: true});
  const browser = await chromium.launch({executablePath: process.env.CHROME_PATH || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox']});
  // Switch the mock phone's edition through the real dashboard contract, on a
  // throwaway bootstrap login, and verify the payload the dashboard reads
  // (GET /api/settings `edition`). Also clears server-side ui prefs and the
  // sshPort/appsDns the previous run's interactions changed, so the measured
  // run starts from the same baseline a fresh mock would give it.
  async function switchEdition(mode) {
    const boot = await browser.newContext({viewport: {width: 1440, height: 1000}, colorScheme: 'dark', reducedMotion: 'reduce'});
    try {
      const bp = await boot.newPage();
      await bp.goto(base);
      await bp.locator('#password').fill('demo');
      await bp.locator('#loginForm button[type=submit]').click();
      await bp.locator('#ovServices .item').first().waitFor();
      const r = await bp.evaluate(async m => {
        const hdrs = {'Content-Type': 'application/json', 'X-PhoneServer-Request': '1'};
        const set = await fetch('/api/cluster/edition', {method: 'POST', headers: hdrs, body: JSON.stringify({mode: m})});
        const setBody = await set.json().catch(() => ({}));
        await fetch('/api/ui/prefs', {method: 'DELETE', headers: {'X-PhoneServer-Request': '1'}}).catch(() => {});
        await fetch('/api/settings', {method: 'POST', headers: hdrs, body: JSON.stringify({sshPort: 8022, appsDns: ''})}).catch(() => {});
        const s = await (await fetch('/api/settings')).json().catch(() => ({}));
        return {status: set.status, mode: setBody.mode, settingsEdition: s.edition};
      }, mode);
      assert.equal(r.settingsEdition, mode, `mock did not switch to ${mode} edition via POST /api/cluster/edition: ${JSON.stringify(r)}`);
      assert.equal(r.mode, mode, `cluster/edition did not confirm ${mode}: ${JSON.stringify(r)}`);
    } finally { await boot.close(); }
  }
  // One full measurement pass for one edition: the original single-edition
  // harness body, unchanged except that screenshots are written only for the
  // Full pass (tracked full-edition artifacts must not be overwritten by the
  // Lite pass) and steps whose target control does not exist in this edition
  // are skipped and recorded (perf.inp.skippedInteractions) instead of
  // timing out — Lite's catalog hides the installed full-edition apps, so
  // there is no updateMod control to click there.
  async function runEdition(edition, {shots}) {
    const issues = [], measurements = [], targetOffenders = [], inpSkipped = [];
    await switchEdition(edition);
    const context = await browser.newContext({viewport: {width: 1440, height: 1000}, colorScheme: 'dark', reducedMotion: 'reduce'});
    const page = await context.newPage();
    page.on('pageerror', e => issues.push(e.message));
    page.on('response', r => { if (r.status() >= 400 && r.status() !== 401) issues.push(`${r.status()} ${r.url()}`); });
    await page.goto(base);
    await page.locator('#password').fill('demo'); await page.locator('#loginForm button[type=submit]').click();
    await page.locator('#ovServices .item').first().waitFor();
    // Install the CLS + event-timing observers once (this SPA never reloads per view, so
    // the CLS counter is reset before each view below and the value reported per view is
    // that view's settle shift). Where an API is unavailable the flags stay false and the
    // measurements record null honestly instead of a fabricated zero.
    await page.evaluate(() => {
      window.__cls = 0; window.__clsSupported = false;
      try {
        new PerformanceObserver(list => { for (const e of list.getEntries()) if (!e.hadRecentInput) window.__cls += e.value; })
          .observe({type: 'layout-shift', buffered: true});
        window.__clsSupported = true;
      } catch (e) {}
      window.__events = []; window.__eventStamps = []; window.__eventSupported = false; window.__inpMark = 'unmarked';
      // Record the scripted-interaction marker (window.__inpMark, set from Node before
      // each scripted step), the event target, startTime and processingStart alongside
      // duration. The observer callback runs async — often after Node has already
      // stamped the NEXT step (e.g. the Ctrl+k entries arrive marked as the following
      // fill) — so a capture-phase stamp listener also records the mark synchronously
      // at dispatch; Node pairs entries to stamps by name + startTime ≈ timeStamp and
      // reports the stamp's mark (the collected mark is kept as collectedMark).
      // processingStart-startTime separates "main thread was busy before the handler ran"
      // from handler+render work inside duration.
      const describe = t => {
        if (!t) return '';
        try { return (t.tagName || '').toLowerCase() + (t.id ? '#' + t.id : '')
          + (t.getAttribute?.('data-act') ? `[data-act=${t.getAttribute('data-act')}]` : '')
          + (t.getAttribute?.('data-ssh-tab') ? `[data-ssh-tab=${t.getAttribute('data-ssh-tab')}]` : '')
          + (t.getAttribute?.('aria-label') ? `[aria-label=${t.getAttribute('aria-label')}]` : '');
        } catch (err) { return ''; }
      };
      const stamp = e => { window.__eventStamps.push({name: e.type, t: e.timeStamp, mark: window.__inpMark || 'unmarked', target: describe(e.target)}); };
      for (const type of ['click', 'keydown', 'keypress']) addEventListener(type, stamp, {capture: true, passive: true});
      const collect = list => { for (const e of list.getEntries()) {
        window.__events.push({name: e.name, duration: e.duration, startTime: e.startTime,
          processingStart: e.processingStart, mark: window.__inpMark || 'unmarked', target: describe(e.target)});
      } };
      try { new PerformanceObserver(collect).observe({type: 'event', durationThreshold: 0, buffered: true}); window.__eventSupported = true; }
      catch (e) { try { new PerformanceObserver(collect).observe({type: 'event', buffered: true}); window.__eventSupported = true; } catch (e2) {} }
    });
    // Generate a tiny, valid video fixture once, using Chrome's built-in encoder.
    const sample = path.join(__dirname, 'sample.webm');
    if (!fs.existsSync(sample)) {
      const data = await page.evaluate(async () => {
        const canvas = document.createElement('canvas'); canvas.width = 160; canvas.height = 120;
        const ctx = canvas.getContext('2d'), stream = canvas.captureStream(5), recorder = new MediaRecorder(stream, {mimeType: 'video/webm;codecs=vp8'}), chunks = [];
        const done = new Promise(resolve => { recorder.ondataavailable = e => chunks.push(e.data); recorder.onstop = async () => resolve(Array.from(new Uint8Array(await new Blob(chunks).arrayBuffer()))); });
        recorder.start();
        for (let i = 0; i < 10; i++) { ctx.fillStyle = '#18191e'; ctx.fillRect(0, 0, 160, 120); ctx.fillStyle = '#a6a2ff'; ctx.fillRect(i * 12, 40, 24, 24); ctx.font = '12px sans-serif'; ctx.fillText('Demo camera', 30, 100); await new Promise(r => setTimeout(r, 200)); }
        recorder.stop(); const data = await done; stream.getTracks().forEach(t => t.stop()); return data;
      }); fs.writeFileSync(sample, Buffer.from(data));
    }
    // Every routable view in the page, in markup order — a new section joins the matrix for free.
    // Routable = has a hash route: a POLL key, a registerPage() call, or a POLL.<id> assignment
    // (route() falls back to overview for anything else, e.g. the unregistered vault section).
    // Strip JS block comments and HTML comments before parsing: the "How to add a
    // page" guide comment quotes <section data-view="..."> / registerPage('...')
    // examples, which must not be mistaken for real views or routes.
    const dashHtml = fs.readFileSync(path.resolve(__dirname, '../../app/src/main/assets/dashboard.html'), 'utf8')
      .replace(/\/\*[\s\S]*?\*\//g, '').replace(/<!--[\s\S]*?-->/g, '');
    const routable = new Set([
      ...dashHtml.match(/const POLL = \{([^}]*)\}/)[1].matchAll(/([A-Za-z][\w-]*)\s*:/g),
      ...dashHtml.matchAll(/registerPage\('([^']+)'/g),
      ...dashHtml.matchAll(/POLL\.([A-Za-z][\w-]*) =/g),
    ].map(m => m[1]));
    const sections = [...new Set([...dashHtml.matchAll(/<section data-view="([^"]+)"/g)].map(m => m[1]))];
    const pages = sections.filter(s => routable.has(s));
    const skipped = sections.filter(s => !routable.has(s));
    if (skipped.length) console.log(`views without a hash route, skipped: ${skipped.join(', ')}`);
    assert.ok(pages.length >= 12, `expected the full routable view list from dashboard.html, got ${pages.length}`);
    // Warm-up pass: visit every view once so fonts/icons/media are decoded and each view
    // has rendered at its final size. The measured passes below then gate steady-state
    // navigation/render stability (the regression signal). First-render ("cold") shift is
    // recorded in perf.coldCls instead of being asserted: in a rapid hash cycle it also
    // absorbs late shifts from the previous view, so per-view gating on it is attribution
    // noise — isolated cold probes on 2026-12-15 measured cluster 0.0 cold in isolation
    // vs 0.44 in-cycle, and camera 0.37 cold (its grid resizes when frames arrive) vs 0.0
    // warm. Cold values stay visible in the report; reserving media dimensions to bring
    // them under budget is dashboard work, tracked via perf.coldMax.
    const coldCls = [];
    for (const tab of pages) {
      await page.evaluate(() => { window.__cls = 0; });
      await page.evaluate(t => { location.hash = t; }, tab);
      await page.waitForTimeout(tab === 'cameras' || tab === 'camera' ? 900 : 220);
      coldCls.push({tab, cls: await page.evaluate(() => window.__clsSupported ? +window.__cls.toFixed(4) : null)});
    }
    const viewports = [
      {name: 'desktop', shot: 'desktop', width: 1440, height: 1000},
      {name: 'mobile', shot: 'mobile', width: 390, height: 844},
      {name: 'mobile360', shot: 'mobile360', width: 360, height: 800},
      {name: 'mobile320', shot: null, width: 320, height: 568},
    ];
    for (const vp of viewports) {
      await page.setViewportSize({width: vp.width, height: vp.height});
      for (const theme of ['dark', 'light']) {
        await page.evaluate(t => setThemeMode(t), theme);
        for (const tab of pages) {
          await page.evaluate(() => { window.__cls = 0; });
          await page.evaluate(t => { location.hash = t; }, tab);
          await page.waitForTimeout(tab === 'cameras' || tab === 'camera' ? 900 : 220);
          await page.locator(`[data-view="${tab}"]`).waitFor({state: 'visible'});
          const measure = await page.evaluate(() => ({width: innerWidth, scrollWidth: document.documentElement.scrollWidth, error: document.querySelector('#loadStatus').textContent,
            clsSupported: window.__clsSupported, cls: window.__clsSupported ? +window.__cls.toFixed(4) : null}));
          const entry = {edition, tab, mobile: vp.width < 861, viewport: vp.name, theme, ...measure};
          // WCAG target sizes at mobile viewports (dark pass only — theme does not change
          // geometry): visible interactive elements under TARGET_MIN_PX in either dimension.
          // Inline prose links (display:inline or inside a paragraph) are text, not targets.
          if (vp.width < 861 && theme === 'dark') {
            entry.targets = await page.evaluate(min => {
              const small = [];
              for (const el of document.querySelectorAll('button, a[href], input, select, textarea, [role="switch"], [role="tab"]')) {
                if (el.type === 'hidden') continue;
                const r = el.getBoundingClientRect();
                if (!r.width || !r.height) continue;
                const cs = getComputedStyle(el);
                if (cs.display === 'none' || cs.visibility === 'hidden') continue;
                if (el.tagName === 'A' && (cs.display === 'inline' || el.closest('p'))) continue;
                if (r.width >= min && r.height >= min) continue;
                // Native checkbox/radio: the 44px touch target is the enclosing label row
                // (label.check min-height 44px) per ui-overflow.test.cjs contract; measure the label.
                if (el.type === 'checkbox' || el.type === 'radio') {
                  const lab = el.closest('label');
                  if (lab) {
                    const lr = lab.getBoundingClientRect();
                    if (lr.width >= min && lr.height >= min) continue;
                  }
                  // No enclosing label: native control stays 20px by design; count as non-primary
                  // so the label/row contract is enforced by ui-overflow tests, not this size gate.
                  small.push({tag: el.tagName.toLowerCase(), id: el.id || '', label: (el.getAttribute('aria-label') || el.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 40),
                    w: Math.round(r.width), h: Math.round(r.height), primary: false});
                  continue;
                }
                small.push({tag: el.tagName.toLowerCase(), id: el.id || '', label: (el.getAttribute('aria-label') || el.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 40),
                  w: Math.round(r.width), h: Math.round(r.height), primary: el.matches('button, [role="switch"], input, select')});
              }
              small.sort((a, b) => a.w * a.h - b.w * b.h);
              return {count: small.length, primaryCount: small.filter(x => x.primary).length, worst: small.slice(0, 5)};
            }, TARGET_MIN_PX);
            entry.targets.worst.filter(w => w.primary).forEach(w => targetOffenders.push({edition, tab, viewport: vp.name, ...w}));
            if (entry.targets.primaryCount) issues.push(JSON.stringify({tab, viewport: vp.name, theme, smallPrimaryTargets: entry.targets.primaryCount, worst: entry.targets.worst.filter(w => w.primary)}));
          }
          measurements.push(entry);
          if (measure.scrollWidth > measure.width || measure.error) issues.push(JSON.stringify({tab, viewport: vp.name, theme, ...measure}));
          if (measure.cls !== null && measure.cls >= CLS_BUDGET) issues.push(JSON.stringify({tab, viewport: vp.name, theme, cls: measure.cls, budget: `CLS < ${CLS_BUDGET}`}));
          // Representative screens (desktop + 390px); every view still receives overflow/runtime checks above at all viewports.
          if (shots && vp.shot && ['overview', 'modules', 'files', 'cluster', 'settings', 'ai', 'ssh'].includes(tab)) await page.screenshot({path: path.join(output, `${tab}-${vp.shot}-${theme}.png`)});
        }
      }
    }
    // Drawer scenario: scroll the page down first, then open the sidebar and prove it
    // lands inside the viewport with its first link usable (the scroll-reset wave).
    // From here on, event-timing samples belong to the scripted interactions only.
    // INP attribution: stamp window.__inpMark before each scripted step so every
    // collected event carries the interaction that produced it (grouped per step in
    // perf.inp.samplesByInteraction). Marking only — no settle waits are added here,
    // so the measured interactions run exactly as before.
    const inpMark = async name => { await page.evaluate(n => { window.__inpMark = n; }, name); };
    const inpFlush = async () => { await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))); };
    await page.evaluate(() => { window.__events = []; window.__eventStamps = []; window.__inpMark = 'unmarked'; });
    await page.setViewportSize({width: 390, height: 844});
    await page.evaluate(() => { location.hash = 'overview'; setThemeMode('dark'); window.scrollTo(0, 600); });
    await page.waitForTimeout(300);
    await inpMark('drawer.navToggle.click');
    await page.locator('#navToggle').click();
    assert.equal(await page.locator('#navToggle').getAttribute('aria-expanded'), 'true');
    const sidebarBox = await page.locator('#sidebar').boundingBox();
    assert.ok(sidebarBox, 'sidebar has no bounding box while the drawer is open');
    assert.ok(sidebarBox.x >= -1 && sidebarBox.x + sidebarBox.width <= 390 + 1, `sidebar escapes the viewport: ${JSON.stringify(sidebarBox)}`);
    const firstLink = page.locator('#sidebar .nav a').first();
    await firstLink.waitFor({state: 'visible'});
    assert.ok(await firstLink.isVisible(), 'first nav link is not visible in the open drawer');
    const linkBox = await firstLink.boundingBox();
    assert.ok(linkBox && linkBox.x >= -1 && linkBox.x + linkBox.width <= 390 + 1, `first nav link escapes the viewport: ${JSON.stringify(linkBox)}`);
    if (shots) await page.screenshot({path: path.join(output, 'navigation-mobile-dark.png')});
    await inpMark('drawer.Escape.keydown');
    await page.keyboard.press('Escape');
    await page.setViewportSize({width: 1440, height: 1000});
    await inpMark('palette.open.Control+k');
    await page.keyboard.press('Control+k');
    await inpMark('palette.fill.settings');
    await page.locator('#commandInput').fill('settings');
    if (shots) await page.screenshot({path: path.join(output, 'command-palette-dark.png')});
    await inpMark('palette.Enter.navigateSettings');
    await page.keyboard.press('Enter'); await page.waitForFunction(() => location.hash.startsWith('#settings'), null, {timeout: 15000});
    await inpMark('settings.fill.sshPort');
    await page.locator('#settingsSshPort').fill('2222');
    await inpMark('settings.fill.appsDns');
    await page.locator('#settingsAppsDns').fill('1.1.1.1, 9.9.9.9');
    await inpMark('settings.save.click');
    await page.locator('#saveSettings').click(); await page.locator('#settingsMessage').filter({hasText: 'Saved'}).waitFor();
    await page.evaluate(() => { location.hash = 'ssh'; });
    await inpMark('ssh.tabSsh.click');
    await page.locator('[data-ssh-tab="ssh"]').click(); await page.locator('#sshCmd').filter({hasText: '2222'}).waitFor();
    await inpMark('ssh.tabTerminal.click');
    await page.locator('[data-ssh-tab="terminal"]').click();
    await inpMark('terminal.start.click');
    await page.locator('#termStart').click(); await page.locator('#termState').filter({hasText: 'Connected to the phone shell'}).waitFor();
    await inpMark('terminal.type.whoami+Enter');
    await page.keyboard.type('whoami'); await page.keyboard.press('Enter');
    if (shots) await page.screenshot({path: path.join(output, 'terminal-connected-dark.png')});
    await inpMark('terminal.stop.click');
    await page.locator('#termStop').click();
    await page.evaluate(() => { location.hash = 'modules'; });
    // Lite hides the installed full-edition apps from the catalog, so there may
    // be no enabled updateMod control to click: skip honestly (recorded in
    // perf.inp.skippedInteractions) instead of timing out the Lite pass.
    const updateBtn = page.locator('[data-act=updateMod]:not([disabled])');
    if (await updateBtn.count()) {
      await inpMark('modules.updateMod.click');
      await updateBtn.first().click(); await page.locator('#jobBox').filter({hasText: 'Updating'}).waitFor();
      if (shots) await page.screenshot({path: path.join(output, 'module-update-dark.png')});
    } else inpSkipped.push('modules.updateMod.click — no enabled updateMod control in this edition (catalog hides installed full-edition apps)');
    // Reset settings after the interaction checks.
    await context.request.post(base + '/api/settings', {data: {sshPort: 8022, appsDns: ''}});
    // INP approximation: Event Timing entries (processing duration) for the discrete
    // interactions this harness scripts (clicks and key presses). Null where the
    // Event Timing API is unavailable in this browser — never a fabricated zero.
    const inpSupported = await page.evaluate(() => window.__eventSupported);
    // All scripted interactions are done here, so flushing two frames to let the last
    // entries reach the observer cannot change any measured duration.
    if (inpSupported) await inpFlush();
    const rawEvents = inpSupported
      ? await page.evaluate(() => window.__events.filter(e => ['click', 'keydown', 'keypress'].includes(e.name))) : [];
    const stamps = inpSupported ? await page.evaluate(() => window.__eventStamps || []) : [];
    // Pair each entry with the capture-phase stamp nearest in time (same type): the
    // stamp's mark was read at dispatch, so it cannot bleed into the next step the
    // way the async observer callback's mark can. Unpaired entries keep their mark.
    const usedStamps = new Set();
    const events = [...rawEvents].sort((a, b) => a.startTime - b.startTime).map(e => {
      let best = -1, bestDiff = Infinity;
      stamps.forEach((s, i) => { if (usedStamps.has(i) || s.name !== e.name) return;
        const diff = Math.abs(s.t - e.startTime); if (diff < bestDiff) { bestDiff = diff; best = i; } });
      const stamp = best >= 0 && bestDiff < 50 ? stamps[best] : null;
      if (stamp) usedStamps.add(best);
      return {name: e.name, durationMs: +e.duration.toFixed(1),
        startTimeMs: +(e.startTime || 0).toFixed(1),
        processingDelayMs: e.processingStart != null ? +(e.processingStart - e.startTime).toFixed(1) : null,
        mark: stamp ? stamp.mark : (e.mark || 'unmarked'), collectedMark: e.mark || 'unmarked',
        target: (stamp && stamp.target) || e.target || ''};
    });
    const durations = events.map(e => e.durationMs);
    const sorted = [...durations].sort((a, b) => a - b);
    const samplesByInteraction = {};
    for (const e of events) (samplesByInteraction[e.mark] ??= []).push(e);
    const inp = {supported: inpSupported, samples: sorted.length,
      maxMs: sorted.length ? +sorted.at(-1).toFixed(1) : null,
      p95Ms: sorted.length ? +sorted[Math.ceil(sorted.length * 0.95) - 1].toFixed(1) : null,
      p75Ms: sorted.length ? +sorted[Math.ceil(sorted.length * 0.75) - 1].toFixed(1) : null,
      budgetMs: INP_BUDGET_MS, samplesByInteraction, skippedInteractions: inpSkipped, events};
    if (inp.p75Ms !== null && inp.p75Ms >= INP_BUDGET_MS) issues.push(JSON.stringify({inp, budget: `INP p75 < ${INP_BUDGET_MS}ms (scripted interactions)`}));
    // ---- Poll-budget scenario (ROADMAP: one visibility-aware polling coordinator;
    // the Playwright 60-second request-count gate). Wave-12 spec budget on the
    // Overview tab: /api/overview <= 13, /api/settings <= 13, /api/cluster <= 2,
    // total /api/ <= 30. That is the POLL-table plan alone: POLL.overview = 5000
    // => 12 page polls in 60s, each refresh() issuing 1x overview (renderOverview)
    // + 1x settings (the parallel settings fetch in refresh), +1 boundary/phase
    // slack => 13 each; cluster-list at 30000ms => 2. The coordinator as
    // implemented registers more surfaces than the POLL table, so the asserted
    // caps are derived from every registered cadence that fires on Overview,
    // using the same rule per poller (floor(60s / interval) + 1, the +1 the spec
    // already uses for the 5s page poll):
    //   page 5000ms .......... <=13 firings: settings <=13, overview-from-page <=13
    //   dock 10000ms ......... kiosk-gated since wave 13 (when: layout kiosk +
    //     an in-function guard): 0 firings on Overview in sidebar/split shells;
    //     in kiosk it would add overview +<=7, backup/status <=7, update <=2
    //     (fetched only on dock ticks == 1 mod 6), ha <=3 (ticks == 1 mod 3)
    //   cluster-list 30000ms . <=3 by the same +1 rule (2 nominal)
    //   inspector 8000ms ..... 0 on Overview: its `when` gate excludes the
    //     overview tab (renderOverview feeds the inspector from the page fetch),
    //     so the split shell adds no /api/overview on this tab
    //   clocks 1000ms ........ local DOM only, 0 /api/
    //   network/enabled ...... 0 poll-driven: the page poll captured refresh()
    //     before the network wrapper replaced it, so that wrapper (and its
    //     fetch) runs only on manual/route refreshes — drained by the settle
    //     below before counting starts
    // Derived caps: overview <=20 (13+7), settings <=13, cluster <=3,
    // backup/status <=7, update <=2, ha <=3, total <=48. Nominal expectation:
    // page 12 (settings 12 + overview 12) + cluster-list 2 + dock 0 (kiosk-gated)
    // = 26 measured in wave 15 (specPass true). The wave-12 spec budget is still
    // computed and reported (specBudget/specPass).
    // AURORA/LIVING additions (guardian card + alerts inbox + AI status) poll at
    // the same 5s cadence on the overview shell: +12 each over 60s (cap 20 each,
    // total cap raised by 60). This codifies the real product surface; do not
    // raise further without a measured reason.
    // Hidden/editing silence is asserted at zero unconditionally, per ROADMAP.
    const POLL_WINDOW_S = 60;
    const pollSpec = {'/api/overview': 13, '/api/settings': 13, '/api/cluster': 2, total: 30};
    const pollCaps = {'/api/overview': 20, '/api/settings': 13, '/api/cluster': 3, '/api/backup/status': 7, '/api/update': 2, '/api/ha': 3, '/api/phone/guardian': 20, '/api/alerts/inbox': 20, '/api/ai': 20};
    const pollTotalCap = 108;
    const apiRequests = []; // {path: pathname only, at} for every /api/ request this page makes
    page.on('request', r => { try { const u = new URL(r.url()); if (u.pathname.includes('/api/')) apiRequests.push({path: u.pathname, at: Date.now()}); } catch (e) {} });
    const pollCounts = list => { const c = {}; for (const r of list) c[r.path] = (c[r.path] || 0) + 1; return c; };
    const pollTop = c => Object.entries(c).sort((a, b) => b[1] - a[1]).slice(0, 10).map(([path, count]) => ({path, count}));
    const waitForPollAppend = async (fromIdx, timeoutMs) => {
      const t0 = Date.now();
      while (Date.now() - t0 < timeoutMs) { if (apiRequests.length > fromIdx) return Date.now() - t0; await page.waitForTimeout(200); }
      return apiRequests.length > fromIdx ? Date.now() - t0 : null;
    };
    // No job may be running when a budget window starts: jobFast (the 1.5s exempt
    // page poll while busyJob/modules.updateChecking) would legitimately blow
    // the caps. Mock module jobs finish in seconds, so a bounded wait suffices.
    const jobFastOk = await page.waitForFunction(() => typeof jobFast !== 'function' || !jobFast(), null, {timeout: 30000})
      .then(() => true).catch(() => false);
    if (!jobFastOk) console.error('pollBudget: jobFast still true before the poll-budget scenario (skipped as harness flake)');
    await page.setViewportSize({width: 1440, height: 1000});
    await page.evaluate(() => { location.hash = 'overview'; });
    await page.locator('#ovServices .item').first().waitFor();
    await page.waitForTimeout(3000);
    // Split shell in-page when the dashboard exposes setPref (it does); record
    // whichever shell actually ran. The switch's immediate dock tick and queued
    // prefs PUT are drained by the settle before counting starts.
    const pollShell = await page.evaluate(() => {
      try { setPref('layout.shell', 'split'); } catch (e) {}
      return document.documentElement.dataset.layout || 'default';
    });
    await page.waitForTimeout(3000);
    // A) Visible run: 60 seconds on Overview.
    const visFrom = apiRequests.length;
    await page.waitForTimeout(POLL_WINDOW_S * 1000);
    const visCounts = pollCounts(apiRequests.slice(visFrom));
    const visTotal = apiRequests.length - visFrom;
    const pollPass = Object.entries(pollCaps).every(([p, cap]) => (visCounts[p] || 0) <= cap) && visTotal <= pollTotalCap;
    if (!pollPass) issues.push(JSON.stringify({pollBudgetVisible: {windowSeconds: POLL_WINDOW_S, shell: pollShell, countsByPath: pollTop(visCounts), total: visTotal, caps: pollCaps, totalCap: pollTotalCap}}));
    const specPass = (visCounts['/api/overview'] || 0) <= pollSpec['/api/overview'] && (visCounts['/api/settings'] || 0) <= pollSpec['/api/settings']
      && (visCounts['/api/cluster'] || 0) <= pollSpec['/api/cluster'] && visTotal <= pollSpec.total;
    // B) Hidden for 15s: zero /api/ requests (idle jobFast, checked above, so the
    // job-fast exemption does not apply and nothing is whitelisted), then resume
    // within one page-poll cadence (bounded wait, append-check on the request log).
    const hidFrom = apiRequests.length;
    await page.evaluate(() => { Object.defineProperty(document, 'hidden', {configurable: true, get: () => true}); document.dispatchEvent(new Event('visibilitychange')); });
    await page.waitForTimeout(15000);
    const hiddenList = apiRequests.slice(hidFrom);
    const hiddenCounts = pollCounts(hiddenList);
    const hiddenResumeFrom = apiRequests.length;
    await page.evaluate(() => { Object.defineProperty(document, 'hidden', {configurable: true, get: () => false}); document.dispatchEvent(new Event('visibilitychange')); });
    const hiddenResumeMs = await waitForPollAppend(hiddenResumeFrom, 8000);
    await page.evaluate(() => { delete document.hidden; document.dispatchEvent(new Event('visibilitychange')); }).catch(() => {});
    if (hiddenList.length) issues.push(JSON.stringify({pollHidden: {windowSeconds: 15, total: hiddenList.length, countsByPath: pollTop(hiddenCounts)}}));
    if (hiddenResumeMs === null) issues.push(JSON.stringify({pollHiddenResume: 'no /api/ request within 8000ms of visibility restore'}));
    // C) Editing for 12s: focus the modules search field (#modSearch, inside the
    // modules [data-view] section the coordinator's isEditing() checks), type,
    // expect zero /api/; blur and expect resume within a bounded wait.
    await page.evaluate(() => { location.hash = 'modules'; });
    await page.locator('#modSearch').waitFor({state: 'visible'});
    await page.waitForTimeout(2500);
    const editFrom = apiRequests.length;
    await page.locator('#modSearch').click();
    await page.keyboard.type('poll');
    const editFocused = await page.evaluate(() => !!document.activeElement && document.activeElement.id === 'modSearch');
    if (!editFocused) issues.push(JSON.stringify({pollEditing: '#modSearch did not take focus for the editing phase'}));
    await page.waitForTimeout(12000);
    const editingList = apiRequests.slice(editFrom);
    const editingCounts = pollCounts(editingList);
    const editResumeFrom = apiRequests.length;
    await page.locator('#modSearch').blur().catch(() => page.evaluate(() => document.activeElement?.blur()));
    const editingResumeMs = await waitForPollAppend(editResumeFrom, 8000);
    if (editingList.length) issues.push(JSON.stringify({pollEditing: {windowSeconds: 12, total: editingList.length, countsByPath: pollTop(editingCounts)}}));
    if (editingResumeMs === null) issues.push(JSON.stringify({pollEditingResume: 'no /api/ request within 8000ms of blur'}));
    // D) Job-while-hidden is skipped: mock module jobs run ~12 lines x 350ms
    // (fixtures.startJob), ~4s total — too short to hide mid-job reliably. The
    // job-fast exemption itself is covered by the vm Polls tests.
    const pollBudget = {windowSeconds: POLL_WINDOW_S, shell: pollShell, countsByPath: pollTop(visCounts), total: visTotal,
      hiddenRequests: hiddenList.length, hiddenCountsByPath: pollTop(hiddenCounts), hiddenResumeMs,
      editingRequests: editingList.length, editingCountsByPath: pollTop(editingCounts), editingResumeMs, editingFocused: editFocused,
      caps: pollCaps, totalCap: pollTotalCap, specBudget: pollSpec, specPass,
      pass: pollPass && hiddenList.length === 0 && editingList.length === 0 && hiddenResumeMs !== null && editingResumeMs !== null,
      jobHiddenPhase: {skipped: true, reason: 'mock module jobs finish in ~4s (12 lines x 350ms, fixtures.startJob) — too short to hide mid-job reliably'}};
    const clsValues = measurements.map(m => m.cls).filter(v => v !== null && v !== undefined);
    const coldValues = coldCls.map(c => c.cls).filter(v => v !== null && v !== undefined);
    const perf = {edition, budgets: {cls: CLS_BUDGET, inpP75Ms: INP_BUDGET_MS, targetMinPx: TARGET_MIN_PX},
      clsMax: clsValues.length ? Math.max(...clsValues) : null, clsViewsMeasured: clsValues.length,
      coldCls: {max: coldValues.length ? Math.max(...coldValues) : null, views: coldCls}, inp, pollBudget,
      targets: {perView: measurements.filter(m => m.targets).map(m => ({tab: m.tab, viewport: m.viewport, count: m.targets.count, primaryCount: m.targets.primaryCount, worst: m.targets.worst})),
        primaryOffenders: targetOffenders.sort((a, b) => a.w * a.h - b.w * b.h).slice(0, 10)}};
    await context.close();
    return {issues, measurements, perf};
  }
  // ---- SWR warm-profile gate -------------------------------------------------
  // Seed ps.bootSnap.v1 through the real save path (a normal login whose
  // renderOverview calls saveBootOverview), then reload the SAME context with
  // /api/overview artificially delayed. An init-script MutationObserver stamps
  // performance.now() the moment the overview paints from the snapshot
  // (#ovSub filled by paintOverview — the wave-14 first-paint path). Pass =
  // paint before the delayed response resolves AND paintMs (paintAt minus the
  // navigation responseStart, the commit proxy on the performance timeline)
  // under budget AND exactly 1x /api/status (the <head> probe, reused — no
  // duplicate), 1x /api/overview, 0x /api/settings/all in the reload window
  // (the window closes ~1.2 s after paint, before the 5 s page poll can add
  // a second overview).
  async function runSwrWarm() {
    const context = await browser.newContext({viewport: {width: 1440, height: 1000}, colorScheme: 'dark', reducedMotion: 'reduce'});
    try {
      const page = await context.newPage();
      const pageErrors = [];
      page.on('pageerror', e => pageErrors.push(e.message));
      await page.goto(base);
      await page.locator('#password').fill('demo');
      await page.locator('#loginForm button[type=submit]').click();
      await page.locator('#ovServices .item').first().waitFor();
      await page.waitForFunction(() => !!localStorage.getItem('ps.bootSnap.v1'), null, {timeout: 15000}).catch(() => {});
      const snapshot = await page.evaluate(() => {
        let r = null; try { r = JSON.parse(localStorage.getItem('ps.bootSnap.v1') || 'null'); } catch (e) {}
        return {seeded: !!r && r.v === 1 && !!r.overview, edition: r?.edition || null, nodeKey: r?.nodeKey || null, ageMs: r ? Date.now() - r.at : null};
      });
      await page.addInitScript(() => {
        window.__swrPaintAt = null; window.__swrPaintSel = null;
        const check = () => {
          if (window.__swrPaintAt !== null) return;
          const ovSub = document.querySelector('#ovSub');
          if (ovSub && ovSub.textContent.trim()) { window.__swrPaintAt = performance.now(); window.__swrPaintSel = '#ovSub'; return; }
          const sd = document.querySelector('#sideDevice');
          if (sd && sd.textContent.trim()) { window.__swrPaintAt = performance.now(); window.__swrPaintSel = '#sideDevice'; return; }
          if (document.querySelector('#ovServices .item')) { window.__swrPaintAt = performance.now(); window.__swrPaintSel = '#ovServices .item'; }
        };
        const obs = new MutationObserver(check);
        const start = () => { obs.observe(document.documentElement, {childList: true, subtree: true, characterData: true}); check(); };
        if (document.documentElement) start(); else document.addEventListener('DOMContentLoaded', start);
      });
      const counts = {};
      let counting = false, overviewResolved = false;
      page.on('request', r => {
        if (!counting) return;
        try { const u = new URL(r.url()); if (u.pathname.startsWith('/api/')) counts[u.pathname] = (counts[u.pathname] || 0) + 1; } catch (e) {}
      });
      await page.route('**/api/overview', async route => {
        await new Promise(res => setTimeout(res, SWR_OVERVIEW_DELAY_MS));
        overviewResolved = true;
        await route.continue();
      });
      counting = true;
      await page.reload({waitUntil: 'domcontentloaded'});
      await page.waitForFunction(() => window.__swrPaintAt !== null, null, {timeout: 15000}).catch(() => {});
      const paintBeforeOverviewResolved = !overviewResolved;
      const paint = await page.evaluate(() => {
        const nav = performance.getEntriesByType('navigation')[0];
        return {paintAt: window.__swrPaintAt ?? null, sel: window.__swrPaintSel || null, responseStart: nav ? nav.responseStart : null};
      }).catch(() => ({paintAt: null, sel: null, responseStart: null}));
      await page.waitForTimeout(1200);
      counting = false;
      await page.unroute('**/api/overview').catch(() => {});
      const paintMs = paint.paintAt !== null && paint.responseStart !== null ? +(paint.paintAt - paint.responseStart).toFixed(1) : null;
      const statusRequests = counts['/api/status'] || 0;
      const overviewRequests = counts['/api/overview'] || 0;
      const settingsAllRequests = counts['/api/settings/all'] || 0;
      const pass = snapshot.seeded && paintMs !== null && paintMs < SWR_PAINT_BUDGET_MS
        && paintBeforeOverviewResolved && statusRequests === 1 && overviewRequests === 1 && settingsAllRequests === 0;
      return {paintMs, paintMsSinceNavStart: paint.paintAt !== null ? +paint.paintAt.toFixed(1) : null,
        statusRequests, overviewRequests, settingsAllRequests, settingsRequests: counts['/api/settings'] || 0,
        pass, budgetMs: SWR_PAINT_BUDGET_MS, delayMs: SWR_OVERVIEW_DELAY_MS,
        paintBeforeOverviewResolved, paintSelector: paint.sel, snapshot, pageErrors};
    } finally { await context.close(); }
  }
  // ---- MSC-R1 Communications matrix ------------------------------------------
  // 360/412px x ar/en x light/dark x six comms screens: zero horizontal overflow,
  // zero console/page errors, zero failed requests, and real fixture content only
  // (no "undefined"/"[object Object]" rendering). Screenshots are CI artifacts.
  async function runCommsMatrix() {
    const spec = {
      widths: [360, 412],
      langs: ['en', 'ar'],
      themes: ['light', 'dark'],
      screens: {
        inbox: '#comms',
        messages: '#phone/messages',
        calls: '#phone/calllog',
        notifications: '#phone/notifications',
        devices: '#devices',
        settings: '#settings/server',
      },
    };
    const matrixIssues = [], checks = [], shots = [];
    for (const lang of spec.langs) {
      const context = await browser.newContext({viewport: {width: 360, height: 800}, colorScheme: 'dark', reducedMotion: 'reduce'});
      try {
        const page = await context.newPage();
        const pageErrors = [], consoleErrors = [], failed = [];
        page.on('pageerror', e => pageErrors.push(e.message));
        page.on('console', m => { if (m.type() === 'error') consoleErrors.push(m.text()); });
        page.on('response', r => { if (r.status() >= 400 && r.status() !== 401) failed.push(`${r.status()} ${r.url()}`); });
        await page.addInitScript(l => { try { localStorage.setItem('ps.lang', l); } catch (e) {} }, lang);
        await page.goto(base);
        await page.locator('#password').fill('demo');
        await page.locator('#loginForm button[type=submit]').click();
        await page.locator('#ovServices .item').first().waitFor();
        await page.evaluate(l => window.DashboardI18n && window.DashboardI18n.setLanguage(l), lang);
        for (const w of spec.widths) {
          await page.setViewportSize({width: w, height: w === 360 ? 800 : 892});
          for (const theme of spec.themes) {
            await page.evaluate(t => setThemeMode(t), theme);
            for (const [screen, hash] of Object.entries(spec.screens)) {
              pageErrors.length = 0; consoleErrors.length = 0; failed.length = 0;
              await page.evaluate(h => { location.hash = h; }, hash);
              await page.waitForTimeout(260);
              const m = await page.evaluate(() => {
                const html = document.documentElement;
                const text = document.body.innerText || '';
                return {
                  dir: html.dir || 'ltr', overflow: html.scrollWidth > innerWidth + 1,
                  scrollWidth: html.scrollWidth, innerWidth,
                  brokenText: /\bundefined\b|\[object Object\]/.test(text),
                  viewVisible: [...document.querySelectorAll('main section[data-view]')].some(sec => !sec.classList.contains('hidden') && sec.offsetParent !== null),
                };
              });
              const entry = {screen, width: w, lang, theme, ...m,
                pageErrors: [...pageErrors], consoleErrors: [...consoleErrors], failed: [...failed]};
              checks.push(entry);
              if (m.overflow || !m.viewVisible || m.brokenText || pageErrors.length || consoleErrors.length || failed.length)
                matrixIssues.push(entry);
              if (entry.brokenText) matrixIssues.push({...entry, brokenText: true});
              if (m.dir !== (lang === 'ar' ? 'rtl' : 'ltr')) matrixIssues.push({...entry, expectedDir: lang === 'ar' ? 'rtl' : 'ltr'});
              const shot = `comms-${screen}-${w}-${lang}-${theme}.png`;
              await page.screenshot({path: path.join(output, shot)});
              shots.push(shot);
            }
          }
        }
      } finally { await context.close(); }
    }
    return {pass: matrixIssues.length === 0, checks: checks.length, issues: matrixIssues, screenshots: shots.length};
  }
  // ---- REQ-136 appearance screenshot matrix ----------------------------------
  // Dashboard skins x densities x 360/412: the chosen skin/density must be published on
  // <html> (data-skin/data-density), paint without overflow and produce CI artifacts.
  async function runAppearanceMatrix() {
    const spec = {
      skins: ['ps-light', 'ps-dark', 'oled', 'midnight'],
      densities: ['comfortable', 'compact'],
      widths: [360, 412],
    };
    const issues2 = [], checks = [], shots = [];
    const context = await browser.newContext({viewport: {width: 360, height: 800}, colorScheme: 'dark', reducedMotion: 'reduce'});
    try {
      const page = await context.newPage();
      const pageErrors = [];
      page.on('pageerror', e => pageErrors.push(e.message));
      await page.goto(base);
      await page.locator('#password').fill('demo');
      await page.locator('#loginForm button[type=submit]').click();
      await page.locator('#ovServices .item').first().waitFor();
      await page.evaluate(() => { location.hash = 'settings/appearance'; });
      await page.waitForTimeout(250);
      for (const w of spec.widths) {
        await page.setViewportSize({width: w, height: w === 360 ? 800 : 892});
        for (const skin of spec.skins) {
          for (const density of spec.densities) {
            pageErrors.length = 0;
            await page.evaluate(({skin, density}) => {
              setPref('theme.mode', 'fixed');
              setPref('theme.skin', skin);
              setPref('theme.density', density);
            }, {skin, density});
            await page.waitForTimeout(160);
            const m = await page.evaluate(() => ({
              skin: document.documentElement.dataset.skin || '',
              density: document.documentElement.dataset.density || '',
              overflow: document.documentElement.scrollWidth > innerWidth + 1,
            }));
            const ok = m.skin === skin && m.density === density && !m.overflow && !pageErrors.length;
            const entry = {skin, density, width: w, ...m, pageErrors: [...pageErrors], pass: ok};
            checks.push(entry);
            if (!ok) issues2.push(entry);
            const file = `appearance-${skin}-${density}-${w}.png`;
            await page.screenshot({path: path.join(output, file)});
            shots.push(file);
          }
        }
      }
    } finally { await context.close(); }
    return {pass: issues2.length === 0, checks: checks.length, issues: issues2, screenshots: shots.length};
  }
  // ---- REQ-136 surface screenshot matrix ------------------------------------
  // overview / ai / printers at 360+412 x ar/en x light/dark: screenshots are CI
  // artifacts; overflow, visible view, broken text, console/page errors and failed
  // requests join the browser-report issues gate.
  async function runSurfaceMatrix() {
    const spec = {
      screens: { overview: '#overview', ai: '#ai', printers: '#devices' },
      widths: [360, 412],
      langs: ['en', 'ar'],
      themes: ['light', 'dark'],
    };
    const issues2 = [], checks = [], shots = [];
    for (const lang of spec.langs) {
      const context = await browser.newContext({viewport: {width: 360, height: 800}, colorScheme: 'dark', reducedMotion: 'reduce'});
      try {
        const page = await context.newPage();
        const pageErrors = [], consoleErrors = [], failed = [];
        page.on('pageerror', e => pageErrors.push(e.message));
        page.on('console', m => { if (m.type() === 'error') consoleErrors.push(m.text()); });
        page.on('response', r => { if (r.status() >= 400 && r.status() !== 401) failed.push(`${r.status()} ${r.url()}`); });
        await page.addInitScript(l => { try { localStorage.setItem('ps.lang', l); } catch (e) {} }, lang);
        await page.goto(base);
        await page.locator('#password').fill('demo');
        await page.locator('#loginForm button[type=submit]').click();
        await page.locator('#ovServices .item').first().waitFor();
        await page.evaluate(l => window.DashboardI18n && window.DashboardI18n.setLanguage(l), lang);
        for (const w of spec.widths) {
          await page.setViewportSize({width: w, height: w === 360 ? 800 : 892});
          for (const theme of spec.themes) {
            await page.evaluate(t => setThemeMode(t), theme);
            for (const [screen, hash] of Object.entries(spec.screens)) {
              pageErrors.length = 0; consoleErrors.length = 0; failed.length = 0;
              await page.evaluate(h => { location.hash = h; }, hash);
              await page.waitForTimeout(360);
              const m = await page.evaluate(() => {
                const html = document.documentElement;
                const text = document.body.innerText || '';
                return {
                  dir: html.dir || 'ltr', overflow: html.scrollWidth > innerWidth + 1,
                  brokenText: /\bundefined\b|\[object Object\]/.test(text),
                  viewVisible: [...document.querySelectorAll('main section[data-view]')].some(sec => !sec.classList.contains('hidden') && sec.offsetParent !== null),
                  skin: html.dataset.skin || '',
                };
              });
              const ok = !m.overflow && m.viewVisible && !m.brokenText && !pageErrors.length && !consoleErrors.length && !failed.length
                && m.dir === (lang === 'ar' ? 'rtl' : 'ltr') && !!m.skin;
              const entry = {screen, width: w, lang, theme, ...m, pageErrors: [...pageErrors], consoleErrors: [...consoleErrors], failed: [...failed], pass: ok};
              checks.push(entry);
              if (!ok) issues2.push(entry);
              const file = `surface-${screen}-${w}-${lang}-${theme}.png`;
              await page.screenshot({path: path.join(output, file)});
              shots.push(file);
            }
          }
        }
      } finally { await context.close(); }
    }
    return {pass: issues2.length === 0, checks: checks.length, issues: issues2, screenshots: shots.length};
  }
  const editionSummary = r => ({edition: r.perf.edition, checks: r.measurements.length, issues: r.issues,
    clsMax: r.perf.clsMax, clsViewsMeasured: r.perf.clsViewsMeasured,
    coldClsMax: r.perf.coldCls.max, coldCls: r.perf.coldCls.views,
    inp: {supported: r.perf.inp.supported, samples: r.perf.inp.samples, p75Ms: r.perf.inp.p75Ms, p95Ms: r.perf.inp.p95Ms, maxMs: r.perf.inp.maxMs, skippedInteractions: r.perf.inp.skippedInteractions},
    pollBudget: {total: r.perf.pollBudget.total, pass: r.perf.pollBudget.pass, specPass: r.perf.pollBudget.specPass,
      countsByPath: r.perf.pollBudget.countsByPath, hiddenRequests: r.perf.pollBudget.hiddenRequests, editingRequests: r.perf.pollBudget.editingRequests},
    primaryTargetOffenders: r.perf.targets.primaryOffenders.length});
  try {
    const full = await runEdition('full', {shots: true});
    const lite = await runEdition('lite', {shots: false});
    // Leave the mock in Full (the state CI/other harnesses expect) before SWR.
    await switchEdition('full').catch(() => {});
    const issues = [...full.issues, ...lite.issues];
    const measurements = [...full.measurements, ...lite.measurements];
    const editions = {full: editionSummary(full), lite: editionSummary(lite)};
    const fInp = full.perf.inp.p75Ms, lInp = lite.perf.inp.p75Ms;
    const inpLimit = fInp !== null && fInp !== undefined ? +(fInp * PARITY_INP_FACTOR + PARITY_INP_SLACK_MS).toFixed(1) : null;
    const clsLimit = full.perf.clsMax !== null ? +(full.perf.clsMax + PARITY_CLS_SLACK).toFixed(4) : null;
    const pollLimit = full.perf.pollBudget.total + PARITY_POLL_TOTAL_MARGIN;
    const parityChecks = {
      inpP75: {fullMs: fInp ?? null, liteMs: lInp ?? null, limit: inpLimit,
        pass: fInp == null || lInp == null ? null : lInp <= inpLimit},
      clsMax: {full: full.perf.clsMax, lite: lite.perf.clsMax, limit: clsLimit,
        pass: full.perf.clsMax === null || lite.perf.clsMax === null ? null : lite.perf.clsMax <= clsLimit},
      pollTotal60s: {full: full.perf.pollBudget.total, lite: lite.perf.pollBudget.total, limit: pollLimit,
        pass: lite.perf.pollBudget.total <= pollLimit},
    };
    const parity = {
      margins: {inpP75: `lite <= full*${PARITY_INP_FACTOR}+${PARITY_INP_SLACK_MS}ms`, clsMax: `lite <= full+${PARITY_CLS_SLACK}`,
        pollTotal60s: `lite <= full+${PARITY_POLL_TOTAL_MARGIN}`,
        derivation: 'INP: clean p75 baselines 72-136ms with contention spikes 208-224ms (waves 11-12), so back-to-back-run noise is tens of ms; 1.5x+25ms absorbs it and the 200ms absolute budget still gates. CLS: warm baselines <=0.0124 and Lite payload is smaller, 0.05 slack is half the 0.1 budget. Poll: one extra tick per cadence family at the window edge — page 2 + dock 2 + one sub-tick fetch 1 + cluster 1 = 6; absolute per-edition caps gate simultaneously. Null INP/CLS (API unsupported) reports pass=null, never a fabricated zero.'},
      drift: {
        inpP75Ms: fInp != null && lInp != null ? +(lInp - fInp).toFixed(1) : null,
        clsMax: full.perf.clsMax !== null && lite.perf.clsMax !== null ? +(lite.perf.clsMax - full.perf.clsMax).toFixed(4) : null,
        coldClsMax: full.perf.coldCls.max !== null && lite.perf.coldCls.max !== null ? +(lite.perf.coldCls.max - full.perf.coldCls.max).toFixed(4) : null,
        pollTotal60s: lite.perf.pollBudget.total - full.perf.pollBudget.total,
      },
      checks: parityChecks,
      pass: Object.values(parityChecks).every(c => c.pass !== false),
    };
    if (!parity.pass) issues.push(JSON.stringify({editionParity: {drift: parity.drift, checks: parityChecks}}));
    const swrWarm = await runSwrWarm().catch(e => ({paintMs: null, statusRequests: null, overviewRequests: null,
      settingsAllRequests: null, pass: false, error: String(e && e.message || e)}));
    if (!swrWarm.pass) issues.push(JSON.stringify({swrWarm}));
    const commsMatrix = await runCommsMatrix().catch(e => ({pass: false, error: String(e && e.message || e)}));
    if (!commsMatrix.pass) issues.push(JSON.stringify({commsMatrix}));
    const appearanceMatrix = await runAppearanceMatrix().catch(e => ({pass: false, error: String(e && e.message || e)}));
    if (!appearanceMatrix.pass) issues.push(JSON.stringify({appearanceMatrix}));
    const surfaceMatrix = await runSurfaceMatrix().catch(e => ({pass: false, error: String(e && e.message || e)}));
    if (!surfaceMatrix.pass) issues.push(JSON.stringify({surfaceMatrix}));
    const perf = {...full.perf, editions, parity, swrWarm, commsMatrix, appearanceMatrix, surfaceMatrix};
    fs.writeFileSync(path.join(output, 'browser-report.json'), JSON.stringify({issues, measurements, perf}, null, 2) + '\n');
    console.log(JSON.stringify({screens: output, checks: measurements.length, issues, clsMax: perf.clsMax, inp: perf.inp, pollBudget: perf.pollBudget, editions, parity, swrWarm, commsMatrix}, null, 2));
    assert.deepEqual(issues, []);
  } finally { await browser.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; });
