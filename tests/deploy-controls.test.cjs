'use strict';
// Stop, Start and Restart controls for deployments: the Deployments page buttons, the
// dialogs they post to and the server actions behind them (owner request 2026-12-31).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const routes = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardModuleRoutes.kt', 'utf8');
const supervisor = fs.readFileSync('app/src/main/java/dev/phoneserver/Supervisor.kt', 'utf8');

function controls() {
  const a = html.indexOf('// Stop, Start and Restart for a deployment');
  const b = html.indexOf('function drawDepList', a);
  assert.ok(a > 0 && b > a, 'depControls helper is present');
  const ctx = vm.createContext({esc: s => String(s), icon: s => `<i>${s}</i>`});
  vm.runInContext(html.slice(a, b) + '\nthis.depControls = depControls;', ctx);
  return ctx.depControls;
}

test('deployment cards show Stop + Restart while running and Start when stopped', () => {
  const c = controls();
  const running = c({id: 'blog', name: 'Blog', commit: 'abc123', state: 'running'});
  assert.match(running, /data-act="depStop"[^>]*data-id="blog"/);
  assert.match(running, /data-act="depRestart"/);
  assert.doesNotMatch(running, /data-act="depStart"/);
  for (const s of ['starting', 'sleeping', 'degraded', 'backoff']) {
    assert.match(c({id: 'x', name: 'X', commit: 'abc', state: s}), /data-act="depStop"/, s);
  }
  const stopped = c({id: 'blog', name: 'Blog', commit: 'abc123', state: 'stopped'});
  assert.match(stopped, /data-act="depStart"/);
  assert.doesNotMatch(stopped, /data-act="depStop"/);
  assert.doesNotMatch(stopped, /data-act="depRestart"/);
  const failed = c({id: 'blog', name: 'Blog', commit: 'abc123', state: 'failed'});
  assert.match(failed, /data-act="depStart"/);
  assert.match(failed, /data-act="depRestart"/);
  // Not built yet: nothing to stop or restart.
  assert.equal(c({id: 'blog', name: 'Blog', commit: null, state: 'stopped'}), '');
});

test('deployment buttons exist in the list card and the detail header', () => {
  const list = html.slice(html.indexOf('function drawDepList'), html.indexOf('function depHead'));
  const head = html.slice(html.indexOf('function depHead'), html.indexOf('function depOverview'));
  assert.match(list, /depControls\(x, 'btn sm'\)/);
  assert.match(head, /depControls\(d\)/);
});

test('Stop, Start and Restart buttons post to the deployment actions', () => {
  for (const [act, path] of [['depStop', 'stop'], ['depStart', 'start'], ['depRestart', 'restart']]) {
    assert.match(html, new RegExp(`${act}: b => run\\(api\\(\\\`deploys/\\$\\{encodeURIComponent\\(b\\.dataset\\.id\\)\\}/${path}\\\``));
  }
});

test('the server handles stop, start and restart for a deployment', () => {
  const fn = routes.slice(routes.indexOf('internal fun Dashboard.deployAction'), routes.indexOf('internal fun Dashboard.deleteDeploy'));
  assert.match(fn, /"stop" ->/);
  assert.match(fn, /"start", "restart" ->/);
  assert.match(fn, /cfg\.servicesStopped = cfg\.servicesStopped \+ name/);
  assert.match(fn, /cfg\.servicesStopped = cfg\.servicesStopped - name/);
  assert.match(fn, /dm\?\.stopNow\(\)/);
  assert.match(fn, /dm\.startNow\(\)/);
  assert.match(fn, /dm\.restart\(\)/);
  assert.match(fn, /deploys\.spec\(d, alpine\) == null/);
  // Restarting a daemon whose loop already ended must start it again, not ask a dead loop to restart.
  assert.match(supervisor, /if \(thread\?\.isAlive != true\) \{\s*log\.add\("! restart requested \(starting again\)"\)\s*startNow\(\)\s*return\s*\}/);
});
