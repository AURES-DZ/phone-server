// Run with node --test tests/dashboard-tour.test.cjs (no dependencies).
// Guards the guided permissions-tour shell in Phone -> Permissions: the card renders only from
// the live `tour` snapshot, skips persist locally (terminal, never green), only existing
// permRequest types get buttons, and verification/auto-grant reuse existing endpoints only.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
const i18n = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
const tourStart = html.indexOf('// ---- Guided permissions tour');
const tour = html.slice(tourStart, html.indexOf('/** Device settings:', tourStart));
const perms = html.slice(html.indexOf('async function renderPermissions()'), tourStart);
const pane = html.slice(html.indexOf('data-phone-pane="permissions"'), html.indexOf('data-phone-pane="device"'));

test('the tour card lives in the existing Permissions pane above the rows, with no new page', () => {
  assert.ok(tourStart > 0, 'tour section missing');
  assert.match(pane, /id="tourBox"[^>]*tabindex="-1"/);
  assert.match(pane, /id="permsBox"/);
  assert.ok(pane.indexOf('id="tourBox"') < pane.indexOf('id="permsBox"'), 'tour card sits above the permission rows');
  assert.match(pane, /id="tourBanner"/, 'dismissible incomplete-tour banner in the pane header area');
  assert.match(pane, /id="tourReopen"[^>]*aria-controls="tourBox"/);
  assert.doesNotMatch(html, /data-view="tour"/, 'no new top-level page');
  assert.doesNotMatch(html, /data-tab="tour"/, 'no new nav entry');
});

test('renderPermissions feeds the card from the live tour snapshot', () => {
  assert.match(perms, /api\('phone\/permissions'\)/);
  assert.match(perms, /renderTour\(s\)/);
  for (const field of ['tour.steps', 'tour.next', 'tour.autoGrantable', 'tour.verificationPlan']) {
    assert.ok(tour.includes(field), `tour rendering must use ${field}`);
  }
  assert.match(tour, /phone\.tour\.step\.' \+ step \+ '\.label'/, 'step labels come from the catalogue');
  assert.match(tour, /phone\.tour\.step\.' \+ step \+ '\.why'/, 'each step shows its catalogue why-sentence');
});

test('only steps with an exact existing permRequest type get an action button', () => {
  const permMap = tour.slice(tour.indexOf('const TOUR_PERM_TYPE'), tour.indexOf('\n', tour.indexOf('const TOUR_PERM_TYPE')));
  assert.match(permMap, /BATTERY_OPTIMIZATION: 'batteryExemption'/);
  assert.match(permMap, /OEM_AUTOSTART: 'autostart'/);
  assert.doesNotMatch(permMap, /notificationAccess/, 'notificationAccess is listener access, not the notifications detection');
  assert.doesNotMatch(permMap, /usageAccess/, 'usage access is not a tour step');
  assert.match(tour, /ACT\.permRequest\(perm\)/, 'tour buttons reuse the existing permRequest handler');
  assert.match(tour, /phone\.tour\.guidance/, 'unmapped steps show guidance text instead of an invented request');
});

test('skip persists under ps.tour.state.v1, is terminal, and never renders green', () => {
  assert.match(tour, /const TOUR_VERSION = 1/);
  assert.match(tour, /'ps\.tour\.state\.v1'/);
  assert.match(tour, /'ps\.tour\.doneSeen'/);
  const skipFn = tour.slice(tour.indexOf('function tourSkip'), tour.indexOf('function tourStepLabel'));
  assert.match(skipFn, /skipped\.push\(step\)/);
  assert.match(skipFn, /tourSaveState\(state\)/);
  assert.match(tour, /function tourSaveState\(state\) \{ store\(TOUR_STATE_KEY, JSON\.stringify\(/);
  assert.match(tour, /skipped\.includes\(x\.step\) \? 'skipped'/, 'a local skip overrides the snapshot status');
  assert.match(tour, /tour-row-skipped/, 'skipped rows render greyed');
  assert.doesNotMatch(tour, /status === 'skipped' \? 'running'/, 'skipped is never the green running badge');
  assert.match(tour, /status === 'done' \? 'running'/, 'only a detected done is green');
});

test('no step is ever marked done locally — done only reads the snapshot', () => {
  assert.doesNotMatch(tour, /(?:status|state)\s*[:=]\s*['"]done['"]/, 'tour code assigns no done status');
  assert.match(tour, /x\.status === 'done'/, 'done is read from the server detection');
  assert.match(tour, /String\(x\.status \|\| 'pending'\)\.toLowerCase\(\)/, 'pending/blocked come from the snapshot too');
});

test('first visit highlights the card and a version bump highlights newly done steps', () => {
  assert.match(tour, /firstVisit/, 'no stored state means first visit');
  assert.match(tour, /tour-highlight/, 'first-visit card is highlighted');
  assert.match(tour, /state\.version < TOUR_VERSION/, 'delta only when the stored version is behind the current one');
  assert.match(tour, /store\(TOUR_DONE_SEEN_KEY, JSON\.stringify\(currentDone\)\)/, 'last-seen done steps are stored for the next delta');
  assert.match(tour, /tour-row-delta/, 'delta steps get a highlight class');
  assert.match(tour, /phone\.tour\.new/, 'delta steps carry a New chip');
});

test('verification reuses only existing endpoints and names the missing step on failure', () => {
  assert.match(tour, /api\('phone\/shell', \{method: 'POST', body: \{command: 'echo phoneserver-tour-ok'\}\}\)/);
  assert.match(tour, /api\('status'\)/, 'tailnet-dashboard uses the existing status call');
  assert.match(tour, /api\('cluster', \{local: true\}\)/, 'cluster-hello uses the existing cluster endpoint');
  assert.match(tour, /files\/home\?path=/, 'file-write uses the existing files API');
  assert.match(tour, /method: 'PUT'/);
  assert.match(tour, /method: 'DELETE'/, 'the test file is cleaned up through the files API');
  assert.doesNotMatch(tour, /api\('(?:phone\/tour|tour|phone\/permissions\/tour)/, 'no invented tour endpoints');
  assert.match(tour, /ok: null/, 'unknown checks are reported, not invented');
  assert.match(tour, /phone\.tour\.verifyUnavailable/, '"not available yet" is shown honestly');
  assert.match(tour, /phone\.tour\.verifyMissingStep/, 'failures name the missing step');
  for (const check of ['file-write', 'shell-exec', 'tailnet-dashboard', 'cluster-hello']) {
    assert.ok(tour.includes(`'${check}'`), `verification handles ${check}`);
    assert.ok(tour.includes(check), `check id ${check} is mapped`);
  }
});

test('the auto-grant sweep renders only when offered and confirms the exact pm grant command', () => {
  assert.match(tour, /autoTargets\.length \?/, 'the sweep section exists only for a non-empty autoGrantable');
  const autoFn = tour.slice(tour.indexOf('async function tourAutoGrant'), tour.indexOf('/** file-write check'));
  assert.match(autoFn, /if \(!targets\.length\) return;/);
  assert.match(autoFn, /await ask\(/);
  assert.match(autoFn, /pm grant dev\.phoneserver/);
  assert.match(autoFn, /api\('phone\/shell', \{method: 'POST', body: \{command\}\}\)/);
});

test('tour controls are real labelled buttons and the card holds no text inputs', () => {
  assert.doesNotMatch(tour, /<input/, 'poll rebuilds must never destroy typing');
  assert.match(tour, /data-tour-skip="\$\{esc\(step\)\}" aria-label=/);
  assert.match(tour, /data-tour-check/);
  assert.match(tour, /data-tour-auto aria-label=/);
  assert.match(tour, /type="button" data-perm=/);
});

test('every phone.tour catalogue key exists in en, ar and pt-BR', () => {
  const enSlice = i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {'));
  const arSlice = i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {"));
  const ptSlice = i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.indexOf('let currentLang'));
  const keys = [...enSlice.matchAll(/'(phone\.tour\.[^']+)':/g)].map(m => m[1]);
  assert.ok(keys.length >= 40, `expected the full tour key set, found ${keys.length}`);
  const values = slice => new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
  const ar = values(arSlice), pt = values(ptSlice);
  for (const key of keys) {
    assert.ok(ar.has(key) && ar.get(key).trim(), `${key} missing or empty in ar`);
    assert.ok(pt.has(key) && pt.get(key).trim(), `${key} missing or empty in pt-BR`);
  }
});

test('ACT slice boundaries are untouched by the tour code', () => {
  const upd = html.indexOf('async updateMod(b)');
  assert.ok(upd > 0 && html.indexOf('\n  retry:', upd) > upd, 'updateMod still ends right before retry:');
  assert.doesNotMatch(html.slice(upd, html.indexOf('\n  retry:', upd)), /tour/i);
  const chk = html.indexOf('async checkModUpdates');
  assert.ok(chk > 0 && html.indexOf('\n  toggleMod,', chk) > chk, 'checkModUpdates still ends right before toggleMod,');
  assert.doesNotMatch(html.slice(chk, html.indexOf('\n  toggleMod,', chk)), /renderTour|tourSkip|tourRunVerification/);
});
