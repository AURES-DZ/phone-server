'use strict';
// RG-P4: wake listener re-verified - LAN scope first, signed, replay-protected,
// rate-limited, redacted. Source guards pin each property.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const svc = fs.readFileSync('app/src/main/java/dev/phoneserver/WakeListenerService.kt', 'utf8');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/WakeProtocolCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/WakeProtocolCoreTest.kt', 'utf8');

test('scope is checked before any signature work', () => {
  const scopeAt = svc.indexOf('inScope(sourceIp');
  const verifyAt = svc.indexOf('parseAndVerify(data');
  assert.ok(scopeAt > 0 && verifyAt > scopeAt, 'inScope runs first');
  assert.match(core, /fun inScope/);
  assert.match(core, /100\.64|0xC0/, 'CGNAT tailnet range allowed');
});

test('accepted wakes are signed, expiring, replay-protected and rate-limited', () => {
  assert.match(core, /EXPIRY_MS = 60_000/);
  assert.match(core, /fun wakeAllowed/);
  assert.match(core, /WAKE_COOLDOWN_MS/);
  assert.match(svc, /nonceSeen/);
  assert.match(svc, /acceptedNonce/);
  assert.match(svc, /rate-limited/);
  assert.match(svc, /lastWakeAcceptedMs/);
  assert.ok(coreTest.includes('acceptedWakesAreRateLimited'));
  assert.ok(coreTest.includes('scopeCoversLanAndCgnatOnly'));
});

test('logs and audits never carry payloads', () => {
  const handle = svc.slice(svc.indexOf('private fun handle'));
  assert.doesNotMatch(handle, /put\("data"|put\("packet"|packet\.data.*audit/, 'no packet bytes in audits');
  assert.match(handle, /auditEvent\("wake:/);
  assert.match(handle, /senderFingerprint/);
});

test('the audit doc records the RG-P4 verdict', () => {
  const doc = fs.readFileSync('docs/RUNTIME-GUARDIAN-AUDIT.md', 'utf8');
  assert.match(doc, /RG-P4/);
  assert.match(doc, /rate-limited|rate limit/i);
});
