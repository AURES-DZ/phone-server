#!/usr/bin/env node
// Preflight gate for Phone Server (REQ-20261221-013).
//
// A single, named gate for the failure classes that used to appear only after a long
// Gradle/native build:
//
//   1. docs/status.json drift    — generate the handoff index to a temp file and diff it
//   2. roadmap summaries         — tools/roadmap-count.mjs --check
//   3. NOTES ledger structure    — tests/notes.test.cjs
//   4. README owner/version/link — tests/readme-links.test.cjs
//   5. version consistency       — version.properties vs status.json vs Gradle
//   6. native patches            — every patch is a real unified diff and is referenced
//   7. changed-files test subset — the cheapest node tests that cover the changed paths
//   8. workflow policy           — SHA-pinned actions, tag-safe concurrency, failure logs
//
// Usage:
//   node tools/preflight.mjs                  # all checks + changed-files quick tests
//   node tools/preflight.mjs --no-tests       # static checks only
//   node tools/preflight.mjs --base=<sha>     # explicit diff base for the quick tests
//
// Environment: PREFLIGHT_BASE_SHA (CI uses the push/PR base), GITHUB_ACTIONS for log hints.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const argv = process.argv.slice(2);
const noTests = argv.includes('--no-tests');
const baseArg = (() => {
  const eq = argv.find(a => a.startsWith('--base='));
  if (eq) return eq.slice('--base='.length);
  const i = argv.indexOf('--base');
  return i >= 0 ? argv[i + 1] || '' : '';
})();
const only = (() => {
  const eq = argv.find(a => a.startsWith('--only='));
  return eq ? eq.slice('--only='.length) : '';
})();

const read = rel => fs.readFileSync(path.join(root, rel), 'utf8');
const exists = rel => fs.existsSync(path.join(root, rel));

function runNode(args, timeout = 120_000) {
  return spawnSync(process.execPath, args, {
    cwd: root,
    encoding: 'utf8',
    timeout,
    env: { ...process.env, CI: process.env.CI || '1' },
  });
}

function tail(text, lines = 24) {
  const all = String(text || '').trimEnd().split(/\r?\n/);
  return all.slice(-lines).join('\n');
}

function failingTests(output) {
  const names = [];
  for (const line of String(output || '').split(/\r?\n/)) {
    const m = /^\s*not ok \d+\s+-\s+(.+?)\s*$/.exec(line);
    if (m) names.push(m[1]);
  }
  return [...new Set(names)];
}

function expectOk(label, result) {
  if (result.status !== 0) {
    const why = result.error ? result.error.message : `exit ${result.status}`;
    const output = `${result.stdout || ''}\n${result.stderr || ''}`;
    const names = failingTests(output);
    const named = names.length ? `\nFailing tests (${names.length}):\n${names.map(n => `  - ${n}`).join('\n')}` : '';
    // Keep the full TAP tail; a gate that hides the failing test names is itself a defect.
    throw new Error(`${label} failed (${why})${named}\n${tail(output, 60)}`);
  }
  return result;
}

const checks = [];
function check(name, fn) {
  if (only && !name.toLowerCase().includes(only.toLowerCase())) return;
  checks.push({ name, fn });
}

// --- 1. generated handoff index -------------------------------------------------------------
check('status.json index', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'phone-server-preflight-'));
  const temp = path.join(dir, 'status.json');
  try {
    expectOk('handoff generator', runNode(['tools/handoff.mjs', '--out', temp]));
    if (!exists('docs/status.json')) throw new Error('docs/status.json is missing');
    const want = JSON.parse(fs.readFileSync(temp, 'utf8'));
    const have = JSON.parse(read('docs/status.json'));
    // generatedAt moves on every run and branch depends on the checkout (CI is detached).
    for (const key of ['generatedAt', 'branch']) { delete want[key]; delete have[key]; }
    const differing = Object.keys(want).filter(k => JSON.stringify(want[k]) !== JSON.stringify(have[k]));
    if (differing.length) {
      throw new Error(`docs/status.json is stale (${differing.join(', ')}) — run \`node tools/handoff.mjs\``);
    }
    return `${Object.keys(want).length} indexed fields match the generator`;
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

// --- 2. roadmap summaries -------------------------------------------------------------------
check('roadmap counts', () => {
  const r = expectOk('roadmap-count --check', runNode(['tools/roadmap-count.mjs', '--check']));
  return tail(r.stdout, 2);
});

// --- 3. NOTES ledger structure --------------------------------------------------------------
check('NOTES ledger', () => {
  expectOk('tests/notes.test.cjs', runNode(['--test', 'tests/notes.test.cjs']));
  return 'report/cause/fix/status fields present';
});

// --- 4. README owner/version/link guard -----------------------------------------------------
check('README guard', () => {
  expectOk('tests/readme-links.test.cjs', runNode(['--test', 'tests/readme-links.test.cjs']));
  return 'owner, latest-release links and local targets valid';
});

// --- 5. version consistency -----------------------------------------------------------------
check('version consistency', () => {
  const version = /^VERSION_NAME=(.+)$/m.exec(read('version.properties'))?.[1]?.trim();
  if (!version) throw new Error('version.properties has no VERSION_NAME');
  const status = JSON.parse(read('docs/status.json'));
  if (status.version !== version) {
    throw new Error(`docs/status.json says ${status.version}, version.properties says ${version} — run \`node tools/handoff.mjs\``);
  }
  const gradle = read('app/build.gradle.kts');
  const gv = /versionName\s*=\s*"([^"]+)"/.exec(gradle)?.[1];
  if (gv && gv !== version) throw new Error(`app/build.gradle.kts versionName is ${gv}, version.properties is ${version}`);
  const notes = `docs/releases/v${version}.md`;
  if (!exists(notes)) throw new Error(`${notes} is missing for the current version`);
  return `${version} matches status.json, Gradle and ${notes}`;
});

// --- 6. native patches ---------------------------------------------------------------------
check('native patches', () => {
  const dir = path.join(root, 'native', 'patches');
  const patches = fs.readdirSync(dir).filter(f => f.endsWith('.patch')).sort();
  if (!patches.length) throw new Error('native/patches has no patches');
  const scripts = fs.readdirSync(path.join(root, 'native'))
    .filter(f => f.endsWith('.sh')).map(f => read(`native/${f}`)).join('\n');
  const prefixes = ['caddy-cel-v2', 'ffmpeg-', 'proot-', 'tailscale-'];
  for (const name of patches) {
    const body = read(`native/patches/${name}`);
    if (!body.includes('\n@@ ')) throw new Error(`${name} has no hunk header (not a unified diff)`);
    if (!/^--- /m.test(body) || !/^\+\+\+ /m.test(body)) throw new Error(`${name} has no ---/+++ file headers`);
    const basename = name.replace(/\.patch$/, '');
    const referenced = scripts.includes(name) || prefixes.some(p => basename.startsWith(p) && scripts.includes(p));
    if (!referenced) throw new Error(`${name} is not applied by any native/*.sh build script`);
  }
  return `${patches.length} patches are valid unified diffs and referenced by a build script`;
});

// --- 8. workflow policy (SHA pins, tag-safe concurrency, failure logs) ----------------------
check('workflow policy', () => {
  const dir = path.join(root, '.github', 'workflows');
  const files = fs.readdirSync(dir).filter(f => /\.ya?ml$/.test(f)).sort();
  let uses = 0;
  const problems = [];
  for (const file of files) {
    const text = read(`.github/workflows/${file}`);
    for (const [i, line] of text.split(/\r?\n/).entries()) {
      const m = /^\s*(?:-\s*)?uses:\s*([^\s#]+)/.exec(line);
      if (!m || m[1].startsWith('./') || m[1].startsWith('docker://')) continue;
      uses++;
      if (!/@[0-9a-f]{40}$/.test(m[1])) problems.push(`${file}:${i + 1} is not SHA-pinned: ${m[1]}`);
    }
  }
  if (uses === 0) problems.push('no third-party actions found — expected the workflow inventory');

  const build = read('.github/workflows/build.yml');
  if (!/cancel-in-progress:\s*\$\{\{\s*github\.event_name == 'pull_request'\s*\}\}/.test(build)) {
    problems.push('build.yml must cancel only pull_request runs');
  }
  if (!/if:\s*failure\(\)/.test(build) || !/actions\/upload-artifact@[0-9a-f]{40}/.test(build)) {
    problems.push('build.yml must upload failure logs with a pinned upload-artifact action');
  }
  const release = read('.github/workflows/release.yml');
  if (!/^concurrency:/m.test(release) || !/cancel-in-progress:\s*false/.test(release) ||
      !/group:\s*release-\$\{\{\s*github\.event\.inputs\.tag \|\| github\.ref_name\s*\}\}/.test(release)) {
    problems.push('release.yml must lock per tag with cancel-in-progress: false (never cancel a release)');
  }
  const desktop = read('.github/workflows/desktop.yml');
  if (/^concurrency:/m.test(desktop) && /cancel-in-progress:\s*true/.test(desktop)) {
    problems.push('desktop.yml must not cancel tag releases');
  }
  if (problems.length) throw new Error(problems.join('\n'));
  return `${uses} action references are 40-hex pinned; tag releases are never cancelled; failure logs wired`;
});

// --- 7. changed-files-aware quick test subset ----------------------------------------------
const MAP = [
  [/^tests\/.*\.test\.cjs$/i, f => [f]],
  [/^app\/src\/main\/assets\/dashboard/i, () => ['tests/dashboard-syntax.test.cjs']],
  [/^app\/src\/main\/java\/dev\/phoneserver\/Dashboard.*\.kt$/i, () => ['tests/dashboard-route-snapshot.test.cjs', 'tests/dashboard-routes.test.cjs', 'tests/dashboard-syntax.test.cjs']],
  [/^tools\/dashboard-routes\.mjs$/i, () => ['tests/dashboard-route-snapshot.test.cjs']],
  [/^app\/src\/main\/assets\//i, () => ['tests/encoding.test.cjs']],
  [/^app\/src\/main\/(?:java|res)\/|^app\/src\/main\/AndroidManifest\.xml$/i, () => ['tests/device-control.test.cjs', 'tests/foreground-service.test.cjs']],
  [/^native\//i, () => ['tests/native-patch.test.cjs']],
  [/^\.github\/workflows\//i, () => ['tests/workflows.test.cjs']],
  [/^tools\//i, () => ['tests/handoff.test.cjs', 'tests/roadmap.test.cjs', 'tests/release-docs.test.cjs']],
  [/^docs\/NOTES\.md$/i, () => ['tests/notes.test.cjs', 'tests/handoff.test.cjs']],
  [/^docs\/ROADMAP\.md$/i, () => ['tests/roadmap.test.cjs', 'tests/handoff.test.cjs']],
  [/^docs\/releases\//i, () => ['tests/handoff.test.cjs', 'tests/notes.test.cjs']],
  [/^docs\//i, () => ['tests/handoff.test.cjs', 'tests/notes.test.cjs']],
  [/^version\.properties$/i, () => ['tests/handoff.test.cjs', 'tests/notes.test.cjs', 'tests/readme-links.test.cjs', 'tests/control-panel-quality.test.cjs']],
  [/^(?:README\.md|docs\/guides\/|site\/)/i, () => ['tests/readme-links.test.cjs', 'tests/release-docs.test.cjs']],
];

function git(args) {
  const r = spawnSync('git', args, { cwd: root, encoding: 'utf8', timeout: 30_000 });
  return r.status === 0 ? r.stdout.trim() : '';
}

function changedFiles() {
  const base = baseArg || process.env.PREFLIGHT_BASE_SHA || '';
  const parts = [];
  if (base && !/^0+$/.test(base)) parts.push(git(['diff', '--name-only', '--diff-filter=ACMR', `${base}...HEAD`])
    || git(['diff', '--name-only', '--diff-filter=ACMR', base, 'HEAD']));
  if (!parts.some(Boolean)) parts.push(git(['diff', '--name-only', '--diff-filter=ACMR', 'HEAD^', 'HEAD']));
  // A local run must also see uncommitted work; CI is clean so these add nothing there.
  parts.push(git(['diff', '--name-only', '--diff-filter=ACMR', 'HEAD']));
  parts.push(git(['ls-files', '--others', '--exclude-standard']));
  return [...new Set(parts.join('\n').split(/\r?\n/).filter(Boolean))].sort();
}

check('changed-files quick tests', () => {
  if (noTests) return 'skipped with --no-tests';
  const files = changedFiles();
  if (!files.length) return 'no diff base available — full suite still runs in CI';
  const selected = new Set();
  for (const file of files) {
    for (const [re, pick] of MAP) if (re.test(file)) pick(file).forEach(t => selected.add(t));
  }
  const runnable = [...selected].filter(exists).sort();
  if (!runnable.length) return `${files.length} changed files, none mapped to a quick test`;
  expectOk(`quick tests (${runnable.join(', ')})`, runNode(['--test', ...runnable], 180_000));
  return `${files.length} changed files → ${runnable.join(', ')}`;
});

// ---------------------------------------------------------------------------------------------
const results = [];
let failed = false;
for (const { name, fn } of checks) {
  const started = Date.now();
  try {
    const detail = fn();
    const ms = Date.now() - started;
    results.push({ name, ok: true, detail, ms });
    console.log(`PASS  ${name}${detail ? ` — ${detail}` : ''} (${ms} ms)`);
  } catch (error) {
    failed = true;
    results.push({ name, ok: false, detail: error.message, ms: Date.now() - started });
    console.error(`FAIL  ${name}\n${String(error.message).replace(/^/gm, '      ')}`);
  }
}
const passed = results.filter(r => r.ok).length;
console.log(`\npreflight: ${passed}/${results.length} checks passed`);
if (failed) {
  console.error('Preflight failed. Fix the named check(s) above before pushing; CI runs this before the heavy jobs.');
  process.exit(1);
}
console.log('Preflight OK — generated files, version/tag, native patches and workflow policy agree.');