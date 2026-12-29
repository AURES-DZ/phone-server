'use strict';
// REQ-20261229-006 Priority 1 — Phone-side shared fixture validation for
// `phoneserver-smooth/v1` (docs/PHONE-SERVER-PHASE1-TEST-PLAN.md §2–§4).
// Phase 1: spec + fixtures only; no networking/product code changes.
// Loads every fixture from disk (not inline copies), asserts envelope fields,
// IDs, UTC timestamps, closed enums, limits, record_hash canonicalization,
// and failure on tampered/missing fields. Mirrors the Smooth-side validator.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const {execSync} = require('node:child_process');

const root = path.join(__dirname, '..');
const FIX = path.join(root, 'docs', 'fixtures', 'phoneserver-smooth', 'v1');
const read = (p) => fs.readFileSync(p, 'utf8');
const parse = (p) => JSON.parse(read(p));

const MANIFEST = path.join(FIX, 'MANIFEST.sha256');
const PROTOCOL = 'phoneserver-smooth/v1';
const DIGEST = 'f0d082f1f942424e52d73eadb0f75c682aa9262270e4f2270e90e7745fe3c6bf';

const CLOSED_TYPES = new Set([
  'PairingRequest', 'PairingApproval', 'DeviceRegistration', 'Heartbeat',
  'ConnectionStatus', 'DesktopSnapshot', 'PhoneSnapshot', 'NotificationEvent',
  'EventAck', 'DesktopCommand', 'CommandResult', 'MCPIdentity',
  'AuthorizationScope', 'AuditRecord', 'Error',
]);

const ENVELOPE_KEYS = new Set([
  'protocol', 'type', 'message_id', 'sent_at', 'correlation_id',
  'idempotency_key', 'payload',
]);

const ID_RE = /^(msg|pr|pa|reg|dev|hb|cs|snap|evt|ack|cmd|res|mcp|scp|aud|cred|err)_[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const TIME_RE = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,3})?Z$/;
const IDEMPOTENCY_RE = /^[A-Za-z0-9][A-Za-z0-9._:-]{7,127}$/;
const SHA256_PREFIX_RE = /^sha256:[0-9a-f]{64}$/;

const SCORES = {
  'status.get': 'status.read',
  'notification.dismiss': 'notifications.receive',
  'notification.clear': 'notifications.receive',
  'media.transport': 'commands.execute',
  'taskbar.restore': 'commands.execute',
};

function canonicalJson(obj) {
  if (obj === null || typeof obj !== 'object') return JSON.stringify(obj);
  if (Array.isArray(obj)) return '[' + obj.map(canonicalJson).join(',') + ']';
  const keys = Object.keys(obj).sort();
  return '{' + keys.map((k) => JSON.stringify(k) + ':' + canonicalJson(obj[k])).join(',') + '}';
}

function sha256hex(buf) {
  return crypto.createHash('sha256').update(buf).digest('hex');
}

function depth(v, d = 0) {
  if (d > 20) return d;
  if (Array.isArray(v)) return v.reduce((m, x) => Math.max(m, depth(x, d + 1)), d);
  if (v && typeof v === 'object') {
    return Object.values(v).reduce((m, x) => Math.max(m, depth(x, d + 1)), d);
  }
  return d;
}

function validateEnvelope(obj) {
  const keys = Object.keys(obj);
  for (const k of keys) {
    if (!ENVELOPE_KEYS.has(k)) throw new Error('unknown top-level field: ' + k);
  }
  for (const k of ENVELOPE_KEYS) {
    if (!(k in obj)) throw new Error('missing envelope field: ' + k);
  }
  if (obj.protocol !== PROTOCOL) throw new Error('bad protocol');
  if (!CLOSED_TYPES.has(obj.type)) throw new Error('unknown type');
  if (!ID_RE.test(obj.message_id)) throw new Error('bad message_id');
  if (!ID_RE.test(obj.correlation_id)) throw new Error('bad correlation_id');
  if (!TIME_RE.test(obj.sent_at)) throw new Error('bad sent_at');
  if (!IDEMPOTENCY_RE.test(obj.idempotency_key)) throw new Error('bad idempotency_key');
  if (JSON.stringify(obj).length > 65536) throw new Error('payload_too_large');
  if (depth(obj) > 16) throw new Error('invalid_schema (depth)');
  return obj;
}

const fixtureFiles = fs.readdirSync(FIX).filter((f) => f.endsWith('.json')).sort();
const manifest =
  read(MANIFEST).trim().split('\n').map((l) => l.trim()).filter(Boolean);

test('mirror: manifest lists exactly the 32 JSON fixtures', () => {
  assert.strictEqual(fixtureFiles.length, 32, `expected 32 JSON fixtures, got ${fixtureFiles.length}`);
  assert.strictEqual(manifest.length, 32, `expected 32 manifest lines, got ${manifest.length}`);
  const listed = new Set(manifest.map((l) => l.replace(/^[0-9a-f]{64}\s+/, '')));
  for (const f of fixtureFiles) assert.ok(listed.has(f), `manifest missing ${f}`);
});

test('mirror: sha256sum -c MANIFEST.sha256 → all 32 OK', () => {
  const out = execSync('sha256sum -c MANIFEST.sha256', {cwd: FIX, encoding: 'utf8'});
  const lines = out.trim().split('\n').filter(Boolean);
  assert.strictEqual(lines.length, 32, `expected 32 OK lines, got ${lines.length}`);
  for (const l of lines) assert.ok(l.endsWith(': OK'), `not OK: ${l}`);
});

test('mirror: fixture-set digest equals f0d082f1...', () => {
  const sorted = [...manifest].sort().join('\n') + '\n';
  const digest = sha256hex(Buffer.from(sorted, 'utf8'));
  assert.strictEqual(digest, DIGEST, 'fixture-set digest mismatch');
});

test('mirror: reference validator script → 719 checks, 0 failures', () => {
  const out = execSync('python3 scripts/validate_contract_fixtures.py', {cwd: root, encoding: 'utf8'});
  assert.match(out, /719 checks, 0 failure\(s\)/);
  assert.match(out, /ALL FIXTURES VALID \(32\/32 manifest OK/);
});

test('envelope: every fixture validates envelope + per-type rules', () => {
  for (const f of fixtureFiles) {
    const obj = parse(path.join(FIX, f));
    validateEnvelope(obj);
    const p = obj.payload;
    switch (obj.type) {
      case 'PairingRequest':
        assert.ok(p.pairing_code && p.pairing_code.startsWith('psc_'), `${f}: pairing_code`);
        assert.ok(p.expires_at && TIME_RE.test(p.expires_at), `${f}: expires_at`);
        break;
      case 'PairingApproval':
        assert.ok(p.decision === 'approved' || p.decision === 'denied', `${f}: decision`);
        if (p.decision === 'approved') {
          assert.ok(p.credential && typeof p.credential === 'object', `${f}: credential`);
          assert.strictEqual(p.credential.is_master_token, false, `${f}: not master token`);
          assert.ok(p.device_id, `${f}: device_id`);
          assert.ok(Array.isArray(p.approved_scopes) && p.approved_scopes.length > 0, `${f}: approved scopes`);
        } else {
          assert.strictEqual(p.device_id, null, `${f}: denied has no device`);
          assert.strictEqual(p.credential, null, `${f}: denied has no credential`);
          assert.deepStrictEqual(p.approved_scopes, [], `${f}: denied has no scopes`);
        }
        break;
      case 'DeviceRegistration':
        assert.ok(Array.isArray(p.scopes), `${f}: scopes`);
        break;
      case 'Heartbeat':
        assert.ok(typeof p.sequence === 'number' && p.sequence >= 0, `${f}: sequence`);
        break;
      case 'DesktopCommand':
        assert.ok(Object.prototype.hasOwnProperty.call(SCORES, p.action), `${f}: action allowlist`);
        break;
      case 'MCPIdentity':
        assert.strictEqual(p.is_master_token, false, `${f}: not master token`);
        assert.strictEqual(p.credential_kind, 'device_scoped', `${f}: credential_kind`);
        break;
      case 'AuditRecord': {
        assert.ok(SHA256_PREFIX_RE.test(p.record_hash), `${f}: record_hash`);
        const copy = {...p};
        delete copy.record_hash;
        const expected = 'sha256:' + sha256hex(Buffer.from(canonicalJson(copy), 'utf8'));
        assert.strictEqual(p.record_hash, expected, `${f}: record_hash canonical`);
        break;
      }
    }
  }
});

test('audit chain: chained.prev_hash == genesis.record_hash', () => {
  const genesis = parse(path.join(FIX, 'audit_record.json'));
  const chained = parse(path.join(FIX, 'audit_record_chained.json'));
  assert.strictEqual(chained.payload.prev_hash, genesis.payload.record_hash);
});

test('security: no real secret/token values in fixtures', () => {
  const secretKey = /^(secret|token|password|api_key|apiKey|master_token|access_token)$/i;
  const realish = /^(sk-[A-Za-z0-9]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|AKIA[0-9A-Z]{16})/;
  const walk = (v, f) => {
    if (Array.isArray(v)) return v.forEach((x) => walk(x, f));
    if (v && typeof v === 'object') {
      for (const [k, val] of Object.entries(v)) {
        if (typeof val === 'string' && secretKey.test(k) && !/EXAMPLE_ONLY/.test(val)) {
          assert.fail(`${f}: secret-like field ${k} without EXAMPLE_ONLY`);
        }
        if (typeof val === 'string' && realish.test(val)) {
          assert.fail(`${f}: real-looking credential value in ${k}`);
        }
        walk(val, f);
      }
    }
  };
  for (const f of fixtureFiles) walk(parse(path.join(FIX, f)), f);
});

test('negative: unknown top-level field rejected as invalid_schema', () => {
  const base = parse(path.join(FIX, 'pairing_request.json'));
  const extra = JSON.parse(JSON.stringify(base));
  extra.extra = 1;
  assert.throws(() => validateEnvelope(extra), /unknown top-level field/);
});

test('negative: missing protocol rejected', () => {
  const base = parse(path.join(FIX, 'pairing_request.json'));
  const missing = JSON.parse(JSON.stringify(base));
  delete missing.protocol;
  assert.throws(() => validateEnvelope(missing), /missing envelope field/);
});

test('negative: tampered audit record_hash detected', () => {
  const rec = parse(path.join(FIX, 'audit_record.json'));
  const bad = JSON.parse(JSON.stringify(rec));
  bad.payload.record_hash = 'sha256:' + '0'.repeat(64);
  const copy = {...bad.payload};
  delete copy.record_hash;
  const expected = 'sha256:' + sha256hex(Buffer.from(canonicalJson(copy), 'utf8'));
  assert.notStrictEqual(bad.payload.record_hash, expected);
});
