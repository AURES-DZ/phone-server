# Cluster rebuild — plan (requested 11 December 2026)

The maintainer asked to rebuild the cluster for **real HA, failover, keepalive and moved DNS**. The
cluster already has a beat, per-app lease/term/fencing, a witness mode, a replication engine
(content-addressed chunks, delta, retention, encryption) and a stable HA endpoint. What is missing
is the part that makes failover *automatic and safe*, and the DNS move when the owner changes.

## Keepalive

- A member-to-member heartbeat on a fixed, bounded interval (`POST /cluster/heartbeat` already
  exchanges lease terms); add a keepalive that also carries liveness, version and the sync cursor.
- Liveness comes from the last heartbeat/status timestamp, never from a single failed probe. The
  fail-after window stays configurable (15–300 s) on the cluster page.
- A local watchdog that starts the follower pull loop, and stops it the moment a phone is alone or
  the cluster is gone.

## Real HA and failover

- Per-app lease/term/fencing (already in `HaLeaseCore`/`Ha`); quorum of healthy members before any
  promotion; explicit witness mode (3 nodes automatic, 2 nodes manual or witness).
- Automatic follower **pull loop** and owner **push** (today the pull is on demand and there is a
  single global `lastSync`): one owned app per interval, per-app cursor, resume after a torn write.
- Failover sequence: detect liveness loss → quorum check → quiesce the source (if reachable) →
  final delta → verify hashes → move the term forward → promote the target → tell every member. A
  returning primary only gets an app back once it reports the current term.
- A rollback window and measured RTO/RPO, shown on the cluster page.

## Moved DNS

- On an owner change, republish the app's name through AdGuard/mDNS with a short TTL and update the
  reverse proxy so clients return to the new primary without a manual step.
- The stable endpoint (`ha-<app>.<cluster>.home.arpa`) is already issued by `HaEndpointCore`; wire
  its publication to the lease change, and add the dashboard **reconnect** action.

## Guardrails

- Pure logic stays in `*Core.kt` with JVM tests; the cluster page and the mock gain the new fields.
- Never claim automatic failover when a majority is missing: the page already warns, and the warning
  must follow the new keepalive state.
