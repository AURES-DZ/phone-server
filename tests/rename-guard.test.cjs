// Rename guard (radical sweep, 15 Dec 2026): shipped code, assets, scripts,
// workflows and tests carry no legacy brand tokens outside the two named
// exceptions — GitHub HOMEDROID_* secret fallbacks in release.yml (dropped
// after the first clean signed build, clean-slate item) and historical
// published-asset names in release-docs/UpdaterTest fixtures. The HD-1080p
// Jellyfin profile name is a resolution label, not a brand token.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const ROOTS = ['app/src', 'tools', 'tests', 'site', 'native', '.github/workflows'];
const TEXT_EXT = new Set(['.kt', '.java', '.sh', '.js', '.cjs', '.mjs', '.yml', '.yaml',
  '.json', '.html', '.css', '.xml', '.properties', '.gradle', '.toml', '.go', '.patch']);
const SKIP_FILES = new Set([
  'tests/rename-guard.test.cjs',
  'tests/release-docs.test.cjs',
  'app/src/test/java/dev/phoneserver/UpdaterTest.kt',
]);

function walk(dir, out) {
  for (const e of fs.readdirSync(dir, {withFileTypes: true})) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) walk(p, out);
    else if (e.isFile() && TEXT_EXT.has(path.extname(e.name).toLowerCase())) out.push(p);
  }
  return out;
}

test('rename sweep: no homedroid/HD-/hdm_ tokens outside the two named exceptions', () => {
  const offenders = [];
  for (const root of ROOTS) {
    if (!fs.existsSync(root)) continue;
    for (const file of walk(root, [])) {
      const rel = file.split(path.sep).join('/');
      if (SKIP_FILES.has(rel)) continue;
      let text;
      try { text = fs.readFileSync(file, 'utf8'); } catch { continue; }
      const lines = text.split('\n');
      lines.forEach((line, i) => {
        if (rel === '.github/workflows/release.yml' && line.includes('HOMEDROID_')) return;
        const clean = line.split('HD-1080p').join('');
        if (/homedroid/i.test(clean) || /hdm_/.test(clean) || /\bHD-[A-Za-z0-9]/.test(clean)) {
          offenders.push(`${rel}:${i + 1}: ${line.trim().slice(0, 120)}`);
        }
      });
    }
  }
  assert.deepEqual(offenders, [], 'legacy brand tokens remain:\n' + offenders.join('\n'));
});
