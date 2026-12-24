# Immich ML opt-in — feasibility audit (REQ-20261223-089)

Owner ask (P2): Immich face/object recognition as an explicit OPT-IN (currently
off: too heavy). Default must stay OFF. This is the feasibility audit; no catalog
change ships in this batch.

## Verified current state (`app/src/main/assets/apps.json`, id `immich`)

- Services: `postgres` (vectorchord image), `valkey` (apk `valkey-server`),
  `server` (`ghcr.io/immich-app/immich-server:v3.2.4`, port 2283).
- Server env already carries `IMMICH_MACHINE_LEARNING_ENABLED: "false"` — the
  off state is explicit, not accidental.
- Edition `full`, size ≈1.6 GB, arches arm64/amd64, update driver `oci`.
- Description (EN+AR) already says recognition is off because it is too heavy
  for phones. That stays true by default.

## What enabling ML actually requires upstream

Immich runs ML as a **separate service** (`immich-machine-learning`, same release
train as the server — here the v3.2.4 line) that the server talks to over HTTP;
the server env flag alone does nothing without that service. On this phone that
means: one more OCI image to pull/store under proot, CPU inference (no GPU path
in proot), and the server restarted with ML enabled + its URL configured.

## Feasibility verdict

- **Technically possible, heavy by construction.** ML inference on a phone CPU
  under proot will be slow and warm; face/object jobs compete with backup sync.
  Idle/running CPU+RAM from a real device is NOT MEASURED here — must be measured
  before any default-adjacent behaviour, and recorded honestly.
- **Catalog gap (the real blocker):** `apps.json` services are unconditional.
  There is no per-install optional-service mechanism, so "toggle adds the ML
  service" needs either (a) a new optional-services schema (with `oci` update
  handling + catalog tests), or (b) a separate `immich-ml` companion entry the
  user installs explicitly and the server env flips to point at it. (b) is the
  smaller, honest slice: no schema invention, uninstall removes the service,
  and the main Immich entry stays exactly as today when ML is off.

## Proposed implementation (next slice, not this batch)

1. New `immich-ml` catalog entry (same version line as the server, pinned image,
   `oci` update driver) + a Settings toggle in the Immich card:
   "Face/object recognition" — off by default, warning text (CPU/RAM/battery/
   heat, slow on phones), requires the ml entry installed.
2. Toggle on → server env `IMMICH_MACHINE_LEARNING_ENABLED=true` + ML URL,
   server restart via existing module restart; toggle off → env back to
   `false`, restart, ML entry untouched (clean disable restores today's default).
3. Guards: charging/idle recommendation text; one ML job at a time is upstream
   behaviour, concurrency cap if the server exposes it — verify at build time.
4. Tests: catalog schema (apps-update), mock settings round-trip, i18n parity;
   device measurement (idle CPU/RAM of the ml service) recorded or NOT VERIFIED.

Until that slice lands, recognition stays off and the description keeps saying so.
