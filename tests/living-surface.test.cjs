'use strict';
// REQ-20261223-179 Living Control Surface (phases 1-7): audit + token/phase guards.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('Phase 1 audit is committed with measured inventory, real sources and honest visual-QA limits', () => {
  const doc = read('docs/LIVING-CONTROL-SURFACE-AUDIT.md');
  for (const token of ['REQ-20261223-179', 'Phase 1', 'Phase 2', 'Phase 3', 'Phase 4', 'Phase 5',
    'Phase 6', 'Phase 7', 'dashboard.html', 'dashboard.css', 'tokens.json', 'UiTokens', 'AURORA',
    'data-view', 'BRANCH', 'my-main', 'BLOCKED / NOT VERIFIED', 'visual.yml', 'no screenshot'])
    assert.ok(doc.toLowerCase().includes(token.toLowerCase()), token);
  assert.match(doc, /never `main`/);
  assert.match(read('docs/ROADMAP.md'), /LIVING-1/);
});

test('Phase 2 token foundation exposes state, motion, elevation, type and spacing aliases from tokens.json', () => {
  const tokens = JSON.parse(read('tokens.json'));
  const css = read('app/src/main/assets/dashboard.css');
  const guide = read('docs/LIVING-CONTROL-SURFACE.md');
  for (const state of ['idle', 'loading', 'active', 'inactive', 'stopped', 'starting', 'stopping',
    'degraded', 'failed', 'unavailable', 'disconnected'])
    assert.ok(tokens.web.aliases.skin[`--state-${state}`], `tokens.json has --state-${state}`);
  assert.ok(tokens.web.aliases.skin['--focus-ring'], 'tokens.json skin aliases carry --focus-ring');
  for (const token of ['--motion-fast', '--motion-standard', '--motion-emphasized',
    '--easing-standard', '--easing-enter', '--easing-exit', '--type-display', '--type-headline',
    '--type-title', '--type-body', '--type-label', '--type-caption', '--type-mono', '--type-numeric',
    '--content-padding', '--section-gap', '--component-gap', '--elevation-0', '--elevation-5'])
    assert.ok(tokens.web.aliases.root[token], `tokens.json has ${token}`);
  for (let i = 1; i <= 12; i++) assert.ok(tokens.web.aliases.root[`--spacing-${i}`], `spacing-${i}`);
  for (const v of ['--state-active', '--state-failed', '--focus-ring', '--motion-fast', '--elevation-0',
    '--type-numeric', '--spacing-7', '--spacing-12', '--content-padding'])
    assert.ok(css.includes(`${v}:`), `generated CSS has ${v}`);
  for (const token of ['AURORA / OBSIDIAN OPERATIONS', '--state-', 'Reduced motion', 'RTL', 'WCAG'])
    assert.ok(guide.includes(token), token);
  assert.match(read('docs/ROADMAP.md'), /LIVING-2/);
});

test('Phase 3 Core Shell: living surface paints real paired-phone state with honest stale, token CSS and en/ar/pt parity', () => {
  const html = read('app/src/main/assets/dashboard.html');
  const css = read('app/src/main/assets/dashboard.css');
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const id of ['livingSurface', 'livingDevicesBody', 'livingNotificationsBody', 'livingAIBody', 'livingJobsBody'])
    assert.ok(html.includes(`id="${id}"`), `overview shell carries #${id}`);
  assert.match(html, /function paintLivingSurface\(d\)/, 'living surface painter exists');
  assert.match(html, /paintLivingSurface\(d\)/, 'paintOverview drives the living surface on every poll');
  assert.match(html, /api\('alerts\/inbox'\)/, 'notifications card reads the real alerts inbox (read-only)');
  assert.match(html, /api\('ai'\)/, 'AI card reads the real AI state (read-only)');
  assert.match(html, /loadCluster\(\)\.then\(paintDevices\)/, 'devices card reuses the cluster poll instead of a second fetch loop');
  assert.match(html, /livingStateHtml\('stale'/, 'a failed read paints honest stale, never invented values');
  assert.match(html, /d\.modules\.job/, 'jobs card reads the job already inside the overview payload');
  const block = css.slice(css.indexOf('Living Surface (REQ-20261223-179 Phase 3)'), css.indexOf('/* Building blocks */'));
  assert.ok(block.length > 200, 'living-surface CSS block exists');
  assert.match(block, /\.living-grid \{[^}]*minmax\(min\(100%, 220px\), 1fr\)/, 'cards collapse to one column without horizontal scroll');
  assert.match(block, /margin-inline-start: auto/, 'chip alignment is logical (RTL-safe)');
  assert.doesNotMatch(block, /\b(margin|padding|border)-(left|right)\s*:|text-align:\s*(left|right)/, 'no physical inline properties in the living cards');
  assert.match(block, /var\(--nx-surface-2\)/, 'cards follow the active skin token (light/dark)');
  for (const key of ['living.title', 'living.devices', 'living.notifications', 'living.ai', 'living.jobs', 'living.thisPhone',
    'living.online', 'living.offline', 'living.devicesEmpty', 'living.notifEmpty', 'living.notifStale', 'living.aiStale',
    'living.aiReady', 'living.aiOn', 'living.aiOff', 'living.aiNoModel', 'living.jobsEmpty', 'living.jobRunning', 'living.jobFailed', 'living.jobDone'])
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} exists in en/ar/pt-BR`);
  assert.match(read('docs/ROADMAP.md'), /\[x\] LIVING-3/, 'roadmap marks the Phase 3 shell shipped');
});

test('Phase 4 Overview: live activity timeline and quick operations render from real data only, token-only and RTL-safe', () => {
  const html = read('app/src/main/assets/dashboard.html');
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const id of ['livingActivityBody', 'livingOpsBody', 'livingActivityChip']) assert.ok(html.includes(`id="${id}"`), `#${id} present`);
  assert.match(html, /data-act="go" data-tab="modules"/, 'quick ops navigate to Modules');
  assert.match(html, /data-act="go" data-tab="devices"/, 'quick ops navigate to Devices');
  assert.match(html, /data-act="go" data-tab="updates"/, 'quick ops navigate to Updates');
  assert.match(html, /data-act="go" data-tab="settings"/, 'quick ops navigate to Settings');
  // activity is derived from already-fetched overview/services/job data (no fake endpoint)
  assert.match(html, /living\.activityCalm/, 'calm state uses honest empty timeline');
  assert.match(html, /living\.activityEmpty/, 'empty state exists');
  assert.match(html, /const bad = svcs\.filter/, 'activity derived from real service state');
  for (const key of ['living.activity','living.ops','living.opModules','living.opDevices','living.opUpdates','living.opSettings','living.activityEmpty','living.activityCalm'])
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} exists in en/ar/pt-BR`);
  assert.match(read('docs/ROADMAP.md'), /LIVING-4/, 'roadmap tracks Phase 4');
});

