'use strict';
// MSC-R1 P1: the normalized item core exists, is pure, and is unit-tested.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const core = fs.readFileSync('app/src/main/java/dev/phoneserver/CommsCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/CommsCoreTest.kt', 'utf8');

test('CommsCore is Android-free and owns the contract', () => {
  assert.doesNotMatch(core, /import android\./);
  for (const part of ['data class Item', 'fun fromCall', 'fun fromMessage', 'fun fromNotification',
    'fun merge', 'fun stateFor', 'fun redacted', 'fun counts', 'LIVE_WINDOW_MS']) {
    assert.ok(core.includes(part), `CommsCore has ${part}`);
  }
});

test('the JVM tests cover normalize, merge, stale and redaction', () => {
  for (const c of ['normalizesEachSourceIntoTheOneContract', 'restrictedNumbersAreMaskedAtNormalization',
    'mergeDedupesReconnectsAndOrdersNewestFirst', 'mergeKeepsTheNewestCopyOfOneRow',
    'staleIsDeterminedByPresenceAndHeartbeatAge', 'redactionRemovesDigitsAndContentForSharedViews',
    'countsAggregatePerKindUnreadAndMissed']) {
    assert.ok(coreTest.includes(c), `CommsCoreTest covers ${c}`);
  }
});

test('stale data is never marked live by the core', () => {
  assert.match(core, /if \(online && \(lastSeenAgeMs \?: 0L\) <= windowMs\) State\.LIVE else State\.STALE/);
});
