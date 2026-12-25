#!/usr/bin/env node
// SECMON-R1 baseline inventory: reproducible, dependency-free checks over tracked files.
// No network calls, no secret values printed. Run with --json for machine output.
import {execFileSync} from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const root = process.cwd();
const tracked = execFileSync('git', ['-C', root, 'ls-files'], {encoding: 'utf8'}).split('\n').filter(Boolean);
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const skipExt = /\.(png|jpg|jpeg|webp|gif|webm|jar|woff2?|apk|gguf|ico)$/i;

const HIGH_CONFIDENCE = [
  ['github_pat', /github_pat_[A-Za-z0-9_]{60,}/],
  ['ghp', /ghp_[A-Za-z0-9]{36}/],
  ['aws_ak', /AKIA[0-9A-Z]{16}/],
  ['slack', /xox[baprs]-[A-Za-z0-9-]{20,}/],
  ['openai_sk', /(?<![A-Za-z0-9])sk-(?!test|1|SECRET|proj-test)[A-Za-z0-9_-]{32,}/],
];
const PEM = /-----BEGIN ([A-Z ]*)PRIVATE KEY-----/g;

let realHits = 0, placeholderHits = 0, scanned = 0;
const realFiles = [], placeholderFiles = new Set();
for (const f of tracked) {
  if (skipExt.test(f) || f.startsWith('site/img/')) continue;
  let text;
  try { text = read(f); } catch { continue; }
  scanned++;
  for (const [name, re] of HIGH_CONFIDENCE) {
    const m = re.exec(text);
    if (m) { realHits++; realFiles.push({file: f, rule: name}); }
  }
  // PEM blocks: only flag a real-looking key body (long base64); placeholders/fixtures are classified.
  PEM.lastIndex = 0;
  let m;
  while ((m = PEM.exec(text))) {
    const rest = text.slice(m.index + m[0].length).replace(/\s+/g, '');
    const body = (rest.match(/^[A-Za-z0-9+/=]+/) || [''])[0];
    const fixturePath = /(^|\/)(tests|app\/src\/test)\//.test(f);
    if (body.length >= 120 && !fixturePath) { realHits++; realFiles.push({file: f, rule: 'pem_private_key'}); }
    else { placeholderHits++; placeholderFiles.add(f); }
  }
}

const manifest = read('app/src/main/AndroidManifest.xml');
const totalPermissions = (manifest.match(/<uses-permission\b/g) || []).length;
const exportedComponents = (manifest.match(/android:exported="true"/g) || []).length;
const exportedNames = [...manifest.matchAll(/<(activity|activity-alias|service|receiver|provider)\b[^>]*>/g)]
  .map(m => m[0]).filter(tag => /android:exported="true"/.test(tag))
  .map(tag => (tag.match(/android:name="([^"]+)"/) || [])[1]).filter(Boolean);

const gradlePath = tracked.find(f => /^app\/build\.gradle(\.kts)?$/.test(f));
const gradle = gradlePath ? read(gradlePath) : '';
const dependencies = [...gradle.matchAll(/(\w*[Ii]mplementation)\s*\(?["']([^"']+)["']/g)]
  .map(m => ({config: m[1], coord: m[2]}));

const workflows = tracked.filter(f => /^\.github\/workflows\/.*\.ya?ml$/.test(f));
let actionRefs = 0, actionRefsUnpinned = 0, gitleaksPinned = false;
for (const f of workflows) {
  const y = read(f);
  for (const m of y.matchAll(/^\s*-?\s*uses:\s*([^\s#]+)/gm)) {
    actionRefs++;
    if (!/@[0-9a-f]{40}$/.test(m[1])) actionRefsUnpinned++;
  }
  if (/gitleaks_8\.\d+\.\d+_linux_x64\.tar\.gz/.test(y) && /gitleaks detect --source \. --config \.gitleaks\.toml --redact --exit-code 1/.test(y)) gitleaksPinned = true;
}

const out = {
  generatedAt: new Date().toISOString(),
  trackedFiles: tracked.length,
  scannedTextFiles: scanned,
  secretPatterns: {realHits, realFiles, placeholderOrFixtureHits: placeholderHits, placeholderFiles: [...placeholderFiles].sort()},
  manifest: {totalPermissions, exportedComponents, exportedNames, usesCleartextTraffic: /android:usesCleartextTraffic="true"/.test(manifest), allowBackupDisabled: /android:allowBackup="false"/.test(manifest)},
  dependencies,
  ci: {workflowFiles: workflows.length, actionRefs, actionRefsUnpinned, gitleaksPinned},
};

if (process.argv.includes('--json')) {
  console.log(JSON.stringify(out, null, 2));
} else {
  console.log(`SECMON baseline: ${out.trackedFiles} tracked files, ${scanned} scanned`);
  console.log(`secret patterns: ${realHits} real hit(s), ${placeholderHits} placeholder/fixture PEM(s)`);
  console.log(`manifest: ${totalPermissions} permissions, ${exportedComponents} exported components (cleartext=${out.manifest.usesCleartextTraffic}, allowBackupDisabled=${out.manifest.allowBackupDisabled})`);
  console.log(`dependencies: ${dependencies.map(d => d.coord).join(', ') || 'none'}`);
  console.log(`CI: ${workflows.length} workflows, ${actionRefs} action refs, ${actionRefsUnpinned} unpinned, gitleaks=${gitleaksPinned}`);
}
if (realHits > 0) process.exit(2);
