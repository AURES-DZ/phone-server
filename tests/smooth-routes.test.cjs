'use strict';
// Phase 1 Smooth pairing/registry routes (REQ-20261229-006 P2, SMOOTH-1).
// Verifies the mock mirrors the real /api/smooth/* contract: single-use ticket (TTL <= 5 min),
// rate-limited creation, scope subset approval, list/revoke/rotate, audit ids only, no secrets.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer} = require('./dashboard-mock/server.cjs');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    const text = await res.text();
    let data; try { data = JSON.parse(text); } catch { data = {raw: text}; }
    return {status: res.status, data};
  };
  return {request};
}

const fp = 'sha256:' + '0'.repeat(64);
const code = 'A'.repeat(32);
const nonce = 'N'.repeat(24);

test('create pairing ticket returns one-time code and expires_at; code never appears in audit args', async t => {
  const f = await fixture(t);
  const r = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=Demo&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read,notifications.send`);
  assert.equal(r.status, 200);
  assert.equal(r.data.ok, true);
  assert.match(r.data.ticket_id, /^pr_/);
  assert.equal(r.data.pairing_code, code);
  assert.deepEqual(r.data.requested_scopes, ['status.read', 'notifications.send']);
  const exp = Date.parse(r.data.expires_at);
  assert.ok(exp > Date.now() && exp <= Date.now() + 5 * 60 * 1000 + 2000);
  // audit recorded ids/scopes only
  const audit = await f.request('mcp/audit');
  const reqEntry = audit.data.entries.find(e => e.tool === 'pairing.request');
  assert.ok(reqEntry);
  assert.ok(!reqEntry.args.includes(code), 'pairing code must never be audited');
  assert.ok(reqEntry.args.includes(r.data.ticket_id));
});

test('approve creates scoped registration (subset of policy), deny leaves no registration', async t => {
  const f = await fixture(t);
  const created = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=Demo&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read,notifications.send`);
  const ticketId = created.data.ticket_id;
  const approved = await f.request(`smooth/pairing-ticket/${encodeURIComponent(ticketId)}/approve`, 'POST', {});
  assert.equal(approved.status, 200);
  assert.equal(approved.data.ok, true);
  assert.match(approved.data.device_id, /^dev_pr_/);
  assert.match(approved.data.credential_id, /^cred_pr_/);
  // notifications.send is not in mock policy, so approval is subset
  assert.deepEqual(approved.data.approved_scopes, ['status.read']);

  const list = await f.request('smooth/registrations');
  assert.equal(list.status, 200);
  assert.equal(list.data.registrations.length, 1);
  assert.equal(list.data.registrations[0].device_id, approved.data.device_id);
  assert.deepEqual(list.data.registrations[0].scopes, ['status.read']);

  // deny flow
  const created2 = await f.request(`smooth/pairing-ticket?code=${'B'.repeat(32)}&client_nonce=${nonce}&desktop_name=Demo2&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read`);
  const denied = await f.request(`smooth/pairing-ticket/${encodeURIComponent(created2.data.ticket_id)}/deny`, 'POST', {});
  assert.equal(denied.status, 200);
  assert.equal(denied.data.decision, 'denied');
  const list2 = await f.request('smooth/registrations');
  assert.equal(list2.data.registrations.length, 1, 'deny must not create a registration');
});

test('revoke and rotate work; rotate fails after revoke', async t => {
  const f = await fixture(t);
  const created = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=Demo&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read`);
  const approved = await f.request(`smooth/pairing-ticket/${encodeURIComponent(created.data.ticket_id)}/approve`, 'POST', {});
  const deviceId = approved.data.device_id;

  const rotated = await f.request(`smooth/registrations/${encodeURIComponent(deviceId)}/rotate`, 'POST', {});
  assert.equal(rotated.status, 200);
  assert.equal(rotated.data.ok, true);
  assert.match(rotated.data.credential_id, /_rotated_/);
  assert.ok(Date.parse(rotated.data.rotation_due_at) > Date.now());

  const revoked = await f.request(`smooth/registrations/${encodeURIComponent(deviceId)}/revoke`, 'POST', {});
  assert.equal(revoked.status, 200);
  assert.equal(revoked.data.decision, 'revoked');

  const list = await f.request('smooth/registrations');
  assert.equal(list.data.registrations.length, 0, 'revoked device must not be active');

  const rotateAfter = await f.request(`smooth/registrations/${encodeURIComponent(deviceId)}/rotate`, 'POST', {});
  assert.equal(rotateAfter.status, 404);
});

test('bad inputs are rejected (code/fingerprint/nonce)', async t => {
  const f = await fixture(t);
  const badCode = await f.request(`smooth/pairing-ticket?code=short&client_nonce=${nonce}&desktop_name=Demo&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read`);
  assert.equal(badCode.status, 400);
  assert.equal(badCode.data.error, 'invalid_pairing_code');

  const badFp = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=Demo&platform=windows&device_fingerprint=bad&requested_scopes=status.read`);
  assert.equal(badFp.status, 400);
  assert.equal(badFp.data.error, 'invalid_device_fingerprint');

  const badNonce = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=short&desktop_name=Demo&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read`);
  assert.equal(badNonce.status, 400);
  assert.equal(badNonce.data.error, 'invalid_client_nonce');
});

test('connection lifecycle: create, get by device, list, heartbeat', async t => {
  const f = await fixture(t);
  // Connection requires an approved device registration
  const ticket = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=DemoConn&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read`);
  const approved = await f.request(`smooth/pairing-ticket/${encodeURIComponent(ticket.data.ticket_id)}/approve`, 'POST', {});
  assert.equal(approved.status, 200);
  const devId = approved.data.device_id;

  // connection for an unregistered device is rejected
  const unpaired = await f.request('smooth/connection', 'POST', {device_id: 'dev_pr_unpaired', status: 'connected'});
  assert.equal(unpaired.status, 404);

  // create a connection
  const created = await f.request('smooth/connection', 'POST', {device_id: devId, status: 'connected'});
  assert.equal(created.status, 200);
  assert.equal(created.data.ok, true);
  assert.match(created.data.connection_id, /^cs_/);
  assert.equal(created.data.device_id, devId);
  assert.equal(created.data.status, 'connected');
  const connId = created.data.connection_id;

  // get by device
  const got = await f.request(`smooth/connection/${encodeURIComponent(devId)}`);
  assert.equal(got.status, 200);
  assert.equal(got.data.ok, true);
  assert.equal(got.data.connection_id, connId);
  assert.equal(got.data.device_id, devId);
  assert.equal(got.data.status, 'connected');

  // list connections shows it
  const list = await f.request('smooth/connections');
  assert.equal(list.status, 200);
  assert.equal(list.data.ok, true);
  assert.ok(list.data.connections.some(c => c.connection_id === connId));

  // heartbeat refreshes it
  const hb = await f.request('smooth/heartbeat', 'POST', {connection_id: connId, last_event_ack_id: null});
  assert.equal(hb.status, 200);
  assert.equal(hb.data.ok, true);
  assert.match(hb.data.heartbeat_id, /^hb_/);
  assert.equal(hb.data.connection_id, connId);

  // heartbeat on unknown connection -> 404
  const hbBad = await f.request('smooth/heartbeat', 'POST', {connection_id: 'cs_missing'});
  assert.equal(hbBad.status, 404);

  // heartbeat without connection_id -> 400
  const hbNoId = await f.request('smooth/heartbeat', 'POST', {});
  assert.equal(hbNoId.status, 400);
  assert.equal(hbNoId.data.error, 'missing_connection_id');
});

test('desktop commands: validation, idempotency and scope/params rules', async t => {
  const f = await fixture(t);
  // device with scopes status.read, notifications.receive, commands.execute
  const ticket = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=DemoCmd&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read,notifications.receive,commands.execute`);
  assert.equal(ticket.status, 200);
  const approved = await f.request(`smooth/pairing-ticket/${encodeURIComponent(ticket.data.ticket_id)}/approve`, 'POST', {});
  assert.equal(approved.status, 200);
  const devId = approved.data.device_id;

  // ok: status.get needs status.read and no params
  const okCmd = await f.request('smooth/commands', 'POST', {command_id: 'cmd_1', device_id: devId, action: 'status.get', required_scope: 'status.read', params: {}, origin: 'phone_dashboard'});
  assert.equal(okCmd.status, 200);
  assert.equal(okCmd.data.ok, true);
  assert.equal(okCmd.data.status, 'ok');
  assert.equal(okCmd.data.action, 'status.get');

  // unknown action
  const unk = await f.request('smooth/commands', 'POST', {command_id: 'cmd_2', device_id: devId, action: 'bogus.action', required_scope: 'status.read', params: {}, origin: 'phone_dashboard'});
  assert.equal(unk.data.status, 'unknown_action');

  // wrong required_scope
  const wrongScope = await f.request('smooth/commands', 'POST', {command_id: 'cmd_3', device_id: devId, action: 'status.get', required_scope: 'commands.execute', params: {}, origin: 'phone_dashboard'});
  assert.equal(wrongScope.data.status, 'invalid_required_scope');

  // missing local_note_id param -> invalid_params
  const badParams = await f.request('smooth/commands', 'POST', {command_id: 'cmd_4', device_id: devId, action: 'notification.dismiss', required_scope: 'notifications.receive', params: {}, origin: 'phone_dashboard'});
  assert.equal(badParams.data.status, 'invalid_params');

  // media.transport without confirmation -> missing_confirmation
  const noConf = await f.request('smooth/commands', 'POST', {command_id: 'cmd_5', device_id: devId, action: 'media.transport', required_scope: 'commands.execute', params: {action: 'next'}, origin: 'phone_dashboard'});
  assert.equal(noConf.data.status, 'missing_confirmation');

  // duplicate command_id returns the cached check
  const dup = await f.request('smooth/commands', 'POST', {command_id: 'cmd_1', device_id: devId, action: 'status.get', required_scope: 'status.read', params: {}, origin: 'phone_dashboard'});
  assert.equal(dup.status, 200);
  assert.equal(dup.data.command_id, 'cmd_1');
  assert.equal(dup.data.status, 'ok');

  // unknown device -> 404
  const noDev = await f.request('smooth/commands', 'POST', {command_id: 'cmd_6', device_id: 'dev_pr_missing', action: 'status.get', required_scope: 'status.read', params: {}, origin: 'phone_dashboard'});
  assert.equal(noDev.status, 404);
});

test('command result intake: ok/denied validation, idempotency, audit ids only', async t => {
  const f = await fixture(t);
  const ticket = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=DemoRes&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read`);
  assert.equal(ticket.status, 200);
  const approved = await f.request(`smooth/pairing-ticket/${encodeURIComponent(ticket.data.ticket_id)}/approve`, 'POST', {});
  assert.equal(approved.status, 200);
  const devId = approved.data.device_id;

  const issued = await f.request('smooth/commands', 'POST', {command_id: 'cmd_r1', device_id: devId, action: 'status.get', required_scope: 'status.read', params: {}, origin: 'phone_dashboard'});
  assert.equal(issued.data.status, 'ok');

  const nowIso = new Date().toISOString();
  const expIso = new Date(Date.now() + 60 * 1000).toISOString();
  const okRes = await f.request('smooth/command-result', 'POST', {result_id: 'res_r1', command_id: 'cmd_r1', device_id: devId, status: 'ok', result: {dismissed: true}, error: null, duration_ms: 4, completed_at: nowIso, expires_at: expIso});
  assert.equal(okRes.status, 200);
  assert.equal(okRes.data.ok, true);
  assert.equal(okRes.data.result_id, 'res_r1');
  assert.equal(okRes.data.status, 'ok');

  // audit recorded ids/status only, never the result payload
  const audit = await f.request('mcp/audit');
  const execEntry = audit.data.entries.find(e => e.tool === 'command.executed' && e.args.includes('res_r1'));
  assert.ok(execEntry, 'accepted ok result must audit command.executed');
  assert.ok(!execEntry.args.includes('dismissed'), 'result payload must never be audited');

  // duplicate result_id returns the cached check
  const dup = await f.request('smooth/command-result', 'POST', {result_id: 'res_r1', command_id: 'cmd_r1', device_id: devId, status: 'bogus'});
  assert.equal(dup.status, 200);
  assert.equal(dup.data.result_id, 'res_r1');
  assert.equal(dup.data.status, 'ok');

  // denied without error -> missing_error
  const issued2 = await f.request('smooth/commands', 'POST', {command_id: 'cmd_r2', device_id: devId, action: 'status.get', required_scope: 'status.read', params: {}, origin: 'phone_dashboard'});
  assert.equal(issued2.data.status, 'ok');
  const noErr = await f.request('smooth/command-result', 'POST', {result_id: 'res_r2', command_id: 'cmd_r2', device_id: devId, status: 'denied', result: null, error: null, duration_ms: 0});
  assert.equal(noErr.data.status, 'missing_error');

  // denied with error -> denied, audited as command.denied
  const denied = await f.request('smooth/command-result', 'POST', {result_id: 'res_r3', command_id: 'cmd_r2', device_id: devId, status: 'denied', result: null, error: {code: 'scope_denied', message: 'Command requires explicit confirmation'}, duration_ms: 0, completed_at: nowIso, expires_at: expIso});
  assert.equal(denied.data.status, 'denied');
  const audit2 = await f.request('mcp/audit');
  assert.ok(audit2.data.entries.some(e => e.tool === 'command.denied' && e.args.includes('res_r3')));

  // unknown result status -> invalid_status
  const badStatus = await f.request('smooth/command-result', 'POST', {result_id: 'res_r4', command_id: 'cmd_r2', device_id: devId, status: 'bogus'});
  assert.equal(badStatus.data.status, 'invalid_status');

  // ok with an error object -> invalid_error
  const okErr = await f.request('smooth/command-result', 'POST', {result_id: 'res_r5', command_id: 'cmd_r2', device_id: devId, status: 'ok', result: {dismissed: true}, error: {code: 'x', message: 'y'}});
  assert.equal(okErr.data.status, 'invalid_error');

  // unknown device -> 404
  const noDev = await f.request('smooth/command-result', 'POST', {result_id: 'res_r6', command_id: 'cmd_r2', device_id: 'dev_pr_missing', status: 'ok', result: {}});
  assert.equal(noDev.status, 404);
});

test('notification event + ack intake: opt-in, privacy, dedup, ack validation', async t => {
  const f = await fixture(t);
  const ticket = await f.request(`smooth/pairing-ticket?code=${code}&client_nonce=${nonce}&desktop_name=DemoNotif&platform=windows&device_fingerprint=${fp}&requested_scopes=status.read`);
  const approved = await f.request(`smooth/pairing-ticket/${encodeURIComponent(ticket.data.ticket_id)}/approve`, 'POST', {});
  assert.equal(approved.status, 200);
  const devId = approved.data.device_id;

  const nowIso = new Date().toISOString();
  const expIso = new Date(Date.now() + 60 * 1000).toISOString();

  // ok: title_only, opted in, valid dedup key
  const okEv = await f.request('smooth/notification', 'POST', {
    event_id: 'evt_n1', device_id: devId, origin: 'phone', hop: 1, max_hops: 2,
    source: 'phone_relay',
    privacy: { mode: 'title_only', policy: 'allowlist', redacted: true, redaction_version: 1 },
    package: 'com.example.chat', app_name: 'Example Chat', title: 'Hello', body: '',
    priority: 'normal', posted_at: nowIso,
    dedup_key: 'sha256:' + 'd'.repeat(64),
    receiver_opt_in: true, expires_at: expIso
  });
  assert.equal(okEv.status, 200);
  assert.equal(okEv.data.ok, true);
  assert.equal(okEv.data.status, 'accepted');
  assert.equal(okEv.data.event_id, 'evt_n1');

  // audit recorded ids/mode/policy/priority/status only, never title/body/package
  const audit = await f.request('mcp/audit');
  const evEntry = audit.data.entries.find(e => e.tool === 'notification.event' && e.args.includes('evt_n1'));
  assert.ok(evEntry, 'accepted event must audit notification.event');
  assert.ok(!evEntry.args.includes('Hello') && !evEntry.args.includes('com.example.chat'), 'content must not be audited');

  // duplicate event_id -> duplicate
  const dup = await f.request('smooth/notification', 'POST', {
    event_id: 'evt_n1', device_id: devId, origin: 'phone', hop: 1, max_hops: 2,
    source: 'phone_relay', privacy: { mode: 'title_only', policy: 'allowlist', redacted: true, redaction_version: 1 },
    package: 'com.example.chat', app_name: 'Example Chat', title: 'Hi', body: '',
    priority: 'normal', posted_at: nowIso, dedup_key: 'sha256:' + 'd'.repeat(64),
    receiver_opt_in: true, expires_at: expIso
  });
  assert.equal(dup.data.status, 'duplicate');

  // not opted in -> opt_out
  const noOpt = await f.request('smooth/notification', 'POST', {
    event_id: 'evt_n2', device_id: devId, origin: 'phone', hop: 1, max_hops: 2,
    source: 'phone_relay', privacy: { mode: 'title_only', policy: 'allowlist', redacted: true, redaction_version: 1 },
    package: 'com.example.chat', app_name: 'Example Chat', title: 'X', body: '',
    priority: 'normal', posted_at: nowIso, dedup_key: 'sha256:' + 'e'.repeat(64),
    receiver_opt_in: false, expires_at: expIso
  });
  assert.equal(noOpt.data.status, 'opt_out');

  // off mode -> invalid_privacy
  const offMode = await f.request('smooth/notification', 'POST', {
    event_id: 'evt_n3', device_id: devId, origin: 'phone', hop: 1, max_hops: 2,
    source: 'phone_relay', privacy: { mode: 'off', policy: 'allowlist', redacted: true, redaction_version: 1 },
    package: 'com.example.chat', app_name: 'Example Chat', title: 'X', body: '',
    priority: 'normal', posted_at: nowIso, dedup_key: 'sha256:' + 'f'.repeat(64),
    receiver_opt_in: true, expires_at: expIso
  });
  assert.equal(offMode.data.status, 'invalid_privacy');

  // bad dedup key -> invalid_dedup
  const badDk = await f.request('smooth/notification', 'POST', {
    event_id: 'evt_n4', device_id: devId, origin: 'phone', hop: 1, max_hops: 2,
    source: 'phone_relay', privacy: { mode: 'title_only', policy: 'allowlist', redacted: true, redaction_version: 1 },
    package: 'com.example.chat', app_name: 'Example Chat', title: 'X', body: '',
    priority: 'normal', posted_at: nowIso, dedup_key: 'not-sha256',
    receiver_opt_in: true, expires_at: expIso
  });
  assert.equal(badDk.data.status, 'invalid_dedup');

  // secret notification (privacy.secret) -> secret_dropped
  const secEv = await f.request('smooth/notification', 'POST', {
    event_id: 'evt_n6', device_id: devId, origin: 'phone', hop: 1, max_hops: 2,
    source: 'phone_relay',
    privacy: { mode: 'full', policy: 'user_forward', redacted: false, redaction_version: 1, secret: true },
    package: 'com.example.chat', app_name: 'Example Chat', title: 'S', body: 'x',
    priority: 'normal', posted_at: nowIso,
    dedup_key: 'sha256:' + 'h'.repeat(64),
    receiver_opt_in: true, expires_at: expIso
  });
  assert.equal(secEv.data.status, 'secret_dropped');

  // unknown device -> 404
  const noDev = await f.request('smooth/notification', 'POST', {
    event_id: 'evt_n5', device_id: 'dev_pr_missing', origin: 'phone', hop: 1, max_hops: 2,
    source: 'phone_relay', privacy: { mode: 'title_only', policy: 'allowlist', redacted: true, redaction_version: 1 },
    package: 'com.example.chat', app_name: 'Example Chat', title: 'X', body: '',
    priority: 'normal', posted_at: nowIso, dedup_key: 'sha256:' + 'g'.repeat(64),
    receiver_opt_in: true, expires_at: expIso
  });
  assert.equal(noDev.status, 404);

  // --- ack ---
  const okAck = await f.request('smooth/ack', 'POST', {
    ack_id: 'ack_n1', event_id: 'evt_n1', status: 'accepted',
    received_at: nowIso, expires_at: expIso
  });
  assert.equal(okAck.status, 200);
  assert.equal(okAck.data.ok, true);
  assert.equal(okAck.data.status, 'accepted');

  // duplicate ack_id -> cached accepted
  const dupAck = await f.request('smooth/ack', 'POST', {
    ack_id: 'ack_n1', event_id: 'evt_n1', status: 'rejected', error_code: 'schema_rejected'
  });
  assert.equal(dupAck.data.status, 'accepted');

  // rejected without error_code -> missing_error_code
  const noEc = await f.request('smooth/ack', 'POST', {
    ack_id: 'ack_n2', event_id: 'evt_n1', status: 'rejected'
  });
  assert.equal(noEc.data.status, 'missing_error_code');

  // rejected with invalid error_code -> invalid_error_code
  const badEc = await f.request('smooth/ack', 'POST', {
    ack_id: 'ack_n4', event_id: 'evt_n1', status: 'rejected', error_code: 'nope'
  });
  assert.equal(badEc.data.status, 'invalid_error_code');

  // rejected with valid error_code -> accepted
  const rej = await f.request('smooth/ack', 'POST', {
    ack_id: 'ack_n2', event_id: 'evt_n1', status: 'rejected', error_code: 'dedup_rejected'
  });
  assert.equal(rej.data.status, 'rejected');
  const audit2 = await f.request('mcp/audit');
  assert.ok(audit2.data.entries.some(e => e.tool === 'event.ack' && e.args.includes('ack_n2')));

  // invalid status -> invalid_status
  const badSt = await f.request('smooth/ack', 'POST', {
    ack_id: 'ack_n3', status: 'bogus'
  });
  assert.equal(badSt.data.status, 'invalid_status');

  // blank ack_id -> invalid_input
  const blank = await f.request('smooth/ack', 'POST', { ack_id: '', status: 'accepted' });
  assert.equal(blank.data.status, 'invalid_input');
});
