'use strict';
// RG-P9: one calm Runtime Guardian status card on Overview, from the real local projection.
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

test('Overview carries the guardian card wired to the real local projection', () => {
  assert.match(html, /id="auroraGuardianCard"/);
  assert.match(html, /id="auroraGuardianBody"/);
  assert.match(html, /function guardianCardHtml\(g\)/);
  assert.match(html, /async function paintGuardianCard\(\)/);
  assert.match(html, /api\('phone\/guardian', \{local: true\}\)/);
  assert.match(html, /paintGuardianCard\(\)/);
  const start = html.indexOf('function guardianCardHtml(g)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  assert.doesNotMatch(fn, /Math\.random|setInterval|fetch\(|fake|mock/i, 'pure renderer from passed guardian data');
  assert.match(fn, /g\.bootWatchdog/);
  assert.match(fn, /g\.wakeListener/);
  assert.match(fn, /g\.server/);
  for (const key of ['guardian.cardTitle', 'guardian.cardOpen', 'guardian.unavailable', 'guardian.watchdog',
    'guardian.armedBadge', 'guardian.partialBadge', 'guardian.downBadge'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('guardian card CSS is token-only and calm', () => {
  const block = css.slice(css.indexOf('.aurora-guardian'), css.indexOf('.aurora-guardian') + 1600);
  assert.match(block, /\.aurora-guardian \.guardian-facts/);
  assert.match(block, /var\(--nx-/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/);
});

function runCard() {
  const start = html.indexOf('function guardianCardHtml(g)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  const ctx = vm.createContext({
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    dt: (key, fallback) => fallback,
  });
  vm.runInContext(fn + '\nthis.guardianCardHtml = guardianCardHtml;', ctx);
  return ctx.guardianCardHtml;
}

test('VM: guardian card reflects real server/watchdog/wake state and honest unavailable state', () => {
  const card = runCard();
  const missing = card(null);
  assert.match(missing, /nx-state" data-state="stale"/);
  assert.match(missing, /Guardian status unavailable/);
  const ok = card({ok: true, server: {running: true, autostart: true},
    bootWatchdog: {jobArmed: true, intervalMinutes: 15},
    wakeListener: {state: 'alive'}, wakeAfterForceStop: false});
  assert.match(ok, /data-state="ok"/);
  assert.match(ok, /Protected/);
  assert.match(ok, /Watchdog armed/);
  assert.match(ok, /alive/);
  assert.match(ok, /force-stopped/);
  assert.doesNotMatch(ok, /NaN|undefined/);
  const partial = card({ok: true, server: {running: true, autostart: false}, bootWatchdog: {jobArmed: false}, wakeListener: {state: 'stopped'}});
  assert.match(partial, /data-state="warn"/);
  assert.match(partial, /Watchdog off/);
  const down = card({ok: true, server: {running: false, autostart: false}, bootWatchdog: {jobArmed: false}, wakeListener: {state: 'stopped'}});
  assert.match(down, /data-state="bad"/);
  assert.match(down, /Server down/);
});
