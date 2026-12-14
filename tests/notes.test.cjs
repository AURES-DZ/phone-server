'use strict';

// The maintainer asked for a ledger so no reported fault is forgotten between sessions. This test
// keeps the file honest: the current release has a section, and every entry has a report, a cause,
// a fix and a valid status.

const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const notesPath = path.join(root, 'docs', 'NOTES.md');

test('the notes ledger exists and is referenced by the repository rules', () => {
  assert.ok(fs.existsSync(notesPath), 'docs/NOTES.md is missing');
  const notes = fs.readFileSync(notesPath, 'utf8');
  assert.match(notes, /دفتر الملاحظات/);
  assert.match(notes, /## Rules/);
  const agents = fs.readFileSync(path.join(root, 'AGENTS.md'), 'utf8');
  assert.match(agents, /docs\/NOTES\.md/);
});

test('every ledger entry names the report, cause, fix and status', () => {
  const notes = fs.readFileSync(notesPath, 'utf8');
  const version = /^VERSION_NAME=(.+)$/m.exec(fs.readFileSync(path.join(root, 'version.properties'), 'utf8'))[1].trim();
  assert.match(notes, new RegExp(`^## ${version.replace(/\./g, '\\.')}\\b`, 'm'), `docs/NOTES.md has no ## ${version} section`);

  const entries = notes.split(/^### /m).slice(1);
  assert.ok(entries.length >= 3, 'the ledger should keep the reports, not just the rules');
  for (const entry of entries) {
    const title = entry.split('\n')[0].trim();
    for (const field of ['Report', 'Cause', 'Fix', 'Status']) {
      assert.match(entry, new RegExp(`- \\*\\*${field}:\\*\\*`), `${title} has no ${field}`);
    }
    const status = /- \*\*Status:\*\* (.+)/.exec(entry)[1].trim();
    assert.match(status, /^(Open|Fixed)\b/, `${title} has an unknown status: ${status}`);
  }
});
