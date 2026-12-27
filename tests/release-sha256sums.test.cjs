'use strict';
// Regression guard: the published SHA256SUMS must cover every release asset.
// Root cause of the v1.2.0 gap: release.yml writes SHA256SUMS from dist/ before the
// Desktop workflow uploads its three archives last, and nothing regenerated the file,
// so the published sums covered 10 of 13 content assets (desktop archives missing).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('desktop publish regenerates SHA256SUMS over every asset after uploading last', () => {
  const desktop = read('.github/workflows/desktop.yml');
  const uploadAt = desktop.indexOf('- name: Upload binaries');
  const regenAt = desktop.indexOf('- name: Regenerate SHA256SUMS over every release asset');
  assert.ok(uploadAt > 0, 'desktop upload step exists');
  assert.ok(regenAt > uploadAt, 'SHA256SUMS regeneration runs after the desktop upload');
  const step = desktop.slice(regenAt, desktop.indexOf('- name: Update the website', regenAt));
  assert.match(step, /grep -Fxv 'SHA256SUMS'/, 'the sums file itself is excluded from the sums');
  assert.match(step, /xargs sha256sum > SHA256SUMS/, 'sums are computed from the downloaded published assets');
  assert.match(step, /gh release upload "\$TAG" "\$tmp\/SHA256SUMS" --clobber/, 'the regenerated sums replace the published file');
  assert.match(step, /sha256sum -c "\$verify\/SHA256SUMS"/, 'the published sums are verified by download + sha256sum -c');
  // REQ-20261227-007 follow-up: the regenerated file must cover every release asset
  // except SHA256SUMS itself, and the downloaded copy must be asserted to match that list.
  assert.match(step, /expected=\$\(printf '%s\\n' "\$names" \| wc -l\)/, 'expected asset count is computed');
  assert.match(step, /entries=\$\(wc -l < "\$tmp\/SHA256SUMS"\)/, 'generated entry count is computed');
  assert.match(step, /comm -23 <\(printf '%s\\n' "\$names"\) <\(awk '\{print \$2\}' "\$tmp\/SHA256SUMS" \| sort\)/,
    'generated sums are diffed against every release asset name');
  assert.match(step, /SHA256SUMS covers \$entries of \$expected release assets/, 'incomplete generated sums fail the step');
  assert.match(step, /published=\$\(awk '\{print \$2\}' "\$verify\/SHA256SUMS" \| sort\)/,
    'the downloaded published copy is parsed for every covered name');
  assert.match(step, /test "\$published" = "\$names" \|\| \{ echo "published SHA256SUMS does not cover every release asset except SHA256SUMS"/,
    'published sums must cover every asset except SHA256SUMS itself');
  assert.ok(step.indexOf('SHA256SUMS covers') < step.indexOf('gh release upload'),
    'coverage is asserted before uploading the regenerated sums');
  assert.ok(step.indexOf('published SHA256SUMS does not cover') < step.indexOf('SHA256SUMS regenerated over'),
    'published coverage is asserted before the step reports success');
  assert.match(read('.github/workflows/release.yml'), /Desktop workflow regenerates this file/,
    'release.yml documents that its initial sums are superseded once desktop archives land');
});
