// Counts the roadmap's checkboxes per section and keeps docs/ROADMAP.md honest:
//
//   node tools/roadmap-count.mjs           # print per-section counts and the totals
//   node tools/roadmap-count.mjs --write    # rewrite Contents, the Status snapshot table and Totals
//   node tools/roadmap-count.mjs --check     # exit 1 when any of them is stale (tests/roadmap.test.cjs)
//
// Counts come from the `- [x]`, `- [~]` and `- [ ]` lines, so an item can never be silently
// untracked, and the Contents list is regenerated from the real sections (no section can be
// forgotten). Run --write in the same change that adds or moves an item.
import fs from 'node:fs';
import path from 'node:path';

const file = path.join(process.cwd(), 'docs', 'ROADMAP.md');
const text = fs.readFileSync(file, 'utf8');
const eol = text.includes('\r\n') ? '\r\n' : '\n';
const lines = text.split(/\r?\n/);

/** Every `## Section` with the checkbox counts under it, in file order ("Contents" excluded). */
function sections() {
  const out = [];
  let title = null;
  let counts = null;
  const flush = () => { if (title && title !== 'Contents') out.push({ title, ...counts }); };
  for (const raw of lines) {
    const line = raw.trimEnd();
    const h = /^## (.+)$/.exec(line);
    if (h) { flush(); title = h[1]; counts = { done: 0, progress: 0, open: 0 }; continue; }
    const m = /^- \[([ x~])\] /.exec(line);
    if (!m || !counts) continue;
    if (m[1] === 'x') counts.done++;
    else if (m[1] === '~') counts.progress++;
    else counts.open++;
  }
  flush();
  return out;
}

/** GitHub's heading anchor: lowercase, drop anything that is not a letter, digit, space or hyphen, spaces to hyphens. */
const anchor = t => t.toLowerCase().replace(/[^\p{L}\p{N} -]/gu, '').replace(/ /g, '-');
const escapeCell = t => t.replace(/\|/g, '\\|');

const list = sections();
const totals = list.reduce((a, s) => ({ done: a.done + s.done, progress: a.progress + s.progress, open: a.open + s.open }),
  { done: 0, progress: 0, open: 0 });
const totalsLine = `**Totals:** ${totals.done} done, ${totals.progress} in progress, ${totals.open} open.`;
const contentsLines = list.map(s => `- [${s.title}](#${anchor(s.title)}) — done ${s.done}, in progress ${s.progress}, open ${s.open}`);
const tableRows = list.map(s => `| ${escapeCell(s.title)} | ${s.done} | ${s.progress} | ${s.open} |`);

/** The two blocks the tool owns, so --check compares exactly what --write would produce. */
function blocks() {
  const at = s => lines.findIndex(l => l.trimEnd() === s);
  const contentsStart = at('## Contents');
  const totalsAt = lines.findIndex(l => l.startsWith('**Totals:**'));
  const tableStart = lines.findIndex(l => l.startsWith('| Section | Done | In progress | Open |'));
  const firstItem = lines.findIndex((l, i) => i > contentsStart && l.startsWith('- ['));
  const contents = lines.slice(firstItem, totalsAt).filter(l => l.startsWith('- ['));
  const table = tableStart < 0 ? [] : lines.slice(tableStart + 2, lines.findIndex((l, i) => i > tableStart + 1 && !l.startsWith('|')));
  return { contentsStart, firstItem, totalsAt, tableStart, contents, table };
}

const mode = process.argv[2] || '';
if (mode === '--write') {
  const b = blocks();
  if (b.contentsStart < 0 || b.firstItem < 0 || b.totalsAt < 0 || b.tableStart < 0) throw new Error('roadmap structure not recognised');
  // Contents items are the only "- [" lines between the first one and **Totals:**.
  let next = [...lines.slice(0, b.firstItem), ...contentsLines, ...lines.slice(b.totalsAt)];
  const tStart = next.findIndex(l => l.startsWith('| Section | Done | In progress | Open |'));
  const tEnd = next.findIndex((l, i) => i > tStart + 1 && !l.startsWith('|'));
  if (tStart < 0 || tEnd < 0) throw new Error('Status snapshot table not found');
  next = [...next.slice(0, tStart + 2), ...tableRows, ...next.slice(tEnd)];
  const totalsAt = next.findIndex(l => l.startsWith('**Totals:**'));
  if (totalsAt < 0) throw new Error('Totals line not found');
  next[totalsAt] = totalsLine;
  fs.writeFileSync(file, next.join(eol));
  console.log(`roadmap updated: ${list.length} sections, ${totals.done} done / ${totals.progress} in progress / ${totals.open} open`);
} else if (mode === '--check') {
  const b = blocks();
  const problems = [];
  const body = lines.slice(b.firstItem, b.totalsAt).join('\n');
  for (const line of contentsLines) if (!body.includes(line)) problems.push(`Contents missing/stale: ${line}`);
  if (b.contents.length !== contentsLines.length) problems.push(`Contents lists ${b.contents.length} sections, expected ${list.length}`);
  if (b.totalsAt < 0 || lines[b.totalsAt].trim() !== totalsLine) problems.push(`Totals line: expected "${totalsLine}"`);
  if (b.table.length !== tableRows.length) problems.push(`snapshot table has ${b.table.length} rows, expected ${tableRows.length}`);
  else b.table.forEach((row, i) => { if (row.trim() !== tableRows[i]) problems.push(`snapshot row ${i + 1} stale:\n  have: ${row.trim()}\n  want: ${tableRows[i]}`); });
  if (problems.length) {
    console.error('docs/ROADMAP.md is stale — run `node tools/roadmap-count.mjs --write`:\n' + problems.join('\n'));
    process.exit(1);
  }
  console.log(`roadmap matches: ${list.length} sections, ${totals.done} done / ${totals.progress} in progress / ${totals.open} open`);
} else {
  for (const s of list) console.log(`${String(s.done).padStart(3)} ${String(s.progress).padStart(3)} ${String(s.open).padStart(3)}  ${s.title}`);
  console.log(`${String(totals.done).padStart(3)} ${String(totals.progress).padStart(3)} ${String(totals.open).padStart(3)}  TOTALS (${list.length} sections)`);
}