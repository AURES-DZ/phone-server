// Guards the anti-forget method: docs/ROADMAP.md must exist and every feature line must carry a
// status marker, so a requested item can't silently lose its tracking.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const file = path.join(__dirname, '..', 'docs', 'ROADMAP.md');

test('the roadmap exists and every item is tracked', () => {
  assert.ok(fs.existsSync(file), 'docs/ROADMAP.md must exist');
  const lines = fs.readFileSync(file, 'utf8').split('\n');
  const items = lines.filter(l => /^- \[[ x~]\]/.test(l));
  assert.ok(items.length >= 20, `expected the full feature list, got ${items.length} items`);
  for (const l of items) assert.match(l, /^- \[[ x~]\] \S/, `untracked item: ${l}`);
});

test('the roadmap still names the hard Android limits', () => {
  const text = fs.readFileSync(file, 'utf8');
  assert.match(text, /INSTALL_FAILED_VERSION_DOWNGRADE/);
  assert.match(text, /Device Owner/);
});

test('Contents, the Status snapshot and Totals match the checkboxes', () => {
  // Hand-edited summaries drift; tools/roadmap-count.mjs owns them and --check refuses stale values.
  const run = require('node:child_process').spawnSync(process.execPath, ['tools/roadmap-count.mjs', '--check'], {
    cwd: path.join(__dirname, '..'), encoding: 'utf8',
  });
  assert.equal(run.status, 0, `roadmap-count --check failed:\n${run.stdout}${run.stderr}`);
});
