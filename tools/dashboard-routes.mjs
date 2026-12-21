#!/usr/bin/env node
// Route snapshot generator for DASH-R2 (REQ-20261221-012).
//
// Extracts every dispatch branch from Dashboard*.kt (the thin core plus the domain route
// modules) into a stable JSON inventory: method, path, status and response shape. The
// snapshot is committed before the structural split and must stay byte-identical after each
// step; duplicate (method, path) declarations fail the check.
//
//   node tools/dashboard-routes.mjs           # print the inventory
//   node tools/dashboard-routes.mjs --write   # regenerate docs/dashboard-routes.json
//   node tools/dashboard-routes.mjs --check   # fail when the snapshot is stale or has duplicates
import fs from 'node:fs';
import path from 'node:path';

const root = process.cwd();
const dir = path.join(root, 'app/src/main/java/dev/phoneserver');
const snapshotPath = path.join(root, 'docs/dashboard-routes.json');
const SUBPREFIX = {
  clusterRoute: 'cluster', cameraRoute: 'camera', vaultRoute: 'vault', tailscaleRoute: 'tailscale',
  emergencyRoute: 'emergency', adguardHandle: 'adguard', dnsForward: 'dns-forward',
};
const ROUTE_FN = name => name === 'route' || name === 'handle' || name in SUBPREFIX || /Routes$/.test(name);

function stringsIn(text) {
  return [...text.matchAll(/"([^"]*)"/g)].map(m => m[1]);
}

function parseBranch(cond, body, prefix) {
  const methods = [...cond.matchAll(/r\.method\s*==\s*"([A-Z]+)"/g)].map(m => m[1]);
  const paths = new Set();
  for (const m of cond.matchAll(/seg\s*==\s*listOf\(([^)]*)\)/g)) {
    const parts = stringsIn(m[1]);
    if (parts.length) paths.add('/api/' + [prefix, ...parts].filter(Boolean).join('/'));
  }
  // r.path == "/x" / r.path.startsWith("/x/") in handle()
  if (!paths.size && cond.includes('r.path')) {
    for (const m of cond.matchAll(/r\.path\s*==\s*"([^"]+)"/g)) paths.add(m[1]);
    for (const m of cond.matchAll(/r\.path\.startsWith\("([^"]+)"\)/g)) {
      paths.add(m[1].endsWith('/') ? m[1] + '**' : m[1] + '/**');
    }
    for (const m of cond.matchAll(/"(\/[^"]*)"\s*,\s*"(\/[^"]*)"/g)) { paths.add(m[1]); paths.add(m[2]); }
  }
  if (!paths.size && cond.includes('seg')) {
    const hasSize = /seg\.size\s*==\s*\d+/.test(cond);
    const first = /seg\.firstOrNull\(\)\s*==\s*"([^"]+)"/.exec(cond)?.[1]
      || (!hasSize ? /seg\[0\]\s*==\s*"([^"]+)"/.exec(cond)?.[1] : null);
    if (first) {
      const second = /seg\.getOrNull\(1\)\s*==\s*"([^"]+)"/.exec(cond)?.[1]
        || /seg\[1\]\s*==\s*"([^"]+)"/.exec(cond)?.[1];
      const inSet = /seg\.(?:getOrNull\(1\)|\[1\])\s*in\s*setOf\(([^)]*)\)/.exec(cond);
      const base = [prefix, first].filter(Boolean).join('/');
      if (inSet) for (const s of stringsIn(inSet[1])) paths.add(`/api/${base}/${s}/**`);
      else if (second) paths.add(`/api/${base}/${second}/**`);
      else paths.add(`/api/${base}/**`);
    }
    // Fixed segment positions: seg.size == N && seg[0] == "a" && seg[2] == "b"
    if (!paths.size && /seg\.size\s*==\s*\d+/.test(cond)) {
      const size = Number(/seg\.size\s*==\s*(\d+)/.exec(cond)[1]);
      const slots = new Array(size).fill(null);
      let expanded = false;
      for (const m of cond.matchAll(/seg\[(\d+)\]\s*==\s*"([^"]+)"/g)) slots[Number(m[1])] = m[2];
      for (const m of cond.matchAll(/seg\[(\d+)\]\s*in\s*setOf\(([^)]*)\)/g)) {
        const vals = stringsIn(m[2]);
        if (vals.length === 1) slots[Number(m[1])] = vals[0];
        else {
          expanded = true;
          for (const v of vals) {
            const copy = [...slots]; copy[Number(m[1])] = v;
            paths.add('/api/' + [prefix, ...copy.map((x, i) => x ?? (i === size - 1 && size >= 3 ? ':action' : ':id'))].filter(Boolean).join('/'));
          }
        }
      }
      if (!expanded && slots.some(Boolean)) {
        const tokens = slots.map((x, i) => x ?? (i === size - 1 && size >= 3 ? ':action' : ':id'));
        paths.add('/api/' + [prefix, ...tokens].filter(Boolean).join('/'));
      }
    }
    if (!paths.size && /seg\.size\s*>=\s*3/.test(cond)) {
      const a = /seg\[0\]\s*==\s*"([^"]+)"/.exec(cond)?.[1];
      if (a) paths.add(`/api/${[prefix, a, ':id', ':action'].filter(Boolean).join('/')}`);
    }
    if (!paths.size && /seg\.size\s*==\s*2/.test(cond)) {
      const a = /seg\[0\]\s*==\s*"([^"]+)"/.exec(cond)?.[1];
      if (a) paths.add(`/api/${[prefix, a, ':id'].filter(Boolean).join('/')}`);
    }
  }
  if (!paths.size) return [];

  const statuses = new Set();
  if (/Response\.error\(/.test(body)) for (const m of body.matchAll(/Response\.error\((\d+)/g)) statuses.add(m[1]);
  if (/Response\.json\(|Response\.ok\(|Response\(|bytesWithEtag\(|jsonWithEtag\(/.test(body)) statuses.add('200');
  let status = [...statuses].sort().join('/');
  let shape;
  if (/bytesWithEtag\(/.test(body)) shape = 'bytes+etag';
  else if (/jsonWithEtag\(/.test(body)) shape = 'json+etag';
  else if (/prometheusMetrics\(|Response\(200,.*"text\//.test(body)) shape = 'text';
  else if (/Response\.json\(|Response\.ok\(|Response\(/.test(body)) shape = 'json';
  else {
    const delegated = /(?:^|[^A-Za-z])([a-zA-Z_]\w*)(?:Route\(|\.handle\(|\.api\(|\.handleDocs\(|\.proxy\(|\.ingest\(|\.hook\()/.exec(body);
    const called = /(?:^|[^A-Za-z])([a-zA-Z_]\w+)\s*\(/.exec(body.replace(/\b(?:if|when|for|while|return|Response|JSONObject|JSONArray|let|also|runCatching|takeIf|takeUnless|filter|map|mapNotNull|joinToString|getOrNull|listOf|setOf|Pair|Triple)\b/g, ' '));
    if (delegated) { shape = `delegated:${delegated[1]}`; status = status || 'delegated'; }
    else if (called) { shape = `call:${called[1]}`; status = status || 'handler'; }
    else { shape = 'unknown'; status = status || 'unknown'; }
  }
  if (!status) status = ['bytes+etag', 'json+etag', 'text', 'json'].includes(shape) ? '200' : 'handler';
  const method = methods.length ? methods.sort().join('|') : 'ANY';
  return [...paths].sort().map(p => ({ method, path: p, status, shape }));
}

function scanFile(file) {
  const text = fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, '');
  const lines = text.split(/\r?\n/);
  const entries = [];
  let fn = '';
  for (let i = 0; i < lines.length; i++) {
    const f = /^( {0,4})(?:(?:private|internal|public|protected|override|suspend|inline)\s+)*fun\s+(?:Dashboard\.)?(\w+)\s*\(/.exec(lines[i]);
    if (f) fn = f[2];
    if (!ROUTE_FN(fn)) continue;
    const line = lines[i];
    if (/^\s*\/\//.test(line)) continue;
    const arrow = line.indexOf('->');
    if (arrow < 0) continue;
    const cond = line.slice(0, arrow).trim();
    if (!/\bseg\b|\br\.path\b/.test(cond)) continue;
    if (/^(?:else|val|var|return|if\s*\()/.test(cond)) continue;
    const indent = (line.match(/^\s*/) || [''])[0].length;
    const body = [line.slice(arrow + 2)];
    for (let j = i + 1; j < lines.length && j < i + 80; j++) {
      const next = lines[j];
      const ind = (next.match(/^\s*/) || [''])[0].length;
      if (ind === indent && (next.includes('->') || /^\s*(?:else|\})/.test(next))) break;
      if (ind < indent) break;
      body.push(next);
    }
    const prefix = SUBPREFIX[fn] || '';
    entries.push(...parseBranch(cond, body.join('\n'), prefix));
  }
  return entries;
}

const files = fs.readdirSync(dir).filter(f => /^Dashboard.*\.kt$/.test(f)).sort()
  .map(f => path.join(dir, f));
const all = files.flatMap(scanFile)
  .sort((a, b) => `${a.path}\0${a.method}`.localeCompare(`${b.path}\0${b.method}`) || a.shape.localeCompare(b.shape));
const snapshot = { version: 1, routes: all };

const mode = process.argv[2] || '';
const json = JSON.stringify(snapshot, null, 2) + '\n';
if (mode === '--write') {
  fs.writeFileSync(snapshotPath, json);
  console.log(`dashboard routes: wrote ${all.length} entries from ${files.length} files`);
} else if (mode === '--check') {
  const seen = new Map();
  const dupes = [];
  for (const r of all) {
    const key = `${r.method} ${r.path}`;
    if (seen.has(key)) dupes.push(key);
    seen.set(key, r);
  }
  if (dupes.length) {
    console.error('duplicate dashboard route declarations:\n' + dupes.join('\n'));
    process.exit(1);
  }
  if (!fs.existsSync(snapshotPath)) {
    console.error('docs/dashboard-routes.json is missing — run `node tools/dashboard-routes.mjs --write`');
    process.exit(1);
  }
  const have = fs.readFileSync(snapshotPath, 'utf8');
  if (have !== json) {
    const before = JSON.parse(have).routes || [];
    const b = new Map(before.map(r => [`${r.method} ${r.path}`, r]));
    const a = new Map(all.map(r => [`${r.method} ${r.path}`, r]));
    const added = [...a.keys()].filter(k => !b.has(k));
    const removed = [...b.keys()].filter(k => !a.has(k));
    const changed = [...a.keys()].filter(k => b.has(k) && JSON.stringify(a.get(k)) !== JSON.stringify(b.get(k)));
    console.error(`docs/dashboard-routes.json is stale — run \`node tools/dashboard-routes.mjs --write\`\n` +
      `added: ${added.join(', ') || '-'}\nremoved: ${removed.join(', ') || '-'}\nchanged: ${changed.join(', ') || '-'}`);
    process.exit(1);
  }
  console.log(`dashboard routes match: ${all.length} entries, 0 duplicates`);
} else {
  for (const r of all) console.log(`${r.method.padEnd(11)} ${r.path.padEnd(48)} ${r.status.padEnd(14)} ${r.shape}`);
  console.log(`${all.length} entries from ${files.length} files`);
}