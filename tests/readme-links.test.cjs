'use strict';
// Guards the owner-facing docs against the mistakes that shipped in the 1.0.45 README:
// links under the old personal account, hardcoded versioned release links, missing local images,
// and a README version claim that no longer matches version.properties.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = f => fs.readFileSync(path.join(root, f), 'utf8');
const walk = dir => fs.readdirSync(path.join(root, dir), {withFileTypes: true})
  .flatMap(e => e.isDirectory() ? walk(path.join(dir, e.name)) : [path.join(dir, e.name)]);

// The documentation surface: README, the published site, user guides and the docs tooling.
const docsFiles = [
  'README.md',
  'desktop/README.md',
  'tools/marketing/check-site.mjs',
  'tools/marketing/README.md',
  '.github/ISSUE_TEMPLATE/config.yml',
  ...walk('docs/guides').filter(f => f.endsWith('.md')),
  ...walk('site').filter(f => /\.(?:html|txt|xml|json|js)$/.test(f)),
];
const version = /^VERSION_NAME=(.+)$/m.exec(read('version.properties'))[1].trim();

test('docs never point at the old personal account', () => {
  for (const file of docsFiles) {
    assert.doesNotMatch(read(file), /mecheri-abdellatif-dz/, `${file} still uses the old GitHub account; the repo is AURES-DZ`);
  }
});

test('download links are version-agnostic latest-release links', () => {
  for (const file of docsFiles) {
    const text = read(file);
    assert.doesNotMatch(text, /releases\/(?:download|tag)\/v\d/,
      `${file} hardcodes a versioned release link; link releases/latest (or latest/download/SHA256SUMS) instead`);
  }
  for (const file of ['README.md', 'site/index.html']) {
    const text = read(file);
    assert.match(text, /https:\/\/github\.com\/AURES-DZ\/phone-server\/releases\/latest/, `${file} needs an explicit latest release link`);
    assert.match(text, /releases\/latest\/download\/SHA256SUMS/, `${file} should link the latest SHA256SUMS`);
  }
});

test('every local image and file referenced by the README exists', () => {
  const readme = read('README.md');
  const targets = new Set();
  for (const m of readme.matchAll(/\]\(([^)]+)\)/g)) targets.add(m[1]);
  for (const m of readme.matchAll(/\b(?:src|poster)="([^"]+)"/g)) targets.add(m[1]);
  for (const m of readme.matchAll(/\bsrcset="([^"]+)"/g)) {
    for (const part of m[1].split(',')) targets.add(part.trim().split(/\s+/)[0]);
  }
  let checked = 0;
  for (const raw of targets) {
    const target = raw.trim().split(/\s+/)[0];
    if (!target || /^(?:https?:|#|mailto:|tel:|data:|javascript:|\/\/)/.test(target)) continue;
    const rel = decodeURIComponent(target.split('#')[0].split('?')[0]);
    if (!rel) continue;
    checked++;
    assert.ok(fs.existsSync(path.join(root, rel)), `README references a missing local file: ${target}`);
  }
  assert.ok(checked > 20, `expected the README to reference its local screenshots and docs (checked ${checked})`);
});

test('every local image referenced by the site exists', () => {
  let checked = 0;
  for (const file of walk('site').filter(f => f.endsWith('.html'))) {
    const html = fs.readFileSync(path.join(root, file), 'utf8');
    for (const m of html.matchAll(/\b(?:src|poster)="(\/[^"]+)"/g)) {
      const rel = decodeURIComponent(m[1].split('#')[0].split('?')[0]).replace(/^\/+/, '');
      if (!rel) continue;
      checked++;
      assert.ok(fs.existsSync(path.join(root, 'site', rel)), `${file} references a missing site asset: /${rel}`);
    }
  }
  assert.ok(checked > 100, `expected the site to reference its images and videos (checked ${checked})`);
});

test('README version claims match version.properties', () => {
  const readme = read('README.md');
  const claims = [...readme.matchAll(/Phone Server is \*\*([^*]+)\*\*/g)].map(m => m[1].trim());
  assert.ok(claims.length > 0, 'the README Download section must state the current version');
  for (const claim of claims) assert.equal(claim, version, `README claims ${claim}, version.properties is ${version}`);
  // The website checker documents the same version; keep all three in step.
  const expected = /softwareVersion!=='([^']+)'/.exec(read('tools/marketing/check-site.mjs'))[1];
  assert.equal(expected, version, 'tools/marketing/check-site.mjs expects a different version than version.properties');
});
