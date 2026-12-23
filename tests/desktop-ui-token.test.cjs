'use strict';
// REQ-20261222-056: the local control page must send a valid header name that the
// Rust server actually checks (a space in the name makes fetch throw "Invalid name").
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('the desktop control page and server agree on a valid token header', () => {
  const html = read('desktop/src/ui.html');
  const rs = read('desktop/src/ui.rs');
  assert.match(html, /'X-PhoneServer-Token': token/);
  assert.doesNotMatch(html, /'X-Phone Server-Token'/, 'no space in a header name');
  assert.match(rs, /h\.get\("x-phoneserver-token"\)/);
});
