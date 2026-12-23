# Voice AI Studio — integration plan (REQ-20261222-036)

Source directive: the owner's Voice AI Studio specification (saved in GAPGS at
`docs/governance/requests/REQ-20261222-036-voice-ai-studio-spec.md`). Programme
tasks: `VOICEAI-R0` … `VOICEAI-R6`.

## Honest baseline

Nothing of the Voice AI Studio is implemented yet. This document is Phase 0:
architecture, boundaries, licensing gate and roadmap. No engine is bundled and no
UI exists; nothing here may be reported as a shipped capability.

## Architecture

The studio is a **separate service**, not code inside the main Phone Server process:

```
Phone Server (auth, dashboard, files, notifications, MCP)
  └── Voice AI Gateway        REST + WebSocket + job manager + permissions
       ├── Engine registry    TTS / ASR / cloning / diarization / dubbing adapters
       ├── Model manager      download, checksum, license, install/remove/rollback
       ├── Resource governor  RAM/CPU/GPU/storage/thermal limits, lazy load, unload
       ├── Job manager        persistent queue, progress, cancel, retry, checkpoint
       ├── Audio pipeline     ffmpeg-style processing (capture, convert, mix)
       └── Storage adapter    encrypted voice profiles, retention, secure delete
```

Each engine runs in its own process behind a documented adapter, so a crash or a
memory spike never takes Phone Server down. Heavy work is asynchronous and survives
a restart through the job queue.

## Licensing gate (blocks any code embedding)

- **VoiceStudio is AGPL-3.0. Phone Server is GPL-3.0.** Combining them has
  consequences for the combined work and for network use, so no VoiceStudio code,
  plugin or model is copied into this repository until a legal review is recorded
  in an ADR.
- Default path under review: run VoiceStudio **unmodified as a sidecar** and talk to
  it through its documented API. Even that arrangement needs the review, because the
  AGPL network clause can apply to the sidecar itself.
- Model weights and tokenizers have their own licenses, often non-commercial.
  The Model Manager must show each model's license and commercial-use flag, and a
  model may only be offered after that is verified.
- Phone Server's own GPL-3.0 obligations stay intact.

## Android reality

Phone Server runs inside Android/proot. Desktop Python/PyTorch engines are not
assumed to work there. Engines are evaluated per architecture (ARM64) and per
runtime (LiteRT/ONNX/native), and a capability is advertised only after it runs on
the phone with evidence. The phone can also drive a remote worker over an
authenticated network, but that is optional and never required.

## Hardware-aware execution

Detect RAM, CPU cores/architecture, GPU availability and memory, storage, thermal
state and current load before downloading or starting anything. Profiles: Ultra
Lightweight, Balanced, Quality, High Performance, Custom. Large models are never
downloaded automatically without a storage and compatibility check.

## Phases

| Phase | Deliverable | Gate |
|---|---|---|
| R0 | Reuse audit, ADR + licensing review, roadmap, resource plan | reviewed ADR, no code bundled |
| R1 | Gateway, persistent jobs, model manager, hardware detection, governor | unit/integration tests, service lifecycle |
| R2 | Lightweight TTS + ASR on verified engines | offline synthesis and transcription evidence |
| R3 | Consent-gated cloning/design + Audiobook Studio | authorization checks, resumable batch |
| R4 | Video dubbing pipeline | timing/mix evidence on a real clip |
| R5 | MCP tools, APIs, automation, premium Studio UI | permission tests, Playwright EN/AR/PT |
| R6 | Security, compatibility, performance, docs, release | full suite + no regression |

## Mandatory constraints

- No regression of existing Phone Server services; the governor enforces limits.
- Local-first: no automatic upload of recordings or voices; no mandatory paid API.
- Lazy loading and explicit unload after jobs; resources released.
- Consent records for every cloned voice; synthetic-content marking where supported.
- Independent permissions and audit for recordings and voice profiles.
- Every claim backed by an implementation and a test, never by a UI mock.
