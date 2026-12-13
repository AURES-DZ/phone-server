// Regression test: the overview tab's refresh() must fire api('overview') in
// parallel with api('settings') instead of waiting for settings first.
// Previously the two round trips ran sequentially (settings then overview),
// making the control panel paint slowly on every 5 s poll.
// Run with: node --test tests/dashboard-refresh-parallel.test.cjs
const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const full = html.split('<script>')[2].split('</script>')[0];
// Extract only the refresh() function body (Routing and polling section).
const setTimeoutLine = full.indexOf('if (ms) pollTimer = setTimeout(refresh, ms);');
const end = full.indexOf('}', setTimeoutLine) + 1; // include the function's closing brace
const refreshFn = full.slice(full.indexOf('async function refresh()'), end);
// The settings cache used by refresh() (declared just after api()).
const scStart = full.indexOf('let settingsCache');
const scEnd = full.indexOf('/** POSTs raw bytes', scStart);
const settingsFn = full.slice(scStart, scEnd);

function element() {
  return {textContent: '', setAttribute() {}, removeAttribute() {}, classList: {add() {}, remove() {}, contains() {}, toggle() {}}};
}

function setup() {
  const state = {calls: [], deferred: null};
  const api = async (path) => {
    state.calls.push(path);
    if (path === 'settings') {
      await new Promise(resolve => { state.deferred = resolve; });
      return {cameraEnabled: true, wolEnabled: false};
    }
    if (path === 'overview') {
      return {status: {model: 'x', android: 12, uptime: 100}, modules: {job: null}, metrics: {cpu: 0}};
    }
    return {};
  };
  const context = vm.createContext({
    tab: 'overview', authed: true, seq: 0, pollTimer: 0, busyJob: false, modules: {},
    $: () => element(), document: {hidden: false, addEventListener() {}},
    setTimeout: () => {}, clearTimeout: () => {},
    api, POLL: {overview: 5000}, pageLoaders: {},
    syncCameraNavigation: () => true, noteNodeError: () => {},
    renderCluster: () => Promise.resolve(), renderWall: () => Promise.resolve(),
    renderAi: () => Promise.resolve(), renderNotify: () => Promise.resolve(),
    renderCamera: () => Promise.resolve(), renderWol: () => Promise.resolve(),
    renderSettings: () => Promise.resolve(), renderUpdate: () => Promise.resolve(),
    renderModules: () => Promise.resolve(), renderDeploys: () => Promise.resolve(),
    renderFiles: () => Promise.resolve(), renderSsh: () => Promise.resolve(),
    Promise,
  });
  vm.runInContext(settingsFn + '\n' + refreshFn, context);
  const run = code => vm.runInContext(code, context);
  return {run, state, releaseSettings: () => state.deferred && state.deferred()};
}

test('overview refresh fires api("overview") in parallel with api("settings")', async () => {
  const t = setup();
  // overviewFetch is assigned (api('overview') called) before api('settings') resolves.
  const promise = t.run('refresh()');
  // Allow microtasks to flush so both api calls are dispatched.
  await new Promise(resolve => setTimeout(resolve, 0));
  // Parallelism proof: overview requested while settings is still pending (deferred).
  assert.ok(typeof t.state.deferred === 'function', 'settings response still deferred');
  assert.ok(t.state.calls.includes('overview'), 'overview request was fired');
  assert.ok(t.state.calls.includes('settings'), 'settings request was fired');
  assert.ok(t.state.calls.indexOf('overview') <= t.state.calls.indexOf('settings'),
    'overview fired no later than settings (parallel, not sequential after settings resolves)');
  // Release settings and let refresh() finish.
  t.releaseSettings();
  await promise.catch(() => {});
});

test('non-overview tabs do not fire api("overview")', async () => {
  const t = setup();
  t.run('tab = \'settings\'');
  const promise = t.run('refresh()');
  await new Promise(resolve => setTimeout(resolve, 0));
  assert.ok(t.state.calls.includes('settings'), 'settings request fired for settings tab');
  assert.equal(t.state.calls.filter(c => c === 'overview').length, 0, 'overview not requested for settings tab');
  t.releaseSettings();
  await promise.catch(() => {});
});

test('settings is cached across polls for 30s and refetched on the settings tab', async () => {
  const t = setup();
  const p1 = t.run('refresh()');
  await new Promise(resolve => setTimeout(resolve, 0));
  t.releaseSettings();
  await p1.catch(() => {});
  assert.equal(t.state.calls.filter(c => c === 'settings').length, 1, 'first poll fetches settings');
  // Second poll within the cache window must not fetch settings again.
  const p2 = t.run('refresh()');
  await new Promise(resolve => setTimeout(resolve, 0));
  await p2.catch(() => {});
  assert.equal(t.state.calls.filter(c => c === 'settings').length, 1, 'settings served from cache on the next poll');
  // The settings tab always fetches fresh.
  t.run('tab = \'settings\'');
  const p3 = t.run('refresh()');
  await new Promise(resolve => setTimeout(resolve, 0));
  t.releaseSettings();
  await p3.catch(() => {});
  assert.equal(t.state.calls.filter(c => c === 'settings').length, 2, 'settings tab bypasses the cache');
});

test('an unchanged overview payload skips repainting the widgets', () => {
  const src = full;
  assert.match(src, /let ovSig = '';/);
  assert.match(src, /const sig = JSON\.stringify\(d\);\s*\n\s*if \(sig === ovSig\) return;/);
});
