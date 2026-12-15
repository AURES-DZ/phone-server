'use strict';
// Guard (NotifyPolicyCore completion): every Android shade notification post in the
// main sources must go through the one silent/policy decision (Notify.decideFor).
// Foreground-service notifications (startForeground) are NOT shade posts and are
// intentionally not gated — Android requires them while a service is armed.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const SRC = path.join(__dirname, '..', 'app', 'src', 'main', 'java', 'dev', 'phoneserver');
const POST = /\b(?:nm|manager|notificationManager)\s*\.notify\s*\(/;

test('every shade notification post is gated by Notify.decideFor', () => {
  const files = fs.readdirSync(SRC).filter(f => f.endsWith('.kt'));
  assert.ok(files.length > 50, 'expected the main source tree');
  const offenders = [];
  for (const f of files) {
    const text = fs.readFileSync(path.join(SRC, f), 'utf8');
    if (!POST.test(text)) continue;
    if (!text.includes('decideFor(')) offenders.push(f);
  }
  assert.deepEqual(offenders, [], `ungated notification posts in: ${offenders.join(', ')}`);
});
