'use strict';
// REQ-20261223-160: PhotoRec skeleton guards explicit confirmation, privilege and free space.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
test('PhotoRec skeleton core validates confirmations, privilege, paths and free space', () => {
  const core = read('app/src/main/java/dev/phoneserver/PhotoRecCore.kt');
  for (const token of ['MODE_IMAGE', 'MODE_BLOCK', 'confirmation-required', 'privilege-required',
    'insufficient-space', 'same-path', 'invalid-families', 'readOnly: Boolean = true', 'fun command('])
    assert.ok(core.includes(token), token);
  assert.ok(!core.includes('ProcessBuilder'), 'core only plans; execution stays in Jobs/process layer');
  const testKt = read('app/src/test/java/dev/phoneserver/PhotoRecCoreTest.kt');
  for (const fn of ['imageModeWithConfirmationAndSpaceIsReadOnly', 'blockModeNeedsExplicitPrivilegeAndConfirmation', 'freeSpaceGuardAndPathAndFamilyValidationFailClosed'])
    assert.ok(testKt.includes(fn), fn);
  const doc = read('docs/PHOTOREC-INTEGRATION.md');
  assert.match(doc, /PhotoRecCore|skeleton/i);
  assert.match(read('docs/ROADMAP.md'), /PHOTOREC-1/);
});
