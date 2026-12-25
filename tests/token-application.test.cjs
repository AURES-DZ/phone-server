'use strict';
// REQ-136 appearance application gate: generated token layer is linked/served, application
// CSS uses --nx-* tokens only (zero raw hex outside generated token definitions), and the
// surface screenshot matrix covers overview/ai/printers at 360/412 x ar/en x light/dark.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {spawnSync} = require('node:child_process');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const tokens = JSON.parse(read('tokens.json'));
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');
const tokensCss = read('app/src/main/assets/tokens.css');
const {renderTokens} = require('../tools/design-tokens.cjs');

const START = '/* DESIGN-TOKENS:START';
const END = '/* DESIGN-TOKENS:END */';

test('tokens.css is generated from tokens.json and linked before dashboard.css', () => {
  assert.equal(tokensCss, renderTokens(tokens) + '\n', 'run node tools/design-tokens.cjs --write');
  const link = html.indexOf('<link rel="stylesheet" href="/tokens.css">');
  const cssLink = html.indexOf('<link rel="stylesheet" href="/dashboard.css">');
  assert.ok(link > 0, 'dashboard.html links /tokens.css');
  assert.ok(cssLink > link, 'tokens.css loads before dashboard.css');
  const server = read('app/src/main/java/dev/phoneserver/Dashboard.kt');
  assert.match(server, /r\.path == "\/tokens\.css"/);
  assert.match(server, /ctx\.assets\.open\("tokens\.css"\)/);
  const check = spawnSync(process.execPath, ['tools/design-tokens.cjs', '--check'], {cwd: root, encoding: 'utf8'});
  assert.equal(check.status, 0, check.stderr || check.stdout);
});

test('dashboard.css applies --nx-* only, with zero raw hex outside generated definitions', () => {
  const a = css.indexOf(START);
  const b = css.indexOf(END, a) + END.length;
  assert.ok(a > 0 && b > a, 'generated token region present');
  const application = css.slice(0, a) + css.slice(b);
  const raw = [...application.matchAll(/#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{4}|[0-9a-fA-F]{3})(?![0-9a-zA-Z_-])/g)].map(m => m[0]);
  assert.equal(raw.length, 0, `raw hex outside token definitions: ${raw.slice(0, 8).join(', ')}`);
  const nx = (application.match(/var\(--nx-[a-zA-Z0-9_-]+\)/g) || []).length;
  assert.ok(nx >= 500, `application CSS uses --nx-* tokens (${nx})`);
  assert.ok(tokensCss.includes('--nx-bg: var(--bg)'), 'generated --nx-* aliases exist');
  assert.ok(tokens.web.literals && Object.keys(tokens.web.literals).length >= 10, 'literals live in tokens.json');
  for (const [id, hex] of Object.entries(tokens.web.literals)) {
    assert.match(hex, /^#[0-9a-f]{3,8}$/, id);
    assert.ok(tokensCss.includes(`--nx-literal-${id}: ${hex};`), `generated literal ${id}`);
  }
});

test('Playwright surface matrix covers overview/ai/printers x 360/412 x ar/en x light/dark', () => {
  const visual = read('tests/dashboard-mock/visual-check.cjs');
  assert.match(visual, /async function runSurfaceMatrix\(/);
  assert.match(visual, /screens: \{ overview: '#overview', ai: '#ai', printers: '#devices' \}/);
  assert.match(visual, /widths: \[360, 412\]/);
  assert.match(visual, /langs: \['en', 'ar'\]/);
  assert.match(visual, /themes: \['light', 'dark'\]/);
  assert.match(visual, /surface-\$\{screen\}-\$\{w\}-\$\{lang\}-\$\{theme\}\.png/);
  assert.match(visual, /if \(!surfaceMatrix\.pass\) issues\.push\(JSON\.stringify\(\{surfaceMatrix\}\)\)/);
  assert.match(visual, /const surfaceMatrix = await runSurfaceMatrix\(/);
});
