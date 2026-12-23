'use strict';
// SAVEFB-R1: every settings save confirms itself (toast + a short confirmed button
// state + a polite screen-reader announcement), and no save path is silent.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');

// One entry per save path: a unique source marker and what its confirmation must use.
// Regions are sliced between consecutive markers so a match cannot come from a neighbour.
const SAVES = [
  ["$('#settingsForm').onsubmit", /savedFeedback\(\$\('#saveSettings'\), saved\)/],
  ["$('#rtSettings').onsubmit", /savedFeedback\(b, tx\('common\.saved'/],
  ['async notifySave(b)', /savedFeedback\(b, tx\('notify\.saved'/],
  ["$('#aiRunForm').onsubmit", /, e\.submitter \|\| e\.target\.querySelector\('button\[type="submit"\]'\)\)/],
  ["$('#aiAddForm').onsubmit", /savedFeedback\(b, done\)/],
  ["$('#keyForm').onsubmit", /f\.querySelector\('button\[type="submit"\]'\)\)/],
  ['async fwSave(b)', /savedFeedback\(b,/],
  ['async mcpRateSave(b)', /savedFeedback\(b,/],
  ['async mpSave(b)', /savedFeedback\(b,/],
  ['async openCodeSave(b)', /savedFeedback\(b, done\)/],
  ['async burnInSave(b)', /savedFeedback\(b,/],
  ['async hibSave(b)', /savedFeedback\(b,/],
  ['async aiChainSave(b)', /savedFeedback\(b,/],
  ['aiHibSave: b => run(', /, b\)/],
  ['devFolderSave: async b =>', /savedFeedback\(b,/],
  ['async mailSave(b)', /savedFeedback\(b, done\)/],
  ["$('#cameraSettings').onsubmit", /savedFeedback\(button,/],
  ["$('#cameraStorage').onsubmit", /cameraAction\([\s\S]{0,300}e\.submitter/],
  ["document.addEventListener('submit'", /savedFeedback\(btn,/],
];

function regions() {
  const marks = SAVES.map(([marker]) => {
    const at = html.indexOf(marker);
    assert.ok(at >= 0, `save marker exists: ${marker}`);
    return {marker, at};
  }).sort((a, b) => a.at - b.at);
  return marks.map((m, i) => {
    const end = i + 1 < marks.length ? marks[i + 1].at : html.length;
    return {marker: m.marker, src: html.slice(m.at, Math.min(end, m.at + 6000))};
  });
}

test('one savedFeedback helper owns the confirmation', () => {
  assert.equal(html.split('function savedFeedback(btn, message)').length - 1, 1, 'exactly one helper');
  assert.match(html, /<div class="sr" id="saveLive" role="status" aria-live="polite"><\/div>/, 'polite live region');
  const at = html.indexOf('function savedFeedback(btn, message)');
  const src = html.slice(at, at + 1200);
  assert.match(src, /toast\(msg\)/, 'shows the existing toast');
  assert.match(src, /i-check/, 'confirmed state uses the check icon');
  assert.match(src, /1500/, 'confirmed state lasts about 1.5 s');
  assert.match(src, /_savedHtml/, 'the original label is restored');
  assert.match(src, /live\.textContent = msg/, 'announces through the live region');
});

test('run() forwards a save button to the helper instead of a bare toast', () => {
  assert.match(html, /async function run\(promise, done, btn\)/);
  assert.match(html, /if \(btn\) savedFeedback\(btn, done\); else toast\(done\)/);
});

test('every settings save path goes through savedFeedback and keeps its error handling', () => {
  for (const {marker, src} of regions()) {
    const expected = SAVES.find(([m]) => m === marker)[1];
    assert.match(src, expected, `${marker} confirms its save`);
    assert.match(src, /catch|run\(/, `${marker} keeps its failure path`);
  }
});

test('the confirmation copy exists in all three catalogues', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  for (const [lang, src] of Object.entries(sections)) {
    assert.match(src, /'common\.saved':\s*['"][^'"]+['"]/, `${lang} has common.saved`);
    assert.match(src, /'notify\.saved':\s*['"][^'"]+['"]/, `${lang} has notify.saved`);
    assert.match(src, /'hibernation\.savedToast':\s*['"][^'"]+['"]/, `${lang} has hibernation.savedToast`);
  }
});
