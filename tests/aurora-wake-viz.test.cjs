'use strict';
// AURORA-08: wake-listener visualization linked to the Runtime Guardian projection (REQ-083).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('wake card carries the guardian-linked visualization powered by real endpoints', () => {
  assert.match(html, /id="auroraWakeViz"/);
  assert.match(html, /function wakeVizHtml\(w, g\)/);
  assert.match(html, /wakeVizHtml\(w, guardianData\)/);
  assert.match(html, /api\('wake-listener',\{local:true\}\)/);
  assert.match(html, /api\('phone\/guardian',\{local:true\}\)/);
  const start = html.indexOf('function wakeVizHtml(w, g)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  assert.doesNotMatch(fn, /Math\.random|setInterval|fetch\(|api\(|fake|mock/i, 'renders passed real data only');
  assert.match(fn, /w\.port/);
  assert.match(fn, /w\.batteryExempt/);
  assert.match(fn, /g\.bootWatchdog|g\.server/);
  for (const key of ['wake.viz.title', 'wake.viz.unavailable', 'wake.viz.port', 'wake.viz.batteryExempt',
    'wake.viz.batteryNotExempt', 'wake.viz.peers', 'wake.viz.lastWake', 'wake.viz.none', 'wake.viz.guardian'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('wake visualization CSS uses tokens and disables ring motion for reduced motion', () => {
  const block = css.slice(css.indexOf('.aurora-wake'), css.indexOf('.aurora-wake') + 2200);
  assert.match(block, /\.aurora-wake \.wake-ring/);
  assert.match(block, /var\(--nx-/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/);
  assert.match(css, /@media \(prefers-reduced-motion: reduce\) \{ \.aurora-wake \.wake-ring \{ animation: none; \} \}/);
});

function runViz() {
  const start = html.indexOf('function wakeVizHtml(w, g)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  const ctx = vm.createContext({
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    dt: (key, fallback) => fallback,
  });
  vm.runInContext(fn + '\nthis.wakeVizHtml = wakeVizHtml;', ctx);
  return ctx.wakeVizHtml;
}

test('VM: wake viz renders real listener + guardian state and honest unavailable state', () => {
  const viz = runViz();
  const missing = viz(null, null);
  assert.match(missing, /nx-state" data-state="error"/);
  assert.match(missing, /Wake listener status unavailable/);
  assert.doesNotMatch(missing, /data-port=/);

  const alive = viz({state: 'alive', port: 8899, enabled: true, hasPeers: true, batteryExempt: true,
    lastWakeAt: 1700000000000, lastPath: 'udp', lastReject: 'replay', updatedAt: 1700000001000},
    {ok: true, server: {running: true, autostart: true}, supervisor: {running: 2, daemons: 3},
     bootWatchdog: {jobArmed: true}, wakeListener: {state: 'alive'}});
  assert.match(alive, /class="aurora-wake" data-state="alive"/);
  assert.match(alive, /8899/);
  assert.match(alive, /data-port="8899"/);
  assert.match(alive, /data-battery="1"/);
  assert.match(alive, /udp/);
  assert.match(alive, /replay/);
  assert.match(alive, /Watchdog armed/);
  assert.match(alive, /Running/);
  assert.doesNotMatch(alive, /NaN|undefined/);

  const stopped = viz({state: 'stopped', port: 8899, enabled: false, hasPeers: false, batteryExempt: false,
    lastWakeAt: 0, lastPath: '', lastReject: '', updatedAt: 0}, {ok: false});
  assert.match(stopped, /data-state="stopped"/);
  assert.match(stopped, /data-battery="0"/);
  assert.match(stopped, /Stopped/);
  assert.doesNotMatch(stopped, /NaN|undefined/);
  const noPort = viz({state: 'needs-permission', batteryExempt: false}, null);
  assert.match(noPort, /data-state="needs-permission"/);
  assert.doesNotMatch(noPort, /data-port="\d+"/, 'never invents a port');
});
