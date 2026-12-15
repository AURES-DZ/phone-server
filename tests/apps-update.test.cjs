// Run with node --test tests/apps-update.test.cjs (no dependencies).
// Keeps every catalog app in app/src/main/assets/apps.json aligned with Phone Server's
// declarative update standards in AGENTS.md.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const catalog = JSON.parse(fs.readFileSync('app/src/main/assets/apps.json', 'utf8'));
const mediaStack = fs.readFileSync('app/src/main/assets/media-stack.sh', 'utf8');
const validKinds = new Set(['apk', 'oci', 'stamp', 'pypi', 'npm', 'manual']);
const validCategories = new Set(['system', 'network', 'media', 'home', 'files', 'dev', 'security', 'mail', 'ai', 'other']);

test('every catalog app declares a known category, so new additions are grouped automatically', () => {
  for (const app of catalog) {
    assert.ok(app.category, `${app.id} is missing category`);
    assert.ok(validCategories.has(app.category), `${app.id} has unknown category "${app.category}"`);
  }
});

test('every catalog app declares a valid update spec', () => {
  for (const app of catalog) {
    assert.ok(app.update && typeof app.update === 'object' && !Array.isArray(app.update), `${app.id} is missing an update spec`);
    assert.ok(validKinds.has(app.update.kind), `${app.id} has unknown update.kind "${app.update.kind}"`);
  }
});

test('apk apps list non-empty packages matching their install script', () => {
  for (const app of catalog.filter(a => a.update.kind === 'apk')) {
    assert.ok(Array.isArray(app.update.packages) && app.update.packages.length > 0, `${app.id} apk packages must be non-empty`);
    for (const pkg of app.update.packages) {
      assert.match(pkg, /^[a-z0-9._+-]+$/, `${app.id} invalid apk package name "${pkg}"`);
    }
    assert.ok(app.install.includes(app.update.packages[0]), `${app.id} install script must install primary package "${app.update.packages[0]}"`);
  }
});

test('oci apps pin immutable image tags (never :latest)', () => {
  for (const app of catalog.filter(a => a.update.kind === 'oci')) {
    const entries = Object.entries(app.images || {});
    assert.ok(entries.length > 0, `${app.id} oci update requires non-empty images`);
    for (const [key, ref] of entries) {
      assert.ok(!ref.endsWith(':latest'), `${app.id} image "${key}" must not use :latest (${ref})`);
      assert.ok(ref.includes(':') || ref.includes('@sha256:'), `${app.id} image "${key}" must pin a version tag or digest (${ref})`);
    }
  }
});

test('stamp apps match their single source of truth', () => {
  const builds = [...mediaStack.matchAll(/^\s+(\w+)\/(\w+)\)\s+v=([\d.]+);\s*echo\s+"(\S+)\s+([0-9a-f]{64})"/gm)];
  const archMap = {arm64: 'aarch64', arm: 'armv7', amd64: 'x86_64'};
  for (const app of catalog.filter(a => a.update.kind === 'stamp')) {
    assert.ok(app.update.file && app.update.file.startsWith('/'), `${app.id} stamp file must be an absolute guest path`);
    if (app.update.source === 'media-stack') {
      const arches = app.arches?.length ? app.arches : Object.keys(archMap);
      for (const a of arches) {
        assert.ok(builds.some(b => b[1] === app.id && b[2] === archMap[a]), `${app.id} missing media-stack build for ${a}`);
      }
      assert.ok(mediaStack.includes('.phoneserver-build'), `${app.id} expected .phoneserver-build marker in media-stack.sh`);
    } else {
      assert.ok(app.update.target && typeof app.update.target === 'string', `${app.id} stamp update needs source or target`);
      if (app.id === 'stalwart') {
        const ver = /VER=(\S+)/.exec(app.install)?.[1];
        const cli = /CLI_VER=(\S+)/.exec(app.install)?.[1];
        assert.equal(app.update.target, `${ver}/${cli}`, 'stalwart update.target must match VER/CLI_VER in install script');
        assert.ok(app.install.includes(app.update.file), 'stalwart install script must write update.file');
      }
    }
  }
});

test('npm apps declare a package and an absolute version stamp written by the install', () => {
  for (const app of catalog.filter(a => a.update.kind === 'npm')) {
    assert.match(app.update.package, /^(@[a-z0-9._-]+\/)?[a-z0-9._-]+$/, `${app.id} invalid npm package`);
    assert.ok(app.update.file && app.update.file.startsWith('/'), `${app.id} npm update.file must be an absolute guest path`);
    assert.ok(app.install.includes(app.update.file), `${app.id} install script must write ${app.update.file}`);
    assert.ok(app.install.includes('registry.npmjs.org'), `${app.id} install script must fetch from the npm registry`);
    assert.ok(app.install.includes('sha512-'), `${app.id} install script must verify the registry integrity hash`);
  }
});

test('install and update scripts never prompt (silent-by-default catalog contract)', () => {
  // Module installs/updates run unattended: a script that waits for a human answer
  // would hang the single-threaded installer. `while IFS= read -r` loops that consume
  // program output are fine; interactive prompts are not.
  const prompts = [
    /(^|[;\n])\s*read\s+-[a-z]*p\b/,
    /(^|[;\n])\s*read\s+[A-Za-z_][A-Za-z0-9_]*\s*(;|#|$)/,
    /\[y\/n\]/i,
    /Press (Enter|any key)/i,
    /\bapt-get install\b(?!.*\s-y\b)/,
    /(^|[;\n])\s*pause\b/,
  ];
  const scriptsOf = v => typeof v === 'string' ? [v] : Array.isArray(v) ? v.filter(x => typeof x === 'string')
    : v && typeof v === 'object' ? Object.values(v).filter(x => typeof x === 'string') : [];
  for (const app of catalog) {
    for (const field of ['install', 'update']) {
      for (const script of scriptsOf(app[field])) {
        for (const pat of prompts) {
          assert.doesNotMatch(script, pat, `${app.id} ${field} script must never prompt (${pat}): ${script.match(pat)?.[0]}`);
        }
      }
    }
  }
});

test('pypi apps declare package and venv matching install script', () => {
  for (const app of catalog.filter(a => a.update.kind === 'pypi')) {
    assert.ok(app.update.package && /^[a-zA-Z0-9._-]+$/.test(app.update.package), `${app.id} invalid pypi package`);
    assert.ok(app.update.venv && app.update.venv.startsWith('/'), `${app.id} pypi venv must be an absolute guest path`);
    assert.ok(app.install.includes(app.update.venv), `${app.id} install script must create ${app.update.venv}`);
    assert.ok(app.install.includes(app.update.package), `${app.id} install script must install ${app.update.package}`);
  }
});
