'use strict';
// DEVICEUI-R1: the cluster device card has a realistic phone header and a per-device
// appearance editor saved in this browser only - never in the phone's real data.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const clusterActivity = fs.readFileSync('app/src/main/java/dev/phoneserver/ClusterActivity.kt', 'utf8');

const lookBlock = () => {
  const from = html.indexOf('const DEVICE_LOOK_KEY');
  const to = html.indexOf('/** "In a call"', from);
  assert.ok(from > 0 && to > from, 'device look block found');
  return html.slice(from, to);
};
const editorBlock = () => {
  const from = html.indexOf('  devLook(b) {');
  const to = html.indexOf('  devOpen(b) {', from);
  assert.ok(from > 0 && to > from, 'editor action found');
  return html.slice(from, to);
};

test('the device header is a phone avatar with the real state, not one generic icon', () => {
  assert.match(html, /function deviceAvatar\(p, look\)/);
  assert.match(html, /class="dev-avatar" data-state="\$\{p\.state\}"/);
  assert.match(html, /aria-hidden="true"/, 'the avatar is decorative; the badges carry the state in text');
  assert.match(html, /<symbol id="i-phone"/, 'a phone glyph exists');
  assert.match(html, /dev-badges/, 'state/self/leader badges sit together');
  assert.match(html, /st\?\.android/, 'the header names the Android version');
});

test('the look is clamped, defaults every fact on and persists per device id', () => {
  const src = lookBlock();
  assert.match(src, /const DEVICE_LOOK_KEY = 'ps\.deviceLook'/);
  assert.match(src, /deviceLooks\(\)\[id\]/, 'looks are keyed by device id');
  assert.match(src, /DEVICE_LOOK_ICONS\.includes\(l\.icon\) \? l\.icon : 'phone'/, 'unknown icons fall back');
  assert.match(src, /DEVICE_LOOK_ACCENTS\.includes\(l\.accent\) \? l\.accent : 'accent'/, 'unknown accents fall back');
  assert.match(src, /l\.facts\?\.\[k\] !== false/, 'facts default to shown');

  const mem = new Map();
  const context = vm.createContext({
    stored: k => (mem.has(k) ? mem.get(k) : null),
    store: (k, v) => (v == null ? mem.delete(k) : mem.set(k, v)),
  });
  vm.runInContext(`${src}\nthis.deviceLook = deviceLook; this.saveDeviceLook = saveDeviceLook;`, context);

  assert.equal(context.deviceLook('a').icon, 'phone', 'defaults to the phone icon');
  assert.equal(context.deviceLook('a').density, 'comfortable');
  assert.equal(Object.values(context.deviceLook('a').facts).every(Boolean), true, 'every fact shows by default');

  context.saveDeviceLook('a', {icon: 'camera', accent: 'ok', density: 'compact', facts: {battery: false}});
  const saved = context.deviceLook('a');
  assert.equal(saved.icon, 'camera');
  assert.equal(saved.accent, 'ok');
  assert.equal(saved.density, 'compact');
  assert.equal(saved.facts.battery, false);
  assert.equal(saved.facts.cpu, true);
  assert.equal(context.deviceLook('b').icon, 'phone', 'another device keeps its own defaults');

  context.saveDeviceLook('b', {icon: '<script>', accent: 'nope', density: 'huge'});
  assert.equal(context.deviceLook('b').icon, 'phone', 'a foreign icon is clamped');
  assert.equal(context.deviceLook('b').accent, 'accent');
  assert.equal(context.deviceLook('b').density, 'comfortable');

  // Corrupt storage never breaks the card.
  mem.set('ps.deviceLook', '{not json');
  assert.equal(context.deviceLook('a').icon, 'phone');
});

test('the editor never touches the phone: it saves locally and re-renders', () => {
  const src = editorBlock();
  assert.match(src, /formDialog\(\{/);
  assert.match(src, /saveDeviceLook\(id, \{/);
  assert.match(src, /renderDevices\(\)/);
  assert.doesNotMatch(src, /api\(/, 'no backend call from the appearance editor');
  assert.match(src, /aria-pressed=/, 'choices are pressed buttons');
  assert.match(src, /aria-label=/, 'every choice has an accessible name');
  assert.match(src, /data-fact=/, 'facts can be toggled');
  assert.match(html, /data-act="devLook"/, 'the card opens the editor');
});

test('actions stay grouped by purpose and the offline state stays honest', () => {
  assert.match(html, /const group = \(label, body\)/);
  assert.match(html, /data-act="devControl"/, 'control actions remain');
  assert.match(html, /data-act="wakeCfg"/, 'maintenance actions remain');
  assert.match(html, /offline \? `disabled title="\$\{esc\(why\)\}"`/, 'offline actions are disabled with the reason');
  assert.match(html, /data-act="removeNode"/, 'remove remains available');
});

test('the appearance labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  const keys = ['devices.lookTitle', 'devices.lookHint', 'devices.icon', 'devices.accent', 'devices.density',
    'devices.facts', 'devices.fact.ram', 'devices.fact.call', 'devices.lookSaved', 'devices.actOpen', 'devices.actControl', 'devices.actPhone',
    'devices.accent.accent', 'devices.accent.ok', 'devices.accent.warn', 'devices.accent.bad', 'devices.accent.info'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
  }
  assert.match(sections.ar, /'devices\.lookTitle': '[^']*بطاقة/, 'Arabic title is translated');
});

test('ClusterActivity uses the phone icon and shows the Android version', () => {
  assert.match(clusterActivity, /selfRow = design\.listRow\(Icon\.Phone/);
  assert.match(clusterActivity, /design\.listRow\(Icon\.Phone, m\.optString\("name"\)/);
  assert.match(clusterActivity, /R\.string\.cluster_live_android/);
  for (const file of ['values', 'values-ar', 'values-pt-rBR']) {
    const xml = fs.readFileSync(`app/src/main/res/${file}/strings.xml`, 'utf8');
    assert.match(xml, /<string name="cluster_live_android">[^<]+<\/string>/, `${file} has the Android label`);
  }
});
