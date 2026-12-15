# Bottleneck Report Aggregator — schema v1 (adopted standard, 2026-12-15)

Central bottleneck-report aggregation on Phone Server: lightweight reporters
inside each project/tool send **metadata only** to a central aggregator on
the phone, which deduplicates by fingerprint, aggregates indicators, and
delivers summaries (never raw streams) to monitoring. Monitoring auto-triages
and refers to the owning session; fixes still go through each project's own
gates — no auto-merge or deploy from a report alone. This standard is
inherited automatically by any future project (embed it in the project
charter and its phase-zero criteria).

## Existing building blocks (no parallel system)

- `AuditCore` + Merkle-chained audit log + SSE live stream: the aggregator's
  alerts and lifecycle decisions append to the same audit chain.
- `MetricsCore` / `GET /api/metrics` (Prometheus RED, cardinality-capped):
  aggregator counters export through the same exposition, same label budget.
- `ModuleReadinessCore`: per-module readiness/redaction patterns reused for
  reporter admission checks (a reporter whose tool is not ready is refused).
- Mosquitto MQTT module already ships in the catalog (broker for local
  smart-home traffic) — a candidate transport, evaluated below.
- Cluster presence (mDNS discovery + HA lease/heartbeat): reporter identity
  and revocation ride the same trust stack as the trusted MCP gateway.

## Report schema v1 (allowlist — anything else is rejected)

```json
{
  "v": 1,
  "toolId": "sanad-core",
  "projectId": "sanad",
  "sessionId": "ses_...",
  "taskType": "build|test|deploy|runtime|sync|other",
  "startedAt": "2026-12-15T10:00:00Z",
  "durationMs": 1234,
  "outcome": "ok|fail|timeout",
  "errorCode": "E_CONN_RESET",
  "errorSignature": "conn-reset-after-304",
  "queueDepth": 7,
  "version": "1.4.2",
  "seq": 1042
}
```

Rules: metadata only — no file contents, no secrets, no user data, no free
text fields. Unknown/out-of-allowlist fields, oversized payloads (> 4 KB),
or secret-shaped strings (existing redactor patterns) are rejected loudly
and audit-counted. `seq` is a per-tool monotonic counter for ordering and
replay detection on the transport channel.

### Client-facing table (v1, literal — for WASL REP-3 / Sanad §21 alignment)

Confirmed against `TelemetryCore` + the `telemetry_report` MCP schema,
15 December 2026. Reporters MUST send exactly these fields; anything else
is rejected with the named reason (also returned to the caller).

| Field | Required | Type / constraints | Rejection reasons |
|---|---|---|---|
| `v` | yes | number, must be `1` | `missing:v`, `version:v` |
| `toolId` | yes | string slug `^[A-Za-z0-9._-]{1,64}$` | `missing:toolId`, `length:toolId`, `slug:toolId`, `secret-shaped:toolId` |
| `projectId` | no | string slug, ≤64 (same pattern) | `length:projectId`, `slug:projectId` |
| `sessionId` | no | string ≤64 | `length:sessionId` |
| `taskType` | yes | **fixed enum**: `build` \| `test` \| `deploy` \| `runtime` \| `sync` \| `other` | `missing:taskType`, `taskType:<value>` |
| `startedAt` | yes | epoch ms number **or** ISO-8601 string; ≥0; future skew ≤ **300000 ms** vs server receive time | `missing:startedAt`, `bad-startedAt`, `type:startedAt`, `range:startedAt`, `skew:startedAt-future` |
| `durationMs` | yes | integer 0..86400000 (24 h) | `missing:durationMs`, `type:durationMs`, `range:durationMs` |
| `outcome` | yes | **fixed enum**: `ok` \| `fail` \| `timeout` | `missing:outcome`, `outcome:<value>` |
| `errorCode` | no | client-owned vocabulary, slug `^[A-Za-z0-9._-]{1,64}$`; part of the fingerprint verbatim | `length:errorCode`, `slug:errorCode` |
| `errorSignature` | no | string ≤128, single-line, no payloads/secrets | `length:errorSignature`, `shape:errorSignature`, `secret-shaped:errorSignature` |
| `queueDepth` | no (default 0) | integer 0..1000000 | `type:queueDepth`, `range:queueDepth` |
| `version` | no (default `""`) | string ≤32; fingerprint uses its `major.minor` window | `length:version` |
| `seq` | yes | integer ≥0, per-tool monotonic; `seq` ≤ last seen ⇒ duplicate/stale | `missing:seq`, `type:seq`, `range:seq` (ingest: `stale-or-duplicate-seq`, `duplicate`) |

Constants clients can rely on:

- **Payload cap:** serialized report ≤ **4096** chars at ingest
  (`payload-too-large`); per-field maxima above bound real payloads well
  under that. Unknown fields: `unknown-field:<name>`. Secret-shaped
  strings (`password|secret|bearer|api[_-]?key|sk-`, case-insensitive) in
  any string field: `secret-shaped:<field>`.
- **Aggregation windows:** 1-minute buckets keyed by `startedAt` minute;
  threshold/alert windows are **10 minutes** (see thresholds below);
  alert cooldown **30 minutes** per fingerprint.
- **Retention:** raw reports 24 h, minute buckets 7 days, summaries
  30 days; dedup keys capped at **50000** (oldest evicted); duration
  samples capped at **500 per bucket** (count/rate unaffected).
- **Rate:** no hard requests-per-second cap in v1. Floods collapse by
  design: identical `(fingerprint, toolId, seq)` is a duplicate, stale
  `seq` is dropped, and 1000 duplicates aggregate to one summary/alert.
  A disabled tool ingests nothing (`tool-disabled`).
- **Clock skew:** reporters SHOULD keep clocks within ±5 minutes.
  `startedAt` more than 300000 ms in the future is refused
  (`skew:startedAt-future`); past timestamps are accepted and bucketed by
  their own minute (they age out under the retention caps above).
- **Response:** `{accepted, duplicate, reason, fingerprint, criticalNow,
  alertEmitted}` — `reason` is null exactly when the report was taken in
  as new; duplicates return `duplicate: true` with the fingerprint.

## Fingerprint, dedup and aggregation windows

- Fingerprint = SHA-256(`toolId | taskType | errorCode | errorSignature | versionWindow`),
  where `versionWindow` is the reporter's `major.minor` version. Identical
  fingerprints are one bottleneck, however many reporters send it.
- Windows: 1-minute buckets (counts, failure rate, duration histogram
  p50/p95/max, queue-depth max) retained 7 days; raw events retained 24 h
  (capped 50k rows, oldest dropped first under disk pressure); summaries
  retained 30 days.
- Thresholds (v1 defaults, configurable per fingerprint class):
  a fingerprint becomes **critical** when failures >= 20 in one 10-minute
  window AND failure rate >= 25%, OR p95 duration >= 2000 ms with >= 20
  samples, OR queue depth >= 100 in any minute. It becomes **closed-candidate**
  after two consecutive 10-minute windows below every threshold.

## Transport choice (v1 recommendation)

| Channel | Security | Cost | Verdict |
|---|---|---|---|
| Trusted MCP gateway (phone CA certs, MDX item) | Per-tool mTLS identity, instant revoke, existing audit | No new listener; rides the gateway being built | **Primary v1** — reporter identity = certificate identity, ACL/revocation free |
| Mosquitto (existing module) | Broker ACLs + TLS possible, but a second trust stack and retained-message replay risks | Broker already present; tiny messages | Optional local-LAN profile later; never the default path |
| Dedicated light signed endpoint | New listener surface to harden and patch | Small but new attack surface | Deferred; only if MCP-gateway ingestion proves too coarse |

Ingest rides the MCP gateway as a `telemetry_report` tool call from the
reporter's certificate identity; the aggregator never accepts anonymous or
bearer-only reports on this profile.

## Storage, permission and lifecycle

- Local SQLite store on the phone (app-private), bounded retention above;
  disk-guard drops oldest minute buckets first and never summaries < 30 d.
- Per-tool permission: a reporter needs an issued gateway certificate whose
  profile allows `telemetry` (L0 analyze level suffices); a per-tool kill
  switch stops ingestion from that tool instantly; revoked certificates are
  refused and audited. A disabled tool sends nothing (client-side switch in
  the reporter library, mirrored server-side).
- Lifecycle: `received -> deduped -> aggregated -> summarized/filtered ->
  delivered to monitoring -> referred to owner session -> verified-closed`
  (closure = fingerprint below threshold for two consecutive windows,
  confirmed by the owner session; reopening is automatic on recurrence).
- Monitoring delivery: `GET /api/telemetry/fingerprints?status=open`,
  `GET /api/telemetry/fingerprint/<id>` (counts, p95, failure rate, trend,
  first/last seen, sample error codes), and `GET /api/telemetry/alerts?since=…`
  for the no-model monitor wait script. Anti-flood: at most one alert per
  fingerprint per 30 minutes, plus an hourly digest; critical summaries wake
  monitoring immediately, informational ones ride the digest.

## Resource budget and acceptance (measured on device)

- Steady-state ingest cost: < 1% CPU idle, < 30 MB RAM attributable,
  measured by a 24 h soak on the phone (`dumpsys meminfo` + battery stats)
  before the item can flip.
- Flood test: 1000 duplicate reports (same fingerprint) in the mock harness
  collapse to exactly one summary and one alert.
- A disabled tool emits nothing (client switch test); a revoked tool's
  reports are refused and audited (server test); secret-shaped payload
  fields are rejected (schema test).
- Closure test in mock: fingerprint drops below threshold for two windows
  -> closed-candidate -> owner confirms -> closed; recurrence reopens.

## Inheritance

New projects adopt this standard verbatim: ship the reporter library with a
per-tool on/off switch (default on for metadata-only reporting), emit the
v1 schema through the phone gateway certificate issued for that project,
and never send contents or secrets. Deviations are documented exceptions
with reasons in the owning project only; the fingerprint, windows,
thresholds and summary API stay as defined here unless this document is
versioned (v2) through the monitoring consultation.
