// Run with node --test tests/dashboard-tour.test.cjs (no dependencies).
// Guards the guided permissions-tour shell in Phone -> Permissions: the card renders only from
// the live `tour` snapshot, skips persist locally (terminal, never green), only existing
// permRequest types get buttons, and verification/auto-grant reuse existing endpoints only.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
const i18n = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
const tourStart = html.indexOf('// ---- Guided permissions tour');
const tour = html.slice(tourStart, html.indexOf('/** Device settings:', tourStart));
const perms = html.slice(html.indexOf('async function renderPermissions()'), tourStart);
const pane = html.slice(html.indexOf('data-phone-pane="permissions"'), html.indexOf('data-phone-pane="device"'));

test('the tour card lives in the existing Permissions pane above the rows, with no new page', () => {
  assert.ok(tourStart > 0, 'tour section missing');
  assert.match(pane, /id="tourBox"[^>]*tabindex="-1"/);
  assert.match(pane, /id="permsBox"/);
  assert.ok(pane.indexOf('id="tourBox"') < pane.indexOf('id="permsBox"'), 'tour card sits above the permission rows');
  assert.match(pane, /id="tourBanner"/, 'dismissible incomplete-tour banner in the pane header area');
  assert.match(pane, /id="tourReopen"[^>]*aria-controls="tourBox"/);
  assert.doesNotMatch(html, /data-view="tour"/, 'no new top-level page');
  assert.doesNotMatch(html, /data-tab="tour"/, 'no new nav entry');
});

test('renderPermissions feeds the card from the live tour snapshot', () => {
  assert.match(perms, /api\('phone\/permissions'\)/);
  assert.match(perms, /renderTour\(s\)/);
  for (const field of ['tour.steps', 'tour.next', 'tour.autoGrantable', 'tour.verificationPlan']) {
    assert.ok(tour.includes(field), `tour rendering must use ${field}`);
  }
  assert.match(tour, /phone\.tour\.step\.' \+ step \+ '\.label'/, 'step labels come from the catalogue');
  assert.match(tour, /phone\.tour\.step\.' \+ step \+ '\.why'/, 'each step shows its catalogue why-sentence');
});

test('only steps with an exact existing permRequest type get an action button', () => {
  const permMap = tour.slice(tour.indexOf('const TOUR_PERM_TYPE'), tour.indexOf('\n', tour.indexOf('const TOUR_PERM_TYPE')));
  assert.match(permMap, /BATTERY_OPTIMIZATION: 'batteryExemption'/);
  assert.match(permMap, /OEM_AUTOSTART: 'autostart'/);
  assert.doesNotMatch(permMap, /notificationAccess/, 'notificationAccess is listener access, not the notifications detection');
  assert.doesNotMatch(permMap, /usageAccess/, 'usage access is not a tour step');
  assert.match(tour, /ACT\.permRequest\(perm\)/, 'tour buttons reuse the existing permRequest handler');
  assert.match(tour, /phone\.tour\.guidance/, 'unmapped steps show guidance text instead of an invented request');
});

test('skip persists under ps.tour.state.v1, is terminal, and never renders green', () => {
  assert.match(tour, /const TOUR_VERSION = 1/);
  assert.match(tour, /'ps\.tour\.state\.v1'/);
  assert.match(tour, /'ps\.tour\.doneSeen'/);
  const skipFn = tour.slice(tour.indexOf('function tourSkip'), tour.indexOf('function tourStepLabel'));
  assert.match(skipFn, /skipped\.push\(step\)/);
  assert.match(skipFn, /tourSaveState\(state\)/);
  assert.match(tour, /function tourSaveState\(state\) \{ store\(TOUR_STATE_KEY, JSON\.stringify\(/);
  assert.match(tour, /skipped\.includes\(x\.step\) \? 'skipped'/, 'a local skip overrides the snapshot status');
  assert.match(tour, /tour-row-skipped/, 'skipped rows render greyed');
  assert.doesNotMatch(tour, /status === 'skipped' \? 'running'/, 'skipped is never the green running badge');
  assert.match(tour, /status === 'done' \? 'running'/, 'only a detected done is green');
});

test('no step is ever marked done locally — done only reads the snapshot', () => {
  assert.doesNotMatch(tour, /(?:status|state)\s*[:=]\s*['"]done['"]/, 'tour code assigns no done status');
  assert.match(tour, /x\.status === 'done'/, 'done is read from the server detection');
  assert.match(tour, /String\(x\.status \|\| 'pending'\)\.toLowerCase\(\)/, 'pending/blocked come from the snapshot too');
});

test('first visit highlights the card and a version bump highlights newly done steps', () => {
  assert.match(tour, /firstVisit/, 'no stored state means first visit');
  assert.match(tour, /tour-highlight/, 'first-visit card is highlighted');
  assert.match(tour, /state\.version < TOUR_VERSION/, 'delta only when the stored version is behind the current one');
  assert.match(tour, /store\(TOUR_DONE_SEEN_KEY, JSON\.stringify\(currentDone\)\)/, 'last-seen done steps are stored for the next delta');
  assert.match(tour, /tour-row-delta/, 'delta steps get a highlight class');
  assert.match(tour, /phone\.tour\.new/, 'delta steps carry a New chip');
});

test('verification reuses only existing endpoints and names the missing step on failure', () => {
  assert.match(tour, /api\('phone\/shell', \{method: 'POST', body: \{command: 'echo phoneserver-tour-ok'\}\}\)/);
  assert.match(tour, /api\('status'\)/, 'tailnet-dashboard uses the existing status call');
  assert.match(tour, /api\('cluster', \{local: true\}\)/, 'cluster-hello uses the existing cluster endpoint');
  assert.match(tour, /files\/home\?path=/, 'file-write uses the existing files API');
  assert.match(tour, /method: 'PUT'/);
  assert.match(tour, /method: 'DELETE'/, 'the test file is cleaned up through the files API');
  assert.doesNotMatch(tour, /api\('(?:phone\/tour|tour|phone\/permissions\/tour)/, 'no invented tour endpoints');
  assert.match(tour, /ok: null/, 'unknown checks are reported, not invented');
  assert.match(tour, /phone\.tour\.verifyUnavailable/, '"not available yet" is shown honestly');
  assert.match(tour, /phone\.tour\.verifyMissingStep/, 'failures name the missing step');
  for (const check of ['file-write', 'shell-exec', 'tailnet-dashboard', 'cluster-hello']) {
    assert.ok(tour.includes(`'${check}'`), `verification handles ${check}`);
    assert.ok(tour.includes(check), `check id ${check} is mapped`);
  }
});

test('the auto-grant sweep renders only when offered and confirms the exact pm grant command', () => {
  assert.match(tour, /autoTargets\.length \?/, 'the sweep section exists only for a non-empty autoGrantable');
  const autoFn = tour.slice(tour.indexOf('async function tourAutoGrant'), tour.indexOf('/** file-write check'));
  assert.match(autoFn, /if \(!targets\.length\) return;/);
  assert.match(autoFn, /await ask\(/);
  assert.match(autoFn, /pm grant dev\.phoneserver/);
  assert.match(autoFn, /api\('phone\/shell', \{method: 'POST', body: \{command\}\}\)/);
});

test('tour controls are real labelled buttons and the card holds no text inputs', () => {
  assert.doesNotMatch(tour, /<input/, 'poll rebuilds must never destroy typing');
  assert.match(tour, /data-tour-skip="\$\{esc\(step\)\}" aria-label=/);
  assert.match(tour, /data-tour-check/);
  assert.match(tour, /data-tour-auto aria-label=/);
  assert.match(tour, /type="button" data-perm=/);
});

test('every phone.tour catalogue key exists in en, ar and pt-BR', () => {
  const enSlice = i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {'));
  const arSlice = i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {"));
  const ptSlice = i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.indexOf('let currentLang'));
  const keys = [...enSlice.matchAll(/'(phone\.tour\.[^']+)':/g)].map(m => m[1]);
  assert.ok(keys.length >= 40, `expected the full tour key set, found ${keys.length}`);
  const values = slice => new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
  const ar = values(arSlice), pt = values(ptSlice);
  for (const key of keys) {
    assert.ok(ar.has(key) && ar.get(key).trim(), `${key} missing or empty in ar`);
    assert.ok(pt.has(key) && pt.get(key).trim(), `${key} missing or empty in pt-BR`);
  }
});

test('ACT slice boundaries are untouched by the tour code', () => {
  const upd = html.indexOf('async updateMod(b)');
  assert.ok(upd > 0 && html.indexOf('\n  retry:', upd) > upd, 'updateMod still ends right before retry:');
  assert.doesNotMatch(html.slice(upd, html.indexOf('\n  retry:', upd)), /tour/i);
  const chk = html.indexOf('async checkModUpdates');
  assert.ok(chk > 0 && html.indexOf('\n  toggleMod,', chk) > chk, 'checkModUpdates still ends right before toggleMod,');
  assert.doesNotMatch(html.slice(chk, html.indexOf('\n  toggleMod,', chk)), /renderTour|tourSkip|tourRunVerification/);
});

// ---- Wave 8: tour step in the hash route (append-only) ----
const w8SyncSlice = html.slice(html.indexOf('function syncTabHash'), html.indexOf('\nfunction route()'));
const w8TourSlice = html.slice(html.indexOf('const TOUR_VERSION'), html.indexOf('/** Device settings:'));
const w8Snapshot = {tour: {steps: [
  {step: 'NOTIFICATIONS', status: 'done'},
  {step: 'BATTERY_OPTIMIZATION', status: 'pending'},
  {step: 'SHIZUKU', status: 'pending'},
], next: 'BATTERY_OPTIMIZATION', autoGrantable: [], verificationPlan: []}};
function wave8TourCtx() {
  assert.ok(w8SyncSlice.includes('replaceState') && w8TourSlice.includes('function showTourHash'), 'wave8 tour slices must be found');
  const storeMap = new Map();
  const els = {
    tourBox: {classList: {toggle() {}}, _html: '', _scrolled: false, _focused: false,
      scrollIntoView() { this._scrolled = true; }, focus() { this._focused = true; }},
    tourBanner: {classList: {toggle() {}, add() {}}},
    tourBannerText: {textContent: ''},
    tourBannerDismiss: {},
    tourReopen: {},
  };
  let hashVal = '#phone/permissions', assigns = 0, permRenders = 0;
  const replaced = [];
  const ctx = require('node:vm').createContext({
    $: sel => els[sel.slice(1)] || {},
    setHTML: (el, str) => { el._html = str; },
    esc: s => String(s ?? ''),
    tx: (k, f) => f,
    stored: k => (storeMap.has(k) ? storeMap.get(k) : null),
    store: (k, v) => { storeMap.set(k, v); },
    api: async () => ({}), ask: async () => false, toast: () => {},
    ACT: {permRequest() {}},
    renderPermissions: () => { permRenders++; },
    location: {get hash() { return hashVal; }, set hash(v) { assigns++; hashVal = v; }},
    history: {replaceState(s, t, u) { replaced.push(u); hashVal = u; }},
    console,
  });
  require('node:vm').runInContext(w8SyncSlice + "\nlet tab = 'phone';\n" + w8TourSlice
    + '\nthis.exports = {showTourHash, tourOpenAt, tourClose, tourSkip, renderTour, syncTourHash,'
    + ' get state() { return {tourOpen, tourFocusStep, tourRouteNote}; }};', ctx);
  return {exports: ctx.exports, els, replaced, hash: () => hashVal, assigns: () => assigns, permRenders: () => permRenders};
}

test('wave8: tour slice syncs via syncTabHash only and marks the focused row', () => {
  assert.doesNotMatch(tour, /location\.hash\s*=/, 'tour code never assigns location.hash');
  assert.match(tour, /function showTourHash\(seg, step\)/);
  assert.match(tour, /function tourHashSegs\(\)/);
  assert.match(tour, /syncTabHash\('phone', tourHashSegs\(\)\)/, 'syncTourHash goes through the shared replaceState helper');
  assert.match(tour, /data-tour-row="\$\{esc\(step\)\}"/, 'rows carry their step id for click-to-focus');
  assert.match(tour, /tour-row-focus/, 'the focused row gets the focus class');
  assert.match(tour, /aria-current="step"/, 'the focused row is exposed to assistive tech');
  assert.match(tour, /phone\.tour\.verifyMissingStep/, 'stale-step note reuses the existing catalogue key');
  const routeBody = html.slice(html.indexOf('function route()'), html.indexOf("addEventListener('hashchange', route)"));
  assert.match(routeBody, /showTourHash\(rest\[1\], rest\[2\]\)/, 'route() feeds the tour segments to showTourHash');
});

test('wave8: bare tour opens at the snapshot next step and re-syncs the hash to it', () => {
  const t = wave8TourCtx();
  t.exports.showTourHash('tour', undefined);
  t.exports.renderTour(w8Snapshot);
  assert.equal(t.exports.state.tourFocusStep, 'BATTERY_OPTIMIZATION', 'bare tour resolves to the server next step');
  assert.equal(t.hash(), '#phone/permissions/tour/BATTERY_OPTIMIZATION', 'hash tells the truth after resolution');
  assert.match(t.els.tourBox._html, /tour-row-focus/, 'resolved step row is highlighted');
  assert.match(t.els.tourBox._html, /data-tour-row="BATTERY_OPTIMIZATION"[^>]*aria-current="step"/, 'highlighted row is the resolved step');
  assert.equal(t.assigns(), 0);
});

test('wave8: a valid focused step wins over the snapshot next step', () => {
  const t = wave8TourCtx();
  t.exports.showTourHash('tour', 'SHIZUKU');
  t.exports.renderTour(w8Snapshot);
  assert.equal(t.exports.state.tourFocusStep, 'SHIZUKU');
  assert.equal(t.hash(), '#phone/permissions/tour/SHIZUKU');
  assert.match(t.els.tourBox._html, /data-tour-row="SHIZUKU"[^>]*aria-current="step"/);
});

test('wave8: a stale tour step falls back to the next step with an inline note naming it', () => {
  const t = wave8TourCtx();
  t.exports.showTourHash('tour', 'BOGUS_STEP');
  assert.equal(t.exports.state.tourRouteNote, 'BOGUS_STEP');
  t.exports.renderTour(w8Snapshot);
  assert.equal(t.exports.state.tourFocusStep, 'BATTERY_OPTIMIZATION', 'stale step falls back to the section default (next step)');
  assert.equal(t.hash(), '#phone/permissions/tour/BATTERY_OPTIMIZATION');
  assert.match(t.els.tourBox._html, /Missing step:/, 'inline note shows the existing missing-step wording');
  assert.match(t.els.tourBox._html, /BOGUS_STEP/, 'inline note names the bogus step id');
});

test('wave8: reopen opens at next with scroll+focus retained, dismiss closes and clears the subpath', () => {
  const t = wave8TourCtx();
  t.exports.renderTour(w8Snapshot);
  t.els.tourReopen.onclick();
  assert.deepEqual([t.exports.state.tourOpen, t.exports.state.tourFocusStep], [true, 'BATTERY_OPTIMIZATION'], 'reopen opens the tour at the next step');
  assert.equal(t.hash(), '#phone/permissions/tour/BATTERY_OPTIMIZATION');
  assert.equal(t.els.tourBox._scrolled, true, 'reopen still scrolls the card into view');
  assert.equal(t.els.tourBox._focused, true, 'reopen still focuses the card (focus retained)');
  t.els.tourBannerDismiss.onclick();
  assert.equal(t.exports.state.tourOpen, false, 'dismiss closes the tour');
  assert.equal(t.hash(), '#phone/permissions', 'closing clears the tour subpath');
  assert.equal(t.assigns(), 0);
});

test('wave8: row click focuses that step; skipping the focused step advances or closes', () => {
  const t = wave8TourCtx();
  t.exports.renderTour(w8Snapshot);
  t.els.tourBox.onclick({target: {closest: sel => sel === '[data-tour-row]' ? {dataset: {tourRow: 'SHIZUKU'}} : null}});
  assert.deepEqual([t.exports.state.tourOpen, t.exports.state.tourFocusStep], [true, 'SHIZUKU'], 'row click opens focused on that step');
  assert.equal(t.hash(), '#phone/permissions/tour/SHIZUKU');
  t.exports.tourOpenAt('BATTERY_OPTIMIZATION');
  t.exports.tourSkip('BATTERY_OPTIMIZATION');
  assert.equal(t.exports.state.tourFocusStep, 'SHIZUKU', 'skipping the focused step advances to the next unfinished step');
  assert.equal(t.hash(), '#phone/permissions/tour/SHIZUKU');
  assert.ok(t.permRenders() >= 1, 'skip still re-renders permissions from the snapshot');
  t.exports.tourSkip('SHIZUKU');
  assert.equal(t.exports.state.tourOpen, false, 'skipping the last unfinished focused step closes the tour');
  assert.equal(t.hash(), '#phone/permissions');
  assert.equal(t.assigns(), 0);
});

// ---- Wave 9: route-note keys, in-tour NOTIFICATIONS priming (append-only) ----
const w9Keys = ['route.settings.unknownPane', 'phone.tour.unknownStep',
  'phone.tour.step.NOTIFICATIONS.prime', 'phone.tour.step.NOTIFICATIONS.primeState'];
function w9Catalog(slice) { return new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]])); }
function w9Placeholders(v) { return [...String(v || '').matchAll(/\$\{([^}]+)\}/g)].map(m => m[1]).sort(); }

test('wave9: new route/tour keys exist in en, ar and pt-BR with placeholder parity', () => {
  const en = w9Catalog(i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')));
  const ar = w9Catalog(i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")));
  const pt = w9Catalog(i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.indexOf('let currentLang')));
  for (const key of w9Keys) {
    assert.ok(en.get(key)?.trim(), `${key} missing in en`);
    assert.ok(ar.get(key)?.trim(), `${key} missing in ar`);
    assert.ok(pt.get(key)?.trim(), `${key} missing in pt-BR`);
    assert.deepEqual(w9Placeholders(ar.get(key)), w9Placeholders(en.get(key)), `${key} ar placeholders differ from en`);
    assert.deepEqual(w9Placeholders(pt.get(key)), w9Placeholders(en.get(key)), `${key} pt-BR placeholders differ from en`);
  }
  assert.deepEqual(w9Placeholders(en.get('route.settings.unknownPane')), ['name', 'pane']);
  assert.deepEqual(w9Placeholders(en.get('phone.tour.unknownStep')), ['name']);
  assert.deepEqual(w9Placeholders(en.get('phone.tour.step.NOTIFICATIONS.prime')), [], 'prime is a plain sentence');
  assert.deepEqual(w9Placeholders(en.get('phone.tour.step.NOTIFICATIONS.primeState')), ['state']);
});

test('wave9: settings and tour stale notes use the single new keys, not fragment composition', () => {
  const settingsFn = html.slice(html.indexOf('function showSettingsTab'), html.indexOf("$('#settingsTabs').onclick"));
  assert.match(settingsFn, /typeof tx === 'function'/, 'settings note keeps its typeof tx guard for vm slices');
  assert.match(settingsFn, /t\('route\.settings\.unknownPane', 'Unknown settings pane "\$\{name\}" — showing \$\{pane\} instead\.'\)\.replace\('\$\{name\}', bad\)\.replace\('\$\{pane\}', paneTitle\)/);
  assert.doesNotMatch(settingsFn, /phone\.unknown.*\$\{bad\}/, 'old fragment-composed settings note is gone');
  assert.match(tour, /phone\.tour\.unknownStep/);
  assert.match(tour, /\.replace\('\$\{name\}', tourRouteNote\)/, 'unknownStep interpolates the bogus id via the placeholder pattern');
  assert.doesNotMatch(tour.slice(tour.indexOf('${tourRouteNote ?')), /verifyMissingStep.*tourRouteNote/, 'stale-step note no longer composes verifyMissingStep + raw id');
  assert.match(tour, /phone\.tour\.verifyMissingStep/, 'verification failures still name the missing step with the old key');
});

test('wave9: NOTIFICATIONS priming renders before the step action, with detected state, only while pending/blocked', () => {
  const pendingSnap = {tour: {steps: [
    {step: 'NOTIFICATIONS', status: 'pending'},
    {step: 'BATTERY_OPTIMIZATION', status: 'pending'},
  ], next: 'NOTIFICATIONS', autoGrantable: [], verificationPlan: []}};
  const t = wave8TourCtx();
  t.exports.showTourHash('tour', undefined);
  t.exports.renderTour(pendingSnap);
  const rendered = t.els.tourBox._html;
  assert.match(rendered, /data-tour-prime="NOTIFICATIONS"/, 'priming block is inside the NOTIFICATIONS step');
  assert.match(rendered, /Before you allow notifications:/, 'priming benefit copy renders (tx fallback in the vm harness)');
  assert.match(rendered, /change or turn this off later/, 'priming says it can be changed later');
  assert.match(rendered, /silent or quiet-hours/, 'priming carries the silent-mode note');
  assert.match(rendered, /Detected state: Pending\./, 'priming shows the detected state from the snapshot status');
  const primeAt = rendered.indexOf('data-tour-prime="NOTIFICATIONS"');
  const skipAt = rendered.indexOf('data-tour-skip="NOTIFICATIONS"');
  assert.ok(skipAt > primeAt, 'priming appears before the NOTIFICATIONS step action (skip button) in the row');
  assert.ok(rendered.indexOf('data-tour-row="NOTIFICATIONS"') < primeAt, 'priming stays inside its own step row');
  assert.match(tour, /phone\.tour\.step\.NOTIFICATIONS\.prime/, 'source primes with the new catalogue key');
  assert.ok(tour.indexOf('phone.tour.step.NOTIFICATIONS.prime') < tour.indexOf('data-perm="'), 'source defines priming before the perm action button template');
  // Done and locally-skipped states show no priming (honesty: skipped stays visibly skipped).
  const done = wave8TourCtx();
  done.exports.renderTour({tour: {steps: [{step: 'NOTIFICATIONS', status: 'done'}], next: null, autoGrantable: [], verificationPlan: []}});
  assert.doesNotMatch(done.els.tourBox._html, /data-tour-prime=/, 'no priming once Android reports done');
  const skippedCtx = wave8TourCtx();
  skippedCtx.exports.renderTour(pendingSnap);
  skippedCtx.exports.tourSkip('NOTIFICATIONS');
  skippedCtx.exports.renderTour(pendingSnap);
  assert.doesNotMatch(skippedCtx.els.tourBox._html, /data-tour-prime=/, 'no priming on a locally skipped step');
  assert.match(skippedCtx.els.tourBox._html, /tour-row-skipped/, 'skipped step stays visibly skipped');
});

test('wave9: stale tour step note renders the unknownStep sentence naming the bogus id', () => {
  const t = wave8TourCtx();
  t.exports.showTourHash('tour', 'BOGUS_STEP');
  t.exports.renderTour(w8Snapshot);
  assert.match(t.els.tourBox._html, /Missing step: "BOGUS_STEP" is not a tour step — showing the current step instead\./);
});
