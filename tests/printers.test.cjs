'use strict';
// PRINT-R1: printers and device inventory - real state only, local addresses only,
// nothing printed without an explicit action.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/PrinterCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/PrinterCoreTest.kt', 'utf8');
const printers = fs.readFileSync('app/src/main/java/dev/phoneserver/Printers.kt', 'utf8');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {
      method,
      headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    return {status: res.status, data: await res.json()};
  };
  return {request};
}

test('the pure core owns every rule and is unit-tested', () => {
  for (const rule of ['fun parseAddress', 'fun parseMac', 'fun isPrivateHost', 'fun merge', 'class EscPos', 'fun text', 'fun cut', 'fun drawerKick', 'MAX_PAYLOAD']) {
    assert.ok(core.includes(rule), `PrinterCore has ${rule}`);
  }
  assert.doesNotMatch(core, /import android\./, 'the core has no Android imports');
  for (const c of ['addressRefusesPublicHostsBadPortsAndJunk', 'bluetoothMacIsNormalizedOrRefused', 'mergeKeepsSavedEntriesAndDedupesByAddress', 'escPosIsBoundedAndReportsTruncation', 'escPosCommandsAndReceipt']) {
    assert.ok(coreTest.includes(c), `PrinterCoreTest covers ${c}`);
  }
});

test('the Android layer probes only private LAN hosts and is honest about USB', () => {
  assert.match(printers, /PrinterCore\.probeHosts\(lanHosts\(\)\)/, 'the probe list is filtered and capped by the core');
  assert.match(printers, /isSiteLocalAddress/, 'only site-local interfaces are used');
  assert.match(printers, /networkPrefixLength\.toInt\(\) < 24/, 'no scan wider than a /24');
  assert.match(printers, /InetSocketAddress\(host, port\), 250/, 'short connect timeouts');
  assert.match(printers, /PrinterCore\.PORTS/, 'the bounded port list');
  assert.match(printers, /USB printing is not supported yet/, 'USB support is not claimed');
  assert.match(printers, /createRfcommSocketToServiceRecord/, 'Bluetooth uses the serial profile on request');
  assert.match(printers, /usb\.requestPermission/, 'USB permission is requested from Android');
  assert.match(printers, /catch \(_: SecurityException\)|catch \(e: SecurityException\)/, 'a missing permission degrades');
});

test('no multi-declarator val or expression-body return (CI compile guard)', () => {
  for (const file of ['Printers.kt', 'PhoneTelephony.kt', 'DashboardPrinterRoutes.kt']) {
    const src = fs.readFileSync('app/src/main/java/dev/phoneserver/' + file, 'utf8');
    assert.doesNotMatch(src, /val \w+ = [^\n]*, \w+ = /, `${file} splits its vals`);
  }
  const printersSrc = fs.readFileSync('app/src/main/java/dev/phoneserver/Printers.kt', 'utf8');
  assert.doesNotMatch(printersSrc, /fun probe\(p:[^)]*\): String\? = try/, 'probe uses a block body');
  assert.doesNotMatch(printersSrc, /fun send\(p:[^)]*payload[^)]*\): String\? = try/, 'send uses a block body');
});

test('the dashboard has one Devices & printers card with real actions', () => {
  assert.match(html, /id="printersBox"/);
  for (const act of ['prDiscover', 'prAdd', 'prTest', 'prPrint', 'prRemove', 'prUsb']) assert.match(html, new RegExp(`data-act="${act}"`), act);
  assert.match(html, /api\('printers'\)/);
  assert.match(html, /api\('printers\/' \+ path/);
  assert.match(html, /id="prAddress"[^>]*dir="ltr"/, 'addresses stay LTR');
  assert.match(html, /type="button" data-act="prPrint"/, 'printing is an explicit button');
  // No automatic print: the print request only exists inside the print dialog action.
  const printCalls = html.split("printerAction('print'").length - 1;
  assert.equal(printCalls, 1, 'one print call, from the action');
});

test('every printer label exists exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  const keys = ['print.title', 'print.discover', 'print.hint', 'print.kind', 'print.kind.network', 'print.kind.bluetooth',
    'print.kind.usb', 'print.address', 'print.add', 'print.otherDevices', 'print.none', 'print.test', 'print.print',
    'print.status.unknown', 'print.status.found', 'print.status.reachable', 'print.status.error',
    'print.bt.unavailable', 'print.bt.none', 'print.use', 'print.usb.allowed', 'print.usb.ask', 'print.usb.request',
    'print.usb.none', 'print.usb.limit', 'print.foundCount', 'print.hosts', 'print.sent', 'print.printTitle', 'print.printText'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
  }
  assert.match(sections.ar, /'print\.title': '[^']*الطابعات/, 'Arabic title is translated');
  assert.match(sections.en, /'print\.hint': '[^']*candidate, not a confirmed printer/, 'no universal compatibility claim');
  assert.match(sections.en, /'print\.hint': '[^']*nothing prints without asking/, 'no silent printing');
});

test('the mock lists devices and refuses public printer addresses', async t => {
  const f = await fixture(t);
  const list = await f.request('printers');
  assert.equal(list.status, 200);
  assert.equal(list.data.saved[0].kind, 'network');
  assert.equal(list.data.usb[0].hasPermission, false, 'USB permission is real, not assumed');
  assert.equal(list.data.bluetooth.devices[0].address, 'AA:BB:CC:DD:EE:FF');
  assert.equal(list.data.usbPrinting, false, 'USB printing is not claimed');

  const found = await f.request('printers/discover', 'POST', {});
  assert.equal(found.data.ok, true);
  assert.ok(found.data.found.length >= 1);

  const local = await f.request('printers/add', 'POST', {name: 'Office', kind: 'network', address: '192.168.1.60', port: 9100});
  assert.equal(local.status, 200);
  assert.equal(local.data.printer.saved, true);
  const publicHost = await f.request('printers/add', 'POST', {name: 'Public', kind: 'network', address: '8.8.8.8', port: 9100});
  assert.equal(publicHost.status, 400, 'the public internet is never a printer target');

  const printed = await f.request('printers/print', 'POST', {id: 'pt-demo', text: 'hello'});
  assert.equal(printed.data.ok, true);
  assert.ok(printed.data.bytes > 0);
  const empty = await f.request('printers/print', 'POST', {id: 'pt-demo', text: '   '});
  assert.equal(empty.data.ok, false, 'an empty print is refused, not faked');

  const ok = await f.request('printers/test', 'POST', {id: 'pt-demo'});
  assert.equal(ok.data.status, 'reachable');
  const bad = await f.request('printers/test', 'POST', {id: 'missing'});
  assert.equal(bad.data.ok, false);

  const usb = await f.request('printers/usb', 'POST', {name: '/dev/bus/usb/001/002'});
  assert.equal(usb.data.pending, true, 'the answer is pending, not granted');
});
