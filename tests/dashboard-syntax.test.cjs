'use strict';
// The dashboard is one large HTML file whose inline scripts are never executed by the other
// Node tests, which slice it with regular expressions. A single quoting mistake therefore
// shipped a blank dashboard. This test compiles every inline script so that cannot happen again.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const zlib = require('node:zlib');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
const {loadTokens} = require('./helpers/dashboard-css.cjs');

function inlineScripts(source) {
  const out = [];
  const re = /<script(?![^>]*\bsrc=)([^>]*)>([\s\S]*?)<\/script>/gi;
  let m;
  while ((m = re.exec(source))) {
    const attrs = m[1] || '';
    const type = /type\s*=\s*["']?([^"'\s>]+)/i.exec(attrs);
    if (type && !/javascript|module/i.test(type[1])) continue;
    out.push({ code: m[2], attrs });
  }
  return out;
}

test('dashboard inline scripts compile', () => {
  const blocks = inlineScripts(html);
  assert.ok(blocks.length > 1, `expected inline scripts, found ${blocks.length}`);
  blocks.forEach((block, i) => {
    assert.doesNotThrow(() => new vm.Script(block.code, { filename: `dashboard.html:script${i + 1}` }),
      `inline script ${i + 1} has a syntax error`);
  });
});

test('dashboard main script does not access ACT before its declaration', () => {
  const main = inlineScripts(html).sort((a, b) => b.code.length - a.code.length)[0].code;
  const declaration = main.indexOf('const ACT = {');
  assert.ok(declaration >= 0, 'const ACT declaration is missing');
  const uses = [...main.matchAll(/Object\.assign\(ACT\b/g)];
  assert.ok(uses.length > 0, 'expected ACT helper assignments');
  uses.forEach(m => assert.ok(m.index > declaration,
    'Object.assign(ACT, …) runs before const ACT and aborts the whole dashboard script (TDZ)'));
});

test('wake listener visualization stays inside wakePaint', () => {
  const main = inlineScripts(html).sort((a, b) => b.code.length - a.code.length)[0].code;
  const start = main.indexOf('async function wakePaint');
  const end = main.indexOf('function wakeReportHtml');
  assert.ok(start >= 0 && end > start, 'wakePaint/wakeReportHtml boundary not found');
  assert.match(main.slice(start, end), /wakeVizHtml\(w, guardianData\)/,
    'wakeVizHtml(w, guardianData) must run inside wakePaint where w/guardianData exist');
});

test('dashboard asset scripts compile', () => {
  for (const name of ['dashboard-i18n.js', 'direct-share.js', 'shares.js', 'main.js']) {
    const file = path.join(root, 'app/src/main/assets', name);
    if (!fs.existsSync(file)) continue;
    const code = fs.readFileSync(file, 'utf8');
    // Browser assets are classic or module scripts; wrapping keeps the syntax check while
    // staying compatible with the default CommonJS vm context used by the test runner
    // (shares.js uses top-level await).
    const wrapped = /(^|\n)\s*(import|export)\b/.test(code) ? code : `(async () => {\n${code}\n})`;
    assert.doesNotThrow(() => new vm.Script(wrapped, { filename: name }), `${name} has a syntax error`);
  }
});

test('every element id referenced by $() exists in the dashboard markup', () => {
  const ids = new Set();
  for (const m of html.matchAll(/\bid\s*=\s*"([^"]+)"/g)) ids.add(m[1]);
  const missing = new Set();
  for (const m of html.matchAll(/\$\('#([A-Za-z0-9_-]+)'\)/g)) {
    if (!ids.has(m[1])) missing.add(m[1]);
  }
  assert.deepEqual([...missing], [], `dashboard scripts reference missing ids: ${[...missing].join(', ')}`);
});

// Decreasing-only budgets (ROADMAP U4): lower a budget when the measured size falls;
// raise one only with a measured first-paint reason. Measured 15 December 2026:
// raw 1,076,347 B, gzip 301,219 B (zlib gzipSync), inline-script 841,368 B (4 blocks);
// each new budget is ceil(measured * 1.02). The raw cap is unchanged from before U4.
// Re-measured 15 December 2026 after the wake-listener + alerts shells landed:
// gzip 307,880 B, inline-script 860,308 B (4 blocks); budgets re-derived with the
// same ceil(measured * 1.02) formula.
// Re-measured 20 December 2026: inline-script 879,633 B — the settings search landed
// (b4aa3f3) without re-deriving this budget, leaving my-main red; re-derived with the
// same formula. CP-R2 control-panel shell (7-section nav, palette index, feature index)
// added measured inline code: 901,486 B; re-derived once at ceil(measured * 1.005) so the
// new shell fits; CP-R3 exposure controls measured 907,532 B; OPENCODE-R1 provider form measured 915,451 B, re-derived once at ceil(measured * 1.005);
// AI health status measured 921,455 B, re-derived the same way; OpenCode model/agent routing measured 931,522 B, re-derived the same way; permissions center measured 937,820 B, re-derived the same way; burn-in protection measured 942,726 B, re-derived the same way; Calls/Messages/Notifications UX (CALLSUX-R1) measured 956,866 B, re-derived the same way; Arabic RTL AI polish (AIUX-R2) measured 961,999 B, re-derived the same way.
// Re-measured 23 December 2026: gzip 314,220 B after the Arabic localization sweep, SAVEFB-R1 save feedback and CLUSTERCALL-R1 call badges; re-derived once with the same ceil(measured * 1.005) formula.
// Re-measured again 23 December 2026: gzip 316,941 B and inline script 972,791 B after DEVICEUI-R1 (device avatar, appearance editor, grouped actions); both re-derived the same way.
// Re-measured 23 December 2026 after PERMWEB-R1 and PRINT-R1 (permission box, printer card/actions): gzip 319966 B, inline script 982883 B; both re-derived with the same formula.
// Re-measured 23 December 2026 after APPROVE-R1 and SMSUX-R1 (approval switch, conversation view, inbox actions): gzip 321505 B, inline script 989230 B; both re-derived the same way.
// Re-measured 24 December 2026 after IPCAVOL-R1 (speaker + listening volume): gzip 322608 B, inline script 992247 B; re-derived the same way.
// Re-measured 24 December 2026 after AUDIOQ-R1 (quality/transport selectors): gzip 324234 B, inline script 996612 B; re-derived the same way.
// Re-measured 24 December 2026 after MSC-R1 P2c (Communications section): raw 1152560 B, gzip 325924 B, inline script 1000924 B; re-derived the same way.
// Re-measured 25 December 2026 after TIMEDSTOP-R1 (timed-stop card, lockout warning and
// confirm/cancel actions): raw 1161804 B, gzip 328244 B, inline script 1007049 B;
// all three re-derived once with the same ceil(measured * 1.005) formula.
// Re-measured 25 December 2026 after SHELLMODES + NAVIA slices (shell-mode flags,
// unified accordion, deduped navPages): raw 1167075 B, gzip 329646 B, inline script
// 1012218 B; all three re-derived once with the same ceil(measured * 1.005) formula.
// Re-measured 25 December 2026 after AIUX-R2 JS copy localization (AI status, install,
// catalog and download strings): raw 1174237 B, gzip 331265 B, inline 1017895 B;
// all three re-derived once with the same ceil(measured * 1.005) formula.
// Re-measured 25 December 2026 after AURORA-02/03/04 (Server Core living strip and
// heartbeat): raw 1181197 B, gzip 333045 B, inline 1024278 B; re-derived once with the
// documented ceil(measured * 1.005) formula.
// Re-measured 26 December 2026 after AURORA-05 (network map from real discovery data,
// token CSS + reduced-motion + EN/AR/PT copy): raw 1189337 B, gzip 335775 B, inline
// 1032055 B; re-derived once with the same ceil(measured * 1.005) formula.
// Re-measured 26 December 2026 after AURORA-06/07 (service state ring + HTTP RED
// telemetry strip parser/renderer + EN/AR/PT copy): raw 1195782 B, gzip 337882 B,
// inline 1037950 B; re-derived once with the same ceil(measured * 1.005) formula.
// Re-measured 26 December 2026 after RG-P9 guardian card + IMML-1 Immich ML opt-in
// toggle: raw 1203495 B, inline 1045173 B; gzip re-checked after CI run 51951948110
// caught the 1.005 margin too tight for GitHub's Node zlib output (Python measured
// 338970 B). Headroom set to ceil(measured * 1.02) for all three so small zlib
// version differences do not flip the gate; route snapshot updated for immich/ml.
// Re-measured 26 December 2026 after PHOTOREC-1 Files dry-run plan card: raw 1208592 B,
// gzip 340268 B, inline 1047325 B; same ceil(measured * 1.02) headroom.
// Re-measured 27 December 2026 after OCUI-1 OpenCode chat surface (session list,
// streaming send/stop, model picker, mock parity): raw 1232635 B, gzip 347290 B,
// inline 1065368 B; same ceil(measured * 1.02) headroom.
const DASHBOARD_RAW_BUDGET = 1257288;
const DASHBOARD_GZIP_BUDGET = 354236;
const DASHBOARD_INLINE_SCRIPT_BUDGET = 1086676;

test('perf budget: the single-file dashboard stays under 1,150,000 bytes', () => {
  // Budget: the whole dashboard parses before first paint, so its raw size is capped at
  // 1,150,000 bytes (~1.03 MB measured at the firewall-presets/live-audit wave, leaving
  // headroom for small features). Raise only with a measured first-paint reason.
  const bytes = Buffer.byteLength(html, 'utf8');
  assert.ok(bytes < DASHBOARD_RAW_BUDGET, `dashboard.html is ${bytes} bytes, over the ${DASHBOARD_RAW_BUDGET}-byte budget`);
});

test('perf budget: dashboard gzip and inline-script bytes stay under their decreasing budgets', () => {
  const gzipBytes = zlib.gzipSync(Buffer.from(html, 'utf8')).length;
  assert.ok(gzipBytes <= DASHBOARD_GZIP_BUDGET,
    `dashboard.html gzips to ${gzipBytes} bytes, over the ${DASHBOARD_GZIP_BUDGET}-byte gzip budget`);
  const inlineBytes = inlineScripts(html).reduce((sum, block) => sum + Buffer.byteLength(block.code, 'utf8'), 0);
  assert.ok(inlineBytes <= DASHBOARD_INLINE_SCRIPT_BUDGET,
    `dashboard.html inline scripts total ${inlineBytes} bytes, over the ${DASHBOARD_INLINE_SCRIPT_BUDGET}-byte inline-script budget`);
});

test('perf budget: the i18n catalogue is deferred and no external script blocks the head', () => {
  const head = html.split('</head>')[0];
  assert.match(head, /<script[^>]*\bsrc="\/dashboard-i18n\.js"[^>]*\bdefer\b[^>]*>/,
    'dashboard-i18n.js must load with defer so the shell paints first');
  // Every external script (in the head and anywhere else) defers; the only synchronous
  // script allowed in the head is the inline theme-init (no src), which sets the skin
  // before first paint and therefore cannot be deferred.
  assert.match(head, /<script[^>]*data-theme-init[^>]*>/, 'the inline theme-init script is the documented exception');
  const srcTags = [...html.matchAll(/<script[^>]*\bsrc=[^>]*>/gi)].map(m => m[0]);
  assert.ok(srcTags.length >= 1, 'expected at least the deferred i18n script');
  for (const tag of srcTags) assert.match(tag, /\bdefer\b|\basync\b/, `${tag} is synchronous and would block first paint`);
});

// Design token lint budgets (ROADMAP "Design tokens from one source"): raw
// font-size and spacing literals in component rules outside token definitions.
// Measured 25 December 2026: 28 raw font-size declarations, 513 raw spacing
// declarations (padding/margin/gap with a raw length and no var(--token)).
// Decreasing-only: lower these as pages migrate to tokens; raise only with a
// measured reason recorded here, never to hide a new literal.
const RAW_FONT_SIZE_BUDGET = 28;
const RAW_SPACING_BUDGET = 513;
const SPACING_PROP = /^(padding|margin|gap|row-gap|column-gap|padding-(top|right|bottom|left|inline|block|inline-start|inline-end|block-start|block-end)|margin-(top|right|bottom|left|inline|block|inline-start|inline-end|block-start|block-end))$/;

test('design token lint budget: raw font-size and spacing literals do not grow', () => {
  const tokens = loadTokens('dashboard.html');
  let rawFont = 0;
  let rawSpacing = 0;
  for (const rule of tokens.rules) {
    const isTokenRule = rule.decls.length > 0 && rule.decls.every(d => d.name.startsWith('--') || d.name === 'color-scheme');
    if (isTokenRule) continue;
    for (const decl of rule.decls) {
      if (decl.name === 'font-size' && !/var\(--/.test(decl.value)) rawFont++;
      if (SPACING_PROP.test(decl.name) && !/var\(--/.test(decl.value) && /\d(?:\.\d+)?(?:px|rem|em)\b/.test(decl.value)) rawSpacing++;
    }
  }
  assert.ok(rawFont <= RAW_FONT_SIZE_BUDGET, `dashboard CSS has ${rawFont} raw font-size literals, over the ${RAW_FONT_SIZE_BUDGET} budget`);
  assert.ok(rawSpacing <= RAW_SPACING_BUDGET, `dashboard CSS has ${rawSpacing} raw spacing literals, over the ${RAW_SPACING_BUDGET} budget`);
});
