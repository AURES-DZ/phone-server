'use strict';
// REQ-20261219-013: feasibility + resource-budget confirmation for on-device lightweight AI.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, 'p'), 'utf8');
const doc = fs.readFileSync(path.join(root, 'docs/AI-LIGHTWEIGHT-MODELS.md'), 'utf8');
const core = fs.readFileSync(path.join(root, 'app/src/main/java/dev/phoneserver/AiCore.kt'), 'utf8');

test('the lightweight AI doc picks the lightest viable models with budgets', () => {
  assert.match(doc, /## Feasibility confirmation on current HEAD/);
  assert.match(doc, /text GGUF runtime/);
  assert.match(doc, /Qwen2\.5 0\.5B Instruct Q4_K_M/);
  assert.match(doc, /Qwen2\.5 1\.5B Instruct Q4_K_M/);
  assert.match(doc, /Gemma 3 1B/);
  assert.match(doc, /Gemma 4 E2B/);
  assert.match(doc, /MediaPipe Face Detector/);
  assert.match(doc, /MobileFaceNet/);
  assert.match(doc, /EfficientDet-Lite0/);
  assert.match(doc, /Silero VAD/);
  assert.match(doc, /whisper\.cpp tiny/);
  assert.match(doc, /Resource budget/);
  assert.match(doc, /491 MB/);
  assert.match(doc, /<400 MB transient RAM/);
  assert.match(doc, /never leave the device/);
});

test('the shipped llama runtime and AiCore catalog back the command-execution pick', () => {
  for (const id of ['qwen2.5-0.5b', 'qwen2.5-1.5b', 'gemma3-1b', 'gemma4-e2b']) {
    assert.ok(core.includes(`LocalModel("${id}"`), `${id} is in AiCore catalog`);
  }
  assert.match(core, /fun advise\(/);
  assert.match(core, /ramMb get\(\) = activeBytes \/ 1048576 \* 13 \/ 10 \+ 400/);
  assert.ok(fs.existsSync(path.join(root, 'app/src/main/java/dev/phoneserver/LlamaRuntime.kt')));
  assert.ok(fs.existsSync(path.join(root, 'native/build-llama.sh')));
});
