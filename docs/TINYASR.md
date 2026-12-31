# TinyASR local speech recognition (REQ-20261230-005) — design & honest status

## Goal
Add TinyASR (dkaraush/tinyasr, Apache-2.0) to Phone Server so the user can speak locally
(Arabic `ar` + English `en` + French `fr`) and have the text routed to the existing task
execution engine — without interrupting tasks already running.

## What T1 ships (this slice)
A pure, Android-free model-pack core (`app/src/main/java/dev/phoneserver/TinyAsrCore.kt` +
`TinyAsrCoreTest.kt`, 12 JVM tests):

- Three optional packs: `tinyasr-ar` (~29.8 MiB), `tinyasr-en`, `tinyasr-fr`, default-off,
  not embedded in the APK.
- Apache-2.0 license shown before any install (`LICENSE`, `commercialUse = true`).
- Pinned SHA-256 per pack (placeholders pending verification against a real
  `dkaraush/tinyasr` release asset). `verifySha256()` rejects placeholder hashes, bad hex,
  and mismatches — a pack is never activated on a failed/placeholder hash.
- `install()` requires verification, rejects unknown packs, and prevents loading two
  tinyasr packs at once ("engine-busy"). `remove()` refuses when a job still uses the pack.
- `Transcribe` result shape (text, language, durationSec, model) — no audio is processed
  here; the adapter/wrapper is a later slice.

i18n keys `tinyasr.*` added to en/ar/pt-BR (dashboard-i18n.js); `tests/i18n.test.cjs` passes
(10/10).

## What is NOT in T1 (documented honestly)
- **Rust/NDK binding:** `libtinyasr.so` for `aarch64-linux-android` via cargo-ndk is documented
  but NOT built or linked. No JNI/Kotlin wrapper, no `VoiceGateway.kt` wiring yet.
- **Real model download / SHA-256 verification on device:** hashes are placeholders until
  verified against an actual release asset. Marked NOT VERIFIED.
- **Real transcription / audio pipeline:** WAV/PCM 16 kHz mono target, but no audio input,
  VAD, or transcription runs here. NOT VERIFIED on device.
- **Dashboard install UI, `/api/ai/voice/transcribe`, OpenCode task routing:** later slices
  (T2/T3). No voice button, no API, no real-phone check.
- **Telegram Bot long-polling (optional T4):** not attempted.
- **Build+Visual on my-main for this tip:** pending (this commit pushed, CI run queued).

## Honest limitations (per owner REQ)
- Models are optional packs downloaded after SHA-256 verification; nothing is installed
  silently and no model ships in the APK.
- Audio stays on the device by design; no cloud upload. Microphone permission is gated by
  the existing Android permission model when the UI slice lands.
- No claim of device/browser/real-client verification unless actually run on device.

## Acceptance traceability
| REQ item | T1 status |
|---|---|
| Model pack + license + SHA-256 | Implemented + unit-tested |
| Arabic/English/French separate packs | Implemented |
| tinylid language detect or manual selection | Not wired (manual language via pack id) |
| Not embedded in APK, downloaded on first use | Designed; downloader not implemented |
| JVM/Node tests | 12 JVM tests pass |
| ROADMAP/NOTES/status registered | This change |
| Real-phone/model download verified | NOT VERIFIED |
