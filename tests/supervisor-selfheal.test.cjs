// The supervisor must not stay dead after a crash loop, and a restart must clear orphans
// left in the previous process group (the 13 Dec 2026 incident: an orphan adguardhome held
// sessions.db's lock and the port, so every fresh start failed).
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const core = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/java/dev/phoneserver/SupervisorCore.kt'), 'utf8');
const sup = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/java/dev/phoneserver/Supervisor.kt'), 'utf8');

test('give-up is a cooldown, not a permanent stop: the loop retries after GIVEUP_RETRY_MS', () => {
  assert.match(core, /const val GIVEUP_RETRY_MS = 5 \* 60_000L/);
  assert.match(core, /fun inGiveupCooldown\(waitedMs: Long\) = waitedMs < GIVEUP_RETRY_MS/);
  // The gave-up branch logs, waits out the cooldown, then continues the loop instead of returning.
  const branch = sup.slice(sup.indexOf('if (SupervisorCore.gaveUp(fastCrashes))'));
  assert.match(branch, /retrying in \$\{SupervisorCore\.GIVEUP_RETRY_MS \/ 60_000\} min/);
  assert.match(branch, /while \(!stopping && !restartRequested &&\s*\n\s*SupervisorCore\.inGiveupCooldown/);
  assert.match(branch, /fastCrashes = 0\s*\n\s*backoff = MAX_BACKOFF_MS\s*\n\s*continue/);
  // No unconditional `return` remains inside the give-up branch.
  const branchBody = branch.slice(0, branch.indexOf('if (ranMs > STABLE_MS)'));
  assert.doesNotMatch(branchBody, /^\s*return\s*$/m);
});

test('a start first kills the stale process group so orphan port holders cannot block it', () => {
  const runOnce = sup.slice(sup.indexOf('private fun runOnce()'));
  assert.match(runOnce, /val stale = pgid\s*\n\s*if \(stale > 0\) runCatching \{ Os\.kill\(-stale, SIGKILL\) \}/);
  // The kill happens before the new process is started.
  assert.ok(runOnce.indexOf('Os.kill(-stale, SIGKILL)') < runOnce.indexOf('pb.start()'));
});

test('give-up threshold itself is unchanged (6 quick exits)', () => {
  assert.match(core, /const val MAX_FAST_CRASHES = 6/);
  assert.match(core, /fun gaveUp\(streak: Int\) = streak >= MAX_FAST_CRASHES/);
});
