'use strict';
// AUDIOQ-R1: talk quality profiles, honest transport choice and checksum framing.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/AudioQualityCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/AudioQualityCoreTest.kt', 'utf8');

test('the pure core owns profiles, codec choice and the transport decision', () => {
  assert.doesNotMatch(core, /import android\./);
  for (const part of ['enum class Profile', 'SUPPORTED_RATES', 'fun decide', 'Transport.RELIABLE',
    'guaranteeDelivery', 'Codec.AAC', 'fun frame', 'fun parse', 'fun checksum']) {
    assert.ok(core.includes(part), part);
  }
  for (const c of ['profilesCarrySupportedRatesAndMonoTalk', 'aacOnlyWhenTheEncoderReportsAvailable',
    'guaranteeAlwaysWinsTheReliableTransport', 'framesRoundTripAndCorruptionIsDetected']) {
    assert.ok(coreTest.includes(c), c);
  }
});

test('custom rate ties resolve to the higher supported rate (CI JVM guard)', () => {
  // CI Build 51725955453: AudioQualityCoreTest expected clampRate(12000)=16000;
  // minByOrNull returned the first tied element (8000). The tie must go up.
  assert.match(core, /d == bestDist && r > best/, 'clampRate breaks exact ties toward the higher rate');
  assert.doesNotMatch(core, /minByOrNull \{ kotlin\.math\.abs\(it - rate\) \}/, 'no first-tied-element clamp');
});

test('guaranteed means the reliable transport only', () => {
  assert.match(core, /guaranteeDelivery -> Transport\.RELIABLE/);
  assert.match(core, /!udpAvailable -> Transport\.RELIABLE/);
  assert.match(html, /audio\.transport\.hintLow/, 'the UI explains low-latency loss honestly');
  assert.match(html, /audio\.transport\.hintReliable/);
});

test('the IPCam controls persist and restart a live talk cleanly', () => {
  assert.match(html, /id="talkQuality"/);
  assert.match(html, /id="talkTransport"/);
  assert.match(html, /stored\('ps\.talkQuality'\)/);
  assert.match(html, /stored\('ps\.talkTransport'\)/);
  assert.match(html, /talkRestart/);
  assert.match(html, /stopTalk\(\)\.then\(\(\) => startTalk\(\)\)/, 'changing quality mid-talk restarts the stream');
  assert.match(html, /id="talkStats" aria-live="polite"/, 'stats are announced');
  assert.match(html, /r\.dropped/, 'drop count comes from the phone answer');
});

test('the audio labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  const keys = ['audio.quality', 'audio.quality.low', 'audio.quality.standard', 'audio.quality.high', 'audio.quality.custom',
    'audio.transport', 'audio.transport.reliable', 'audio.transport.lowlatency', 'audio.transport.hintReliable',
    'audio.transport.hintLow', 'audio.dropped'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
  }
  assert.match(sections.ar, /'audio\.transport\.reliable': '[^']*موثوق/, 'Arabic reliable label is translated');
});
