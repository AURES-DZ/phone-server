'use strict';
// AURORA-05: network visualization drawn only from real discovery data (never invented nodes).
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

test('Network page carries the real-data map and wires it into renderNetwork', () => {
  assert.match(html, /id="auroraNetViz"/);
  assert.match(html, /id="auroraNetCard"/);
  assert.match(html, /function paintAuroraNetViz\(d\)/);
  assert.match(html, /paintAuroraNetViz\(d\)/);
  const start = html.indexOf('function paintAuroraNetViz(d)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  assert.match(fn, /d\.discovery\.devices/);
  assert.match(fn, /d\.interfaces|d\.gateway/);
  assert.doesNotMatch(fn, /Math\.random|setInterval|mock|fake/i, 'no invented nodes or timers');
  for (const key of ['network.vizTitle', 'network.vizHint', 'network.vizEmpty', 'network.vizScanning',
    'network.vizThisPhone', 'network.vizStale', 'network.vizMore'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('network map CSS uses tokens only and respects reduced motion', () => {
  const block = css.slice(css.indexOf('.aurora-net'), css.indexOf('.aurora-net') + 2600);
  assert.match(block, /\.aurora-net \.net-map/);
  assert.match(block, /var\(--nx-/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, 'no raw hex');
  assert.match(css, /@media \(prefers-reduced-motion: reduce\) \{ \.aurora-net \.net-link\.live \{ animation: none; \} \}/);
});

function runPaint() {
  const start = html.indexOf('function paintAuroraNetViz(d)');
  const fn = html.slice(start, html.indexOf('\n}', start) + 2);
  const box = {html: ''};
  const ctx = vm.createContext({
    $: sel => (sel === '#auroraNetViz' ? box : null),
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    dt: (key, fallback) => fallback,
    setHTML: (el, h) => { if (el) el.html = h; },
  });
  vm.runInContext(fn + '\nthis.paint = paintAuroraNetViz;', ctx);
  return {box, paint: ctx.paint};
}

test('VM: empty or scanning discovery renders an honest state and invents no nodes', () => {
  const {box, paint} = runPaint();
  paint({interfaces: [{name: 'wlan0', addresses: ['192.168.1.9/24']}], ssid: 'Home WiFi', gateway: ['192.168.1.1'],
    discovery: {running: false, devices: []}});
  assert.match(box.html, /No devices discovered yet/);
  assert.doesNotMatch(box.html, /net-node|<svg/);
  assert.doesNotMatch(box.html, /192\.168\.1\.(?!9\b)\d+/);
  paint({interfaces: [], gateway: [], discovery: {running: true, devices: []}});
  assert.match(box.html, /Scanning the local network/);
  assert.doesNotMatch(box.html, /net-node|<svg/);
});

test('VM: real discovered devices become nodes; stale ones are marked, none are invented', () => {
  const {box, paint} = runPaint();
  paint({
    interfaces: [{name: 'wlan0', addresses: ['192.168.1.9/24']}],
    ssid: 'Home WiFi',
    gateway: ['192.168.1.1'],
    discovery: {running: false, devices: [
      {ip: '192.168.1.1', name: 'Home router', sources: ['mdp', 'tcp'], ports: [80, 443], lastSeen: 1000, found: true},
      {ip: '192.168.1.40', name: 'Gaming PC', sources: ['tcp'], ports: [3389], lastSeen: 900, found: false},
    ]},
  });
  assert.match(box.html, /<svg class="net-map"/);
  assert.match(box.html, /data-total="2"/);
  assert.equal((box.html.match(/class="net-node /g) || []).length + (box.html.match(/class="net-node"/g) || []).length >= 3, true);
  assert.match(box.html, /data-ip="192\.168\.1\.1"/);
  assert.match(box.html, /data-ip="192\.168\.1\.40"/);
  assert.match(box.html, /Home router/);
  assert.match(box.html, /Gaming PC/);
  assert.match(box.html, /data-stale="1"/, 'found=false is marked stale');
  assert.match(box.html, /data-gateway="1"/, 'gateway comes from real data');
  assert.doesNotMatch(box.html, /192\.168\.1\.99/, 'no invented IP');
  assert.doesNotMatch(box.html, /data-ip="[^"]*"[^>]*data-found="1"[^>]*data-stale="1"/);
});

test('VM: large discovery lists cap drawn nodes and say how many real devices remain', () => {
  const {box, paint} = runPaint();
  const devices = Array.from({length: 15}, (_, i) => ({
    ip: `10.0.0.${i + 2}`, name: `Device ${i + 1}`, sources: ['mdp'], ports: [], lastSeen: 1000 + i, found: i < 10,
  }));
  paint({interfaces: [{name: 'wlan0', addresses: ['10.0.0.1/24']}], ssid: 'Lab', gateway: ['10.0.0.1'],
    discovery: {running: false, devices}});
  assert.match(box.html, /data-total="15"/);
  const deviceNodes = box.html.match(/class="net-node[^"]*"[^>]*data-ip="10\.0\.0\./g) || [];
  assert.ok(deviceNodes.length <= 12, `drawn devices ${deviceNodes.length} <= 12`);
  assert.match(box.html, /more discovered/);
  assert.match(box.html, /3 more discovered/);
});
