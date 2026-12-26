'use strict';
// AURORA-02/03/04: motion tokens + reduced motion, a heartbeat driven only by real poll
// state (flat when stopped), and a Server Core strip built only from /api/overview data.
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

test('overview carries the living Server Core card with real-state-only rendering', () => {
  assert.match(html, /id="auroraCore"/);
  assert.match(html, /class="beat/);
  assert.match(html, /function paintAuroraCore\(d\)/);
  assert.match(html, /paintAuroraCore\(d\)/);
  const start = html.indexOf('function paintAuroraCore(d)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  assert.match(fn, /d\.status/);
  assert.match(fn, /d\.services/);
  assert.doesNotMatch(fn, /Math\.random|setInterval|fake|mock/i, 'no fake telemetry or timers');
  assert.match(fn, /running/);
  assert.match(fn, /stopped/);
  for (const key of ['aurora.core.title', 'aurora.core.running', 'aurora.core.stopped', 'aurora.core.services', 'aurora.core.cpu', 'aurora.core.memory', 'aurora.core.storage', 'aurora.core.battery', 'aurora.core.uptime'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('motion tokens + reduced-motion disable the heartbeat animation', () => {
  const block = css.slice(css.indexOf('.aurora-core'), css.indexOf('.aurora-core') + 2000);
  assert.match(block, /var\(--nx-duration-normal\)/);
  assert.match(css, /@keyframes auroraBeat/);
  assert.match(css, /@media \(prefers-reduced-motion: reduce\) \{[\s\S]*?\.aurora-core \.beat[\s\S]*?animation: none/);
  assert.match(block, /var\(--nx-ok\)|var\(--nx-bad\)|var\(--nx-surface/);
});

test('VM: stopped overview renders flat with zero invented values; running uses real metrics', () => {
  const start = html.indexOf('function paintAuroraCore(d)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  const mkEl = () => ({attrs: {}, html: '', textContent: '', classList: {on: new Set(), toggle(c, v) { v ? this.on.add(c) : this.on.delete(c); }},
    setAttribute(k, v) { this.attrs[k] = String(v); }});
  const els = {'#auroraCore': mkEl(), '#auroraCoreBody': mkEl()};
  const ctx = vm.createContext({
    $: sel => els[sel] || null,
    esc: s => String(s),
    tx: (k, f) => f,
    ago: s => `${s}s`,
    setHTML: (el, h) => { if (el) el.html = h; },
  });
  vm.runInContext(fn + '\nthis.paintAuroraCore = paintAuroraCore;', ctx);
  // Stopped service: flat state class, stopped label, no invented CPU/RAM numbers.
  ctx.paintAuroraCore({status: {running: false}, services: [], metrics: {cpu: 0}});
  assert.ok(els['#auroraCore'].classList.on.has('flat'));
  assert.match(els['#auroraCoreBody'].html, /Stopped|stopped|متوقف/);
  assert.doesNotMatch(els['#auroraCoreBody'].html, /NaN|undefined/);
  // Running with real overview numbers.
  ctx.paintAuroraCore({status: {running: true, uptime: 3600, battery: 77, ramFreeMb: 3000, ramTotalMb: 6000, storageFreeMb: 10, storageTotalMb: 40, metrics: {cpu: 12.5}},
    services: [{name: 'sshd', state: 'running'}, {name: 'caddy', state: 'stopped'}]});
  assert.ok(!els['#auroraCore'].classList.on.has('flat'));
  assert.match(els['#auroraCoreBody'].html, /12\.5/);
  assert.match(els['#auroraCoreBody'].html, /77/);
  assert.match(els['#auroraCoreBody'].html, /1 \/ 2|1\/2/);
});
