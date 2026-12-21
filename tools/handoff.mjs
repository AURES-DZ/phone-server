// Generates docs/status.json: a machine-readable snapshot of what is open, so development can be
// resumed from any machine or agent without reading the whole ledgers.
// Run from the repository root: node tools/handoff.mjs
import fs from 'node:fs';
import { execSync } from 'node:child_process';

const read = f => (fs.existsSync(f) ? fs.readFileSync(f, 'utf8') : '');
const lines = f => read(f).split(/\r?\n/);
const version = (read('version.properties').match(/VERSION_NAME=(.+)/) || [, '?'])[1].trim();

/** Open and partial items from the roadmap, with their section. */
function roadmapItems() {
  const out = [];
  let section = '';
  for (const line of lines('docs/ROADMAP.md')) {
    const h = /^## (.+)$/.exec(line);
    if (h) section = h[1];
    const m = /^- \[([ ~])\] (.+)$/.exec(line.trim());
    if (m) out.push({ section, state: m[1] === '~' ? 'partial' : 'open', text: m[2].slice(0, 260) });
  }
  return out;
}

/** Notes whose status is still open or awaiting a device check. */
function openNotes() {
  const out = [];
  let release = '';
  let title = '';
  let status = '';
  const flush = () => {
    if (title && status && /^(Open|Fixed — needs device check)/.test(status)) out.push({ release, title, status });
  };
  for (const line of lines('docs/NOTES.md')) {
    const h = /^## (.+)$/.exec(line);
    if (h) { release = h[1].trim(); continue; }
    const t = /^### (.+)$/.exec(line);
    if (t) { flush(); title = t[1].trim(); status = ''; continue; }
    const s = /^- \*\*Status:\*\* (.+)$/.exec(line);
    if (s) status = s[1].trim().slice(0, 220);
  }
  flush();
  return out;
}

/** The newest published release notes file. */
function latestRelease() {
  const dir = 'docs/releases';
  if (!fs.existsSync(dir)) return null;
  const files = fs.readdirSync(dir).filter(f => /^v\d+\.\d+\.\d+\.md$/.test(f))
    .sort((a, b) => a.localeCompare(b, undefined, { numeric: true }));
  return files.at(-1) ?? null;
}

/** The mission table from docs/MISSIONS.md: id, scope and state. */
function missions() {
  const out = [];
  for (const line of lines('docs/MISSIONS.md')) {
    const m = /^\| \*\*(MISSION-\d{3})\*\* \| .*? \| (.+?) \| ([A-Z ]+?) \|$/.exec(line.trim());
    if (m) out.push({ id: m[1], scope: m[2].trim(), state: m[3].trim() });
  }
  return out;
}

/** The "Current checkpoint" fenced block from the execution ledger. */
function checkpoint() {
  const text = read('docs/EXECUTION-MASTER-LEDGER.md');
  // The ledger is written on Windows too, so the fence ends with \r\n and the block keeps its \r.
  const m = /## Current checkpoint[\s\S]*?```\r?\n([\s\S]*?)```/.exec(text);
  if (!m) {
    if (text.includes('## Current checkpoint')) {
      console.warn('handoff: found "## Current checkpoint" but could not parse its fenced block — status.json will have checkpoint: null');
    }
    return null;
  }
  const out = {};
  for (const line of m[1].split(/\r?\n/)) {
    const kv = /^([A-Za-z][A-Za-z ]+):\s+(.+)$/.exec(line.trim());
    if (kv) out[kv[1].trim()] = kv[2].trim();
  }
  return Object.keys(out).length ? out : null;
}

/** Open security findings from the ledger table. */
function findings() {
  const out = [];
  for (const line of lines('docs/EXECUTION-MASTER-LEDGER.md')) {
    const m = /^\| (FINDING-\d{3}) \| (.+?) \| (.+?) \| (.+?) \| (.+?) \|$/.exec(line.trim());
    if (m) out.push({ id: m[1], title: m[2].trim(), severity: m[3].trim(), confidence: m[4].trim(), state: m[5].trim() });
  }
  return out;
}

/** Incident records from the ledger, with their confidence line. */
function incidents() {
  const out = [];
  let current = null;
  for (const line of lines('docs/EXECUTION-MASTER-LEDGER.md')) {
    const h = /^### (IR-\d{3}) — (.+)$/.exec(line);
    if (h) {
      current = { id: h[1], title: h[2].trim(), confidence: '', status: '' };
      out.push(current);
      continue;
    }
    if (!current) continue;
    const c = /^Confidence:\s+(.+)$/.exec(line.trim());
    if (c) current.confidence = c[1].trim();
    const s = /^Status:\s+(.+)$/.exec(line.trim());
    if (s) current.status = s[1].trim();
  }
  return out;
}

let currentBranch = 'main';
try { currentBranch = execSync('git branch --show-current', { encoding: 'utf8' }).trim() || 'main'; } catch { /* keep default */ }

const status = {
  version,
  branch: currentBranch,
  generatedAt: new Date().toISOString(),
  resume: 'Read docs/HANDOFF.md for the narrative, docs/MISSIONS.md for the charters and ' +
    'docs/EXECUTION-MASTER-LEDGER.md for the current checkpoint, then this file for the index. ' +
    'Re-run `node tools/handoff.mjs` after changing the ledgers.',
  counts: {},
  missions: missions(),
  checkpoint: checkpoint(),
  findings: findings(),
  incidents: incidents(),
  roadmap: roadmapItems(),
  notesNeedingCheck: openNotes(),
  latestRelease: latestRelease(),
};
status.counts = {
  missionsActive: status.missions.filter(m => /ACTIVE/.test(m.state)).length,
  findingsOpen: status.findings.filter(f => /CONFIRMED|OPEN|FIXING|PLANNED/i.test(f.state)).length,
  incidents: status.incidents.length,
  roadmapOpen: status.roadmap.filter(i => i.state === 'open').length,
  roadmapPartial: status.roadmap.filter(i => i.state === 'partial').length,
  notesNeedingCheck: status.notesNeedingCheck.length,
};
// --out keeps the generator usable by the preflight gate without touching the tracked index.
const outAt = process.argv.indexOf('--out');
const out = outAt >= 0 ? process.argv[outAt + 1] : 'docs/status.json';
if (!out) throw new Error('--out needs a path');
fs.writeFileSync(out, JSON.stringify(status, null, 2) + '\n');
console.log(`${out}: ${status.counts.missionsActive} active missions, ${status.counts.incidents} incidents, ` +
  `${status.counts.roadmapOpen} open + ${status.counts.roadmapPartial} partial roadmap items, ` +
  `${status.counts.notesNeedingCheck} notes to check, latest release ${status.latestRelease}, version ${version}`);