'use strict';
// REQ-20261223-076: cast history is honest and the consent core cannot skip consent.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/MirrorCastCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/MirrorCastCoreTest.kt', 'utf8');
const program = fs.readFileSync('docs/DEVICE-CONTROL-PROGRAM.md', 'utf8');

test('the core makes silent casting unrepresentable', () => {
  assert.doesNotMatch(core, /import android\./);
  assert.match(core, /CONSENT_GRANTED -> State\.CASTING/);
  assert.match(core, /AWAITING_CONSENT[\s\S]{0,200}CONSENT_DENIED -> State\.STOPPED/);
  assert.match(core, /REVOKED/);
  assert.match(core, /fun canCast/);
  for (const c of ['castingRequiresConsentFirst', 'everyStopPathLandsStoppedAndClearsTheSize', 'sizesAreBoundedBeforeConsent']) {
    assert.ok(coreTest.includes(c), c);
  }
});

test('the history record says never implemented', () => {
  assert.match(program, /Never implemented/);
  assert.match(program, /24 December 2026, REQ-20261223-076/);
  assert.match(program, /NOT implemented and NOT VERIFIED/);
});
