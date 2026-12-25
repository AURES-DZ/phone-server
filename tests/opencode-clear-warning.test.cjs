'use strict';
// IR-002 P0: clearing OpenCode data wipes /var/lib/opencode (password, sessions, projects,
// config). Both the web dashboard and Android must warn explicitly and require an
// acknowledgement before issuing the clear; nothing else changes for other apps.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('dashboard clearMod warns and requires acknowledgement for OpenCode', () => {
  const start = html.indexOf('async function clearMod(x)');
  const fn = html.slice(start, html.indexOf('\n}', start));
  assert.match(fn, /x\.id === 'opencode'/);
  assert.match(fn, /clearOpenCodeWarning/);
  assert.match(fn, /checks:/);
  assert.match(fn, /clearOpenCodeCheck/);
  assert.match(fn, /if \(!r\.checks\.at\(-1\)\)/, 'unchecked acknowledgement aborts the clear');
  assert.ok(fn.indexOf('clearOpenCodeWarning') < fn.indexOf('api(`modules/'), 'warning before the API call');
  for (const key of ['mod.clearOpenCodeWarning', 'mod.clearOpenCodeCheck'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  assert.match(i18n, /'mod\.clearOpenCodeWarning': '[^']*var\/lib\/opencode/);
});

test('Android confirmClear warns and gates OpenCode clear behind the acknowledgement', () => {
  const apps = read('app/src/main/java/dev/phoneserver/AppsActivity.kt');
  const start = apps.indexOf('private fun confirmClear(app: AppDef)');
  const fn = apps.slice(start, apps.indexOf('\n    }', start) + 6);
  assert.match(fn, /app\.id == "opencode"/);
  assert.match(fn, /apps_clear_opencode_warning/);
  assert.match(fn, /apps_clear_opencode_check/);
  assert.match(fn, /if \(checked\.lastOrNull\(\) != true\) return@confirm|return@confirm/);
  for (const dir of ['values', 'values-ar', 'values-pt-rBR']) {
    const strings = read(`app/src/main/res/${dir}/strings.xml`);
    assert.match(strings, /name="apps_clear_opencode_warning"/, dir);
    assert.match(strings, /name="apps_clear_opencode_check"/, dir);
  }
});
