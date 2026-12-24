'use strict';
// SIGN-R1: the owner is the publisher named in the Windows executable and in every
// credit surface, and Authenticode runs only with a real certificate secret.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const OWNER = 'Mecheri Abdellatif';
const build = fs.readFileSync('desktop/build.rs', 'utf8');
const rc = fs.readFileSync('desktop/windows/version.rc.in', 'utf8');
const workflow = fs.readFileSync('.github/workflows/desktop.yml', 'utf8');
const ui = fs.readFileSync('desktop/src/ui.html', 'utf8');
const readme = fs.readFileSync('desktop/README.md', 'utf8');
const settingsActivity = fs.readFileSync('app/src/main/java/dev/phoneserver/SettingsActivity.kt', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');

test('the Windows exe carries the publisher metadata', () => {
  assert.match(rc, new RegExp(`VALUE "CompanyName", "${OWNER}"`));
  assert.match(rc, /VALUE "ProductName", "Phone Server Desktop"/);
  assert.match(rc, /VALUE "FileDescription", "Phone Server Desktop"/);
  assert.match(rc, new RegExp(`VALUE "LegalCopyright", "[^"]*${OWNER}"`));
  assert.match(rc, /2026/, 'the copyright carries the year');
  assert.match(build, /CARGO_CFG_TARGET_OS/, 'the resource is target-gated');
  assert.match(build, /rustc-link-arg-bins/, 'only the exe gets the resource');
  assert.match(build, /Command::new\("rc"\)/);
  assert.match(build, /cargo:warning=.*version resource/, 'a missing rc.exe is reported, never silent');
});

test('signing runs only with the certificate secret; it is never faked', () => {
  assert.match(workflow, /\$\{\{ secrets\.WINDOWS_SIGN_PFX_BASE64 \}\}/);
  assert.match(workflow, /\$\{\{ secrets\.WINDOWS_SIGN_PASSWORD \}\}/);
  assert.match(workflow, /if \(-not \$env:WINDOWS_SIGN_PFX_BASE64\)/);
  assert.match(workflow, /::notice::.*unsigned/);
  assert.match(workflow, /FromBase64String/);
  assert.match(workflow, /signtool sign/);
  assert.match(workflow, /\/tr http:\/\/timestamp\.digicert\.com/, 'the signature is timestamped');
  assert.match(workflow, /finally \{/, 'the temp pfx is removed even on failure');
  assert.match(workflow, /Remove-Item -Force \$pfx/);
  assert.doesNotMatch(workflow, /WINDOWS_SIGN_PASSWORD: [^$]/, 'the password is never inlined');
  // No certificate or private key in the desktop sources or the workflows.
  const walk = dir => fs.readdirSync(dir, {withFileTypes: true}).flatMap(e => e.isDirectory() ? walk(`${dir}/${e.name}`) : [`${dir}/${e.name}`]);
  for (const file of [...walk('desktop'), ...walk('.github')]) {
    if (file.includes('test.jpg')) continue;
    const text = fs.readFileSync(file, 'latin1');
    assert.doesNotMatch(text, /BEGIN (PKCS12|ENCRYPTED PRIVATE KEY|CERTIFICATE)/, `no certificate in ${file}`);
  }
});

test('the publisher is visible in the desktop, Android and dashboard credits', () => {
  assert.ok(ui.includes(OWNER), 'the desktop footer names the publisher');
  assert.match(ui, /Published by/);
  assert.match(readme, new RegExp(`Published by \\*\\*${OWNER}\\*\\*`));
  assert.match(settingsActivity, /R\.string\.settings_published_by/);
  for (const file of ['values', 'values-ar', 'values-pt-rBR']) {
    const xml = fs.readFileSync(`app/src/main/res/${file}/strings.xml`, 'utf8');
    assert.match(xml, /<string name="settings_published_by">[^<]+<\/string>/, `${file} has the label`);
  }
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  for (const [lang, src] of Object.entries(sections)) {
    assert.equal(src.split(`'about.published':`).length - 1, 1, `${lang} has exactly one about.published`);
    assert.ok(src.includes(OWNER), `${lang} keeps the owner's name`);
  }
  assert.match(sections.ar, new RegExp(`'about\\.published': '[^']*${OWNER}'`), 'Arabic keeps the name in Latin script');
});
