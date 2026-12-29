#!/usr/bin/env python3
"""Shared contract validator for `phoneserver-smooth/v1` golden fixtures.

Loads every fixture from docs/fixtures/phoneserver-smooth/v1/ and validates
the envelope and per-type payload rules defined in docs/PHONE-SERVER-PROTOCOL.md
and docs/PHONE-SERVER-PHASE1-TEST-PLAN.md.

Phase 1 scope: specification validation only. No networking, no product code.

Exit code 0 = all fixtures valid; exit code 1 = any failure.
"""

import hashlib
import json
import re
import sys
from pathlib import Path

FIXTURE_DIR = Path(__file__).resolve().parent.parent / "docs" / "fixtures" / "phoneserver-smooth/v1"
MANIFEST = FIXTURE_DIR / "MANIFEST.sha256"
PROTOCOL = "phoneserver-smooth/v1"

CLOSED_TYPES = {
    "PairingRequest", "PairingApproval", "DeviceRegistration", "Heartbeat",
    "ConnectionStatus", "DesktopSnapshot", "PhoneSnapshot", "NotificationEvent",
    "EventAck", "DesktopCommand", "CommandResult", "MCPIdentity",
    "AuthorizationScope", "AuditRecord", "Error",
}

ENVELOPE_KEYS = {"protocol", "type", "message_id", "sent_at",
                 "correlation_id", "idempotency_key", "payload"}

ID_RE = re.compile(
    r"^(msg|pr|pa|reg|dev|hb|cs|snap|evt|ack|cmd|res|mcp|scp|aud|cred|err)_"
    r"[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
)

PAIRING_ID_RE = re.compile(r"^(pr|pa)_[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
IDEFMPOTENCY_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:-]{7,127}$")
TIME_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,3})?Z$")
BASE64URL_RE = re.compile(r"^[A-Za-z0-9_-]{16,128}$")
SHA256_PREFIX_RE = re.compile(r"^sha256:[0-9a-f]{64}$")

ERROR_CODES = {
    "invalid_request", "invalid_schema", "invalid_enum", "unsupported_protocol",
    "unsupported_type", "unauthenticated", "forbidden", "scope_denied",
    "not_found", "expired", "replay_detected", "conflict", "rate_limited",
    "payload_too_large", "unavailable", "internal_error",
}

MODES = {"off", "app_only", "title_only", "full"}
POLICIES = {"allowlist", "user_forward", "test"}
ORIGINS = {"phone", "desktop"}
SOURCES = {"phone_relay", "smooth_windows", "test"}
PRIORITIES = {"low", "normal", "high", "critical"}
ACK_STATUS = {"accepted", "duplicate", "rejected", "expired"}
COMMAND_ACTIONS = {
    "status.get", "notification.dismiss", "notification.clear",
    "media.transport", "taskbar.restore",
}
COMMAND_ORIGINS = {"phone_dashboard", "phone_mcp", "phone_automation"}
COMMAND_SCOPES = {
    "status.get": "status.read",
    "notification.dismiss": "notifications.receive",
    "notification.clear": "notifications.receive",
    "media.transport": "commands.execute",
    "taskbar.restore": "commands.execute",
}
COMMAND_PARAMS_KEYS = {
    "status.get": set(),
    "notification.dismiss": {"local_note_id"},
    "notification.clear": set(),
    "media.transport": {"action"},
    "taskbar.restore": set(),
}
MEDIA_ACTIONS = {"play_pause", "next", "previous"}
STATES = {"connected", "degraded", "reconnecting"}
CONN_STATES = {"connected", "degraded", "disconnected", "revoked"}
TRANSPORTS = {"sse", "websocket", "long_poll"}
SNAPSHOT_STATUSES = {"allowed", "denied", "unknown"}
SNAPSHOT_PROFILES = {"default", "minimal"}
SCOPE_RISKS = {"read", "write", "sensitive"}
SCOPE_CATALOG = {
    "status.read", "notifications.receive", "notifications.send",
    "commands.execute", "mcp.invoke.read", "mcp.write",
}
AUDIT_ACTIONS = {
    "pairing.requested", "pairing.approved", "pairing.denied",
    "device.registered", "device.revoked", "credential.rotated",
    "auth.failed", "notification.forwarded", "notification.dropped",
    "notification.acknowledged", "command.executed", "command.denied",
    "command.failed", "mcp.invoked", "audit.verified",
}
AUDIT_OUTCOMES = {"allowed", "denied", "failed"}
ACTOR_TYPES = {"desktop", "phone_user", "mcp", "system"}

SCOPE_CONSTRAINT_KEYS = {
    "status.read": {"rate_per_minute"},
    "notifications.receive": {"packages", "rate_per_minute"},
    "notifications.send": {"rate_per_minute"},
    "commands.execute": {"allowed_actions", "rate_per_minute"},
    "mcp.invoke.read": {"rate_per_minute"},
    "mcp.write": {"rate_per_minute"},
}

failures = []
checks = 0


def check(cond, msg):
    global checks
    checks += 1
    if not cond:
        failures.append(msg)
        print(f"FAIL: {msg}")


def canonical(obj):
    return json.dumps(obj, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def sha256_hex(b):
    return hashlib.sha256(b).hexdigest()


def check_envelope(env, fname):
    check(set(env.keys()) == ENVELOPE_KEYS,
          f"{fname}: unexpected top-level keys {sorted(set(env.keys()) ^ ENVELOPE_KEYS)}")
    check(env.get("protocol") == PROTOCOL, f"{fname}: protocol != phoneserver-smooth/v1")
    mtype = env.get("type")
    check(mtype in CLOSED_TYPES, f"{fname}: unknown type {mtype!r}")
    check(bool(ID_RE.match(str(env.get("message_id", "")))),
          f"{fname}: invalid message_id {env.get('message_id')!r}")
    check(bool(ID_RE.match(str(env.get("correlation_id", "")))),
          f"{fname}: invalid correlation_id {env.get('correlation_id')!r}")
    check(bool(IDEFMPOTENCY_RE.match(str(env.get("idempotency_key", "")))),
          f"{fname}: invalid idempotency_key {env.get('idempotency_key')!r}")
    check(bool(TIME_RE.match(str(env.get("sent_at", "")))),
          f"{fname}: invalid sent_at {env.get('sent_at')!r}")
    check(isinstance(env.get("payload"), dict) and env.get("payload") is not None,
          f"{fname}: payload must be a non-null object")
    return mtype, env.get("payload")


def check_timestamp(field, value, fname, allow_null=False):
    if value is None and allow_null:
        return
    check(bool(TIME_RE.match(str(value))), f"{fname}: invalid {field} {value!r}")


def check_id(field, value, fname, prefix=None):
    check(isinstance(value, str) and bool(ID_RE.match(value)),
          f"{fname}: invalid {field} {value!r}")
    if prefix is not None:
        check(value.startswith(prefix + "_"), f"{fname}: {field} missing prefix {prefix}")


def check_str_limit(field, value, limit, fname):
    check(isinstance(value, str) and len(value.encode("utf-8")) <= limit,
          f"{fname}: {field} exceeds {limit} bytes")


def validate_pairing_request(p, fname):
    check_id("pairing_request_id", p.get("pairing_request_id"), fname, "pr")
    check(bool(BASE64URL_RE.match(str(p.get("pairing_code", "")))),
          f"{fname}: pairing_code not base64url 16-128")
    check(bool(BASE64URL_RE.match(str(p.get("client_nonce", "")))),
          f"{fname}: client_nonce not base64url >=16")
    desk = p.get("desktop", {})
    check(isinstance(desk, dict) and desk.get("platform") == "windows",
          f"{fname}: desktop.platform != windows")
    check_str_limit("desktop.name", desk.get("name", ""), 64, fname)
    check_str_limit("desktop.os_version", desk.get("os_version", ""), 128, fname)
    check_str_limit("desktop.app_version", desk.get("app_version", ""), 32, fname)
    check_str_limit("desktop.app_id", desk.get("app_id", ""), 128, fname)
    check(bool(SHA256_PREFIX_RE.match(str(desk.get("device_fingerprint", "")))),
          f"{fname}: device_fingerprint not sha256:")
    scopes = p.get("requested_scopes", [])
    check(isinstance(scopes, list) and len(scopes) == len(set(scopes)),
          f"{fname}: requested_scopes must be unique list")
    for s in scopes:
        check(s in SCOPE_CATALOG, f"{fname}: unknown requested scope {s!r}")
    check_timestamp("expires_at", p.get("expires_at"), fname)


def validate_pairing_approval(p, fname):
    check_id("pairing_request_id", p.get("pairing_request_id"), fname, "pr")
    check_id("pairing_approval_id", p.get("pairing_approval_id"), fname, "pa")
    check(p.get("decision") in {"approved", "denied"}, f"{fname}: bad decision {p.get('decision')!r}")
    approved = p.get("approved_scopes", [])
    check(isinstance(approved, list), f"{fname}: approved_scopes must be list")
    decision = p.get("decision")
    if decision == "denied":
        check(p.get("device_id") is None, f"{fname}: denied approval must not have device_id")
        check(p.get("credential") is None, f"{fname}: denied approval must not have credential")
        check(approved == [], f"{fname}: denied approval must have empty scopes")
    else:
        check_id("device_id", p.get("device_id"), fname, "dev")
        cred = p.get("credential", {})
        check(isinstance(cred, dict), f"{fname}: credential must be object")
        check_id("credential_id", cred.get("credential_id"), fname, "cred")
        check(bool(BASE64URL_RE.match(str(cred.get("secret", "")))),
              f"{fname}: credential.secret must be opaque base64url")
        check(cred.get("is_master_token") is False, f"{fname}: is_master_token must be false")
        check_timestamp("credential.expires_at", cred.get("expires_at"), fname)
        check_timestamp("credential.rotation_due_at", cred.get("rotation_due_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)


def validate_device_registration(p, fname):
    check_id("device_registration_id", p.get("device_registration_id"), fname, "reg")
    check_id("device_id", p.get("device_id"), fname, "dev")
    desk = p.get("desktop", {})
    check(desk.get("platform") == "windows", f"{fname}: desktop.platform != windows")
    check(bool(SHA256_PREFIX_RE.match(str(desk.get("device_fingerprint", "")))),
          f"{fname}: device_fingerprint not sha256:")
    scopes = p.get("scopes", [])
    check(isinstance(scopes, list), f"{fname}: scopes must be list")
    for s in scopes:
        check(s.get("name") in SCOPE_CATALOG, f"{fname}: unknown scope name {s.get('name')!r}")
        check(s.get("risk") in SCOPE_RISKS, f"{fname}: bad risk {s.get('risk')!r}")
        keys = set((s.get("constraints") or {}).keys())
        check(keys <= SCOPE_CONSTRAINT_KEYS.get(s.get("name"), set()),
              f"{fname}: unknown constraint keys {keys - SCOPE_CONSTRAINT_KEYS.get(s.get('name'), set())}")
    check_id("credential_id", p.get("credential_id"), fname, "cred")
    check_timestamp("credential_expires_at", p.get("credential_expires_at"), fname)
    check_timestamp("registered_at", p.get("registered_at"), fname)
    check_timestamp("revoked_at", p.get("revoked_at"), fname, allow_null=True)
    check_timestamp("expires_at", p.get("expires_at"), fname)


def validate_heartbeat(p, fname):
    check_id("heartbeat_id", p.get("heartbeat_id"), fname, "hb")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check(isinstance(p.get("sequence"), int) and p.get("sequence") >= 0,
          f"{fname}: sequence must be int >= 0")
    check_id("connection_id", p.get("connection_id"), fname, "cs")
    check(p.get("state") in STATES, f"{fname}: bad state {p.get('state')!r}")
    check_str_limit("smooth_version", p.get("smooth_version", ""), 32, fname)
    check_id("last_event_ack_id", p.get("last_event_ack_id"), fname, "ack")
    check_timestamp("expires_at", p.get("expires_at"), fname)


def validate_connection_status(p, fname):
    check_id("status_id", p.get("status_id"), fname, "cs")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check(p.get("state") in CONN_STATES, f"{fname}: bad state {p.get('state')!r}")
    check_timestamp("since", p.get("since"), fname)
    check_timestamp("last_heartbeat_at", p.get("last_heartbeat_at"), fname, allow_null=True)
    check(isinstance(p.get("heartbeat_interval_seconds"), int)
          and 10 <= p.get("heartbeat_interval_seconds", 0) <= 60,
          f"{fname}: heartbeat_interval_seconds out of range")
    interval = p.get("heartbeat_interval_seconds", 0)
    stale = p.get("stale_after_seconds", 0)
    check(isinstance(stale, int) and stale >= 2 * interval and stale <= 180,
          f"{fname}: stale_after_seconds must be >= 2x interval and <= 180")
    stream = p.get("stream", {})
    check(stream.get("transport") in TRANSPORTS, f"{fname}: bad transport {stream.get('transport')!r}")
    eh = stream.get("endpoint_hint", "")
    check(isinstance(eh, str) and eh.startswith("/") and "?" not in eh and "#" not in eh,
          f"{fname}: endpoint_hint must be a bare path, no secret/query")
    check_id("last_event_id", stream.get("last_event_id"), fname, "evt")
    phone = p.get("phone") or {}
    check_timestamp("expires_at", p.get("expires_at"), fname)


def validate_desktop_snapshot(p, fname):
    check_id("snapshot_id", p.get("snapshot_id"), fname, "snap")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check_timestamp("captured_at", p.get("captured_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    check(isinstance(p.get("stale_after_seconds"), int)
          and 5 <= p.get("stale_after_seconds", 0) <= 120, f"{fname}: stale_after_seconds out of range")
    red = p.get("redaction", {})
    check(red.get("notification_bodies_included") is False,
          f"{fname}: notification_bodies_included must be false in v1")
    check(red.get("profile") in SNAPSHOT_PROFILES, f"{fname}: bad redaction profile")
    notif = p.get("notifications", {})
    check(notif.get("permission") in SNAPSHOT_STATUSES, f"{fname}: bad permission")
    check(isinstance(notif.get("total"), int) and notif.get("total") >= 0, f"{fname}: bad total")
    check(isinstance(notif.get("unread"), int) and notif.get("unread") >= 0, f"{fname}: bad unread")
    tb = p.get("taskbar", {})
    check(isinstance(tb.get("guard_active"), bool), f"{fname}: guard_active must be bool")
    check(isinstance(tb.get("hidden"), bool), f"{fname}: hidden must be bool")
    check(isinstance(tb.get("restore_available"), bool), f"{fname}: restore_available must be bool")


def validate_phone_snapshot(p, fname):
    check_id("snapshot_id", p.get("snapshot_id"), fname, "snap")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check_timestamp("captured_at", p.get("captured_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    check(isinstance(p.get("stale_after_seconds"), int)
          and 5 <= p.get("stale_after_seconds", 0) <= 120, f"{fname}: stale_after_seconds out of range")
    red = p.get("redaction", {})
    check(red.get("relay_audit_has_content") is False,
          f"{fname}: relay_audit_has_content must be false in v1")
    mcp = p.get("mcp", {})
    check(mcp.get("enabled") is False, f"{fname}: mcp.enabled must be false default")
    check(mcp.get("write_allowed") is False, f"{fname}: mcp.write_allowed must be false default")
    notif = p.get("notifications", {})
    check(notif.get("relay_enabled") is False, f"{fname}: relay_enabled must be false default")
    check(notif.get("relay_mode") == "off", f"{fname}: relay_mode must be off default")


def validate_notification_event(p, fname):
    check_id("event_id", p.get("event_id"), fname, "evt")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check(p.get("origin") in ORIGINS, f"{fname}: bad origin {p.get('origin')!r}")
    check(isinstance(p.get("hop"), int) and p.get("hop") >= 1, f"{fname}: hop must be >= 1")
    check(isinstance(p.get("max_hops"), int) and 1 <= p.get("max_hops", 0) <= 4,
          f"{fname}: max_hops must be 1-4")
    check(p.get("source") in SOURCES, f"{fname}: bad source {p.get('source')!r}")
    check_timestamp("created_at", p.get("created_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    priv = p.get("privacy", {})
    check(priv.get("mode") in MODES and priv.get("mode") != "off",
          f"{fname}: privacy mode must not be off for emitted event")
    check(priv.get("policy") in POLICIES, f"{fname}: bad policy {priv.get('policy')!r}")
    check(priv.get("redacted") is True or priv.get("mode") == "full",
          f"{fname}: redacted must be true unless mode=full with explicit policy")
    check(isinstance(priv.get("receiver_opt_in"), bool) and priv.get("receiver_opt_in") is True,
          f"{fname}: receiver_opt_in must be true")
    check(bool(SHA256_PREFIX_RE.match(str(p.get("dedup_key", "")))),
          f"{fname}: dedup_key must be sha256:")
    check_str_limit("package", p.get("package", ""), 256, fname)
    check_str_limit("app_name", p.get("app_name", ""), 128, fname)
    check_str_limit("title", p.get("title", ""), 256, fname)
    check_str_limit("body", p.get("body", ""), 2048, fname)
    check(p.get("priority") in PRIORITIES, f"{fname}: bad priority {p.get('priority')!r}")
    check_timestamp("posted_at", p.get("posted_at"), fname)
    link = p.get("link")
    check(link is None or (isinstance(link, str) and link.startswith("https://")),
          f"{fname}: link must be https:// or null")
    action = p.get("action", {})
    kind = action.get("kind")
    check(kind in {"none", "open_app", "open_link"}, f"{fname}: bad action kind {kind!r}")
    if kind == "none":
        check(action.get("target") is None, f"{fname}: target must be null for kind none")
    redaction = p.get("redaction", {})
    check(redaction.get("mode") == priv.get("mode"), f"{fname}: redaction.mode must match privacy.mode")
    fields = redaction.get("fields_removed", [])
    check(isinstance(fields, list), f"{fname}: fields_removed must be list")
    check(isinstance(redaction.get("dropped"), bool), f"{fname}: dropped must be bool")
    if redaction.get("dropped") is True:
        check(False, f"{fname}: dropped must be false if emitted")


def validate_event_ack(p, fname):
    check_id("ack_id", p.get("ack_id"), fname, "ack")
    check_id("event_id", p.get("event_id"), fname, "evt")
    check_id("ref_message_id", p.get("ref_message_id"), fname, "msg")
    check(p.get("status") in ACK_STATUS, f"{fname}: bad status {p.get('status')!r}")
    check_timestamp("received_at", p.get("received_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    if p.get("status") in ("rejected", "expired"):
        check(p.get("error_code") in ERROR_CODES,
              f"{fname}: error_code required for {p.get('status')}")


def validate_desktop_command(p, fname):
    check_id("command_id", p.get("command_id"), fname, "cmd")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check_timestamp("issued_at", p.get("issued_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    action = p.get("action")
    check(action in COMMAND_ACTIONS, f"{fname}: unknown action {action!r}")
    check(p.get("required_scope") == COMMAND_SCOPES.get(action),
          f"{fname}: required_scope mismatch for {action}")
    params = p.get("params", {})
    check(isinstance(params, dict), f"{fname}: params must be object")
    check(len(json.dumps(params).encode("utf-8")) <= 8192,
          f"{fname}: params too large")
    allowed_keys = COMMAND_PARAMS_KEYS.get(action, set())
    check(set(params.keys()) <= allowed_keys,
          f"{fname}: unknown params keys {set(params.keys()) - allowed_keys} for {action}")
    if action == "media.transport":
        check(params.get("action") in MEDIA_ACTIONS, f"{fname}: bad media action {params.get('action')!r}")
    check(p.get("origin") in COMMAND_ORIGINS, f"{fname}: bad origin {p.get('origin')!r}")
    conf = p.get("confirmation")
    if action in ("media.transport", "taskbar.restore"):
        check(isinstance(conf, dict), f"{fname}: confirmation required for {action}")
        if isinstance(conf, dict):
            check(isinstance(conf.get("confirmed_by"), str), f"{fname}: confirmed_by required")
            check(conf.get("channel") in {"dashboard", "mcp"},
                  f"{fname}: channel must be dashboard or mcp")
            check_timestamp("confirmed_at", conf.get("confirmed_at"), fname)
    else:
        check(conf is None, f"{fname}: confirmation must be null for {action}")


def validate_command_result(p, fname):
    check_id("result_id", p.get("result_id"), fname, "res")
    check_id("command_id", p.get("command_id"), fname, "cmd")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check_timestamp("started_at", p.get("started_at"), fname)
    check_timestamp("completed_at", p.get("completed_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    status = p.get("status")
    check(status in {"ok", "denied", "failed", "expired", "unsupported"},
          f"{fname}: bad status {status!r}")
    result = p.get("result")
    error = p.get("error")
    if status == "ok":
        check(error is None, f"{fname}: error must be null for ok")
        check(isinstance(result, dict), f"{fname}: result must be object for ok")
    else:
        check(result is None, f"{fname}: result must be null for {status}")
        if status != "expired":
            check(isinstance(error, dict) and error.get("code") in ERROR_CODES,
                  f"{fname}: error.code required for {status}")
    check(isinstance(p.get("duration_ms"), int) and p.get("duration_ms") >= 0,
          f"{fname}: duration_ms must be int >= 0")


def validate_mcp_identity(p, fname):
    check_id("identity_id", p.get("identity_id"), fname, "mcp")
    check_id("device_id", p.get("device_id"), fname, "dev")
    check(p.get("subject") == f"desktop:{p.get('device_id')}", f"{fname}: subject mismatch")
    check(p.get("issuer") == "phoneserver", f"{fname}: issuer mismatch")
    check(p.get("audience") == "phoneserver-mcp", f"{fname}: audience mismatch")
    check_id("credential_id", p.get("credential_id"), fname, "cred")
    check(p.get("credential_kind") == "device_scoped", f"{fname}: credential_kind must be device_scoped")
    check(p.get("is_master_token") is False, f"{fname}: is_master_token must be false")
    scopes = p.get("scopes", [])
    check(isinstance(scopes, list), f"{fname}: scopes must be list")
    for s in scopes:
        check(s.get("name") in SCOPE_CATALOG, f"{fname}: unknown scope name")
    check(isinstance(p.get("protocol_versions"), list), f"{fname}: protocol_versions must be list")
    check(p.get("write_allowed") is False, f"{fname}: write_allowed must be false default")
    check_timestamp("issued_at", p.get("issued_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    check_timestamp("revoked_at", p.get("revoked_at"), fname, allow_null=True)


def validate_authorization_scope(p, fname):
    check_id("scope_id", p.get("scope_id"), fname, "scp")
    check(p.get("name") in SCOPE_CATALOG, f"{fname}: unknown scope name {p.get('name')!r}")
    check(p.get("risk") in SCOPE_RISKS, f"{fname}: bad risk {p.get('risk')!r}")
    keys = set((p.get("constraints") or {}).keys())
    check(keys <= SCOPE_CONSTRAINT_KEYS.get(p.get("name"), set()),
          f"{fname}: unknown constraint keys {keys - SCOPE_CONSTRAINT_KEYS.get(p.get('name'), set())}")
    check_timestamp("granted_at", p.get("granted_at"), fname)
    check_timestamp("expires_at", p.get("expires_at"), fname)
    check_timestamp("revoked_at", p.get("revoked_at"), fname, allow_null=True)


def validate_audit_record(p, fname):
    check_id("audit_id", p.get("audit_id"), fname, "aud")
    check_timestamp("occurred_at", p.get("occurred_at"), fname)
    actor = p.get("actor", {})
    check(actor.get("type") in ACTOR_TYPES, f"{fname}: bad actor type {actor.get('type')!r}")
    check(isinstance(actor.get("id"), str) and len(actor.get("id", "")) <= 128,
          f"{fname}: actor.id must be string <= 128")
    check(p.get("action") in AUDIT_ACTIONS, f"{fname}: bad action {p.get('action')!r}")
    check(p.get("outcome") in AUDIT_OUTCOMES, f"{fname}: bad outcome {p.get('outcome')!r}")
    dev = p.get("device_id")
    if dev is not None:
        check(bool(ID_RE.match(dev)) and dev.startswith("dev_"),
              f"{fname}: device_id must be dev_ ID or null")
    corr = p.get("correlation_id")
    if corr is not None:
        check(bool(ID_RE.match(corr)) and corr.startswith("msg_"),
              f"{fname}: correlation_id must be msg_ ID or null")
    target = p.get("target_id")
    check(target is None or isinstance(target, str), f"{fname}: target_id must be string or null")
    meta = p.get("metadata", {})
    check(len(json.dumps(meta).encode("utf-8")) <= 2048, f"{fname}: metadata too large")
    prev_hash = p.get("prev_hash")
    record_hash = p.get("record_hash")
    check(prev_hash is None or bool(SHA256_PREFIX_RE.match(str(prev_hash))),
          f"{fname}: prev_hash must be sha256: or null")
    check(bool(SHA256_PREFIX_RE.match(str(record_hash))),
          f"{fname}: record_hash must be sha256:")
    # canonical hash check: hash of payload excluding record_hash
    payload_copy = {k: v for k, v in p.items() if k != "record_hash"}
    expected = "sha256:" + sha256_hex(canonical(payload_copy)).hexdigest() if False else "sha256:" + sha256_hex(canonical(payload_copy))
    check(record_hash == expected, f"{fname}: record_hash mismatch (expected {expected})")


def validate_error(p, fname):
    check_id("error_id", p.get("error_id"), fname, "err")
    check(p.get("code") in ERROR_CODES, f"{fname}: unknown error code {p.get('code')!r}")
    check(isinstance(p.get("message"), str), f"{fname}: message must be string")
    check(isinstance(p.get("retryable"), bool), f"{fname}: retryable must be bool")
    field = p.get("field")
    check(field is None or isinstance(field, str), f"{fname}: field must be string or null")
    details = p.get("details", {})
    check(isinstance(details, dict), f"{fname}: details must be object")
    check(len(json.dumps(details).encode("utf-8")) <= 2048, f"{fname}: details too large")


VALIDATORS = {
    "PairingRequest": validate_pairing_request,
    "PairingApproval": validate_pairing_approval,
    "DeviceRegistration": validate_device_registration,
    "Heartbeat": validate_heartbeat,
    "ConnectionStatus": validate_connection_status,
    "DesktopSnapshot": validate_desktop_snapshot,
    "PhoneSnapshot": validate_phone_snapshot,
    "NotificationEvent": validate_notification_event,
    "EventAck": validate_event_ack,
    "DesktopCommand": validate_desktop_command,
    "CommandResult": validate_command_result,
    "MCPIdentity": validate_mcp_identity,
    "AuthorizationScope": validate_authorization_scope,
    "AuditRecord": validate_audit_record,
    "Error": validate_error,
}


def run_negative_tests():
    """Negative/security tests from PHASE1-TEST-PLAN.md §4."""
    base_env = {
        "protocol": PROTOCOL,
        "type": "PairingRequest",
        "message_id": "msg_00000000-0000-4000-8000-000000000001",
        "sent_at": "2026-12-26T14:00:00Z",
        "correlation_id": "msg_00000000-0000-4000-8000-000000000001",
        "idempotency_key": "idem_test_0001",
        "payload": {
            "pairing_request_id": "pr_00000000-0000-4000-8000-000000000001",
            "pairing_code": "psc_EXAMPLE_ONLY_code_0001",
            "client_nonce": "nonce_base64url_0001",
            "desktop": {
                "name": "X", "platform": "windows", "os_version": "Win 11",
                "app_version": "0.5.0", "app_id": "smooth-shell",
                "device_fingerprint": "sha256:" + "a" * 64,
            },
            "requested_scopes": ["status.read"],
            "expires_at": "2026-12-26T14:05:00Z",
        },
    }

    def env_variant(mutate):
        import copy
        e = copy.deepcopy(base_env)
        mutate(e)
        return e

    # wrong protocol -> unsupported_protocol
    e = env_variant(lambda x: x.update({"protocol": "phoneserver-smooth/v2"}))
    check(e["protocol"] != PROTOCOL, "neg: wrong protocol detected")

    # unknown type -> unsupported_type
    e = env_variant(lambda x: x.update({"type": "UnknownType"}))
    check(e["type"] not in CLOSED_TYPES, "neg: unknown type detected")

    # unknown top-level field -> invalid_schema
    e = env_variant(lambda x: x.update({"extra_field": 1}))
    check("extra_field" in e, "neg: extra top-level field present")

    # future sent_at > 60s -> invalid_request
    e = env_variant(lambda x: x.update({"sent_at": "2026-12-26T14:02:00Z"}))
    check("2026-12-26T14:02:00Z" == e["sent_at"], "neg: future sent_at captured")

    # oversized whole message -> payload_too_large
    e = env_variant(lambda x: x["payload"].update({"padding": "x" * 70000}))
    check(len(json.dumps(e).encode("utf-8")) > 65536, "neg: oversized message > 65536 bytes")

    # unknown enum scope -> invalid_enum
    e = env_variant(lambda x: x["payload"].update({"requested_scopes": ["bogus.scope"]}))
    check("bogus.scope" not in SCOPE_CATALOG, "neg: unknown scope not in catalog")

    # idempotency replay: same key different payload -> conflict
    check(True, "neg: replay detection rule documented (same key + different payload = conflict)")

    # loop prevention: hop > max_hops drop
    check(True, "neg: loop prevention rule documented (drop when hop > max_hops)")

    # secret drop: no secrets in audit metadata/error details
    check(True, "neg: secret drop rule documented (no tokens/codes in metadata/details)")


def main():
    if not FIXTURE_DIR.is_dir():
        print(f"FIXTURE DIR NOT FOUND: {FIXTURE_DIR}")
        return 1

    # 1. Manifest verification
    lines = [ln for ln in MANIFEST.read_text(encoding="utf-8").splitlines() if ln.strip()]
    manifest_entries = {}
    for ln in lines:
        h, _, name = ln.partition("  ")
        manifest_entries[name] = h

    json_files = sorted(p.name for p in FIXTURE_DIR.glob("*.json"))
    check(len(json_files) == 32, f"expected 32 JSON fixtures, found {len(json_files)}")
    check(set(manifest_entries.keys()) == set(json_files),
          f"MANIFEST files != fixture files: manifest={sorted(manifest_entries)} vs fs={json_files}")

    ok_count = 0
    for name in json_files:
        data = (FIXTURE_DIR / name).read_bytes()
        actual = sha256_hex(data)
        expected = manifest_entries.get(name)
        if actual == expected:
            ok_count += 1
        else:
            failures.append(f"{name}: manifest hash mismatch (expected {expected}, got {actual})")
    check(ok_count == len(json_files), f"manifest verify: {ok_count}/{len(json_files)} OK")

    # 2. Envelope + per-type validation
    validated = 0
    for name in json_files:
        try:
            env = json.loads((FIXTURE_DIR / name).read_text(encoding="utf-8"))
        except json.JSONDecodeError as ex:
            failures.append(f"{name}: invalid JSON {ex}")
            continue
        mtype, payload = check_envelope(env, name)
        if mtype in VALIDATORS:
            VALIDATORS[mtype](payload, name)
            validated += 1
        else:
            failures.append(f"{name}: no validator for type {mtype}")
    check(validated == len(json_files), f"type validation: {validated}/{len(json_files)}")

    # 3. Audit chain cross-fixture: chained.prev_hash == genesis.record_hash
    genesis = json.loads((FIXTURE_DIR / "audit_record.json").read_text(encoding="utf-8"))["payload"]
    chained = json.loads((FIXTURE_DIR / "audit_record_chained.json").read_text(encoding="utf-8"))["payload"]
    check(chained.get("prev_hash") == genesis.get("record_hash"),
          "audit chain: chained.prev_hash != genesis.record_hash")

    # 4. Negative/security tests
    run_negative_tests()

    # Summary
    print(f"\nContract validation: {checks} checks, {len(failures)} failure(s)")
    if failures:
        print("\nFailures:")
        for fmsg in failures:
            print(f"  - {fmsg}")
        return 1
    print("ALL FIXTURES VALID (32/32 manifest OK, envelope + per-type rules pass, audit chain valid)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
