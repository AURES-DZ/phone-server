# On-device lightweight AI — vision, face, speech (proposed, INS-20261219-013)

Status: SPEC ONLY (integration later, per owner). Current AI surface audited 2026-12-19:
`AiProviders.kt` is a cloud abstraction (OpenAI/Gemini/OpenRouter/custom endpoints,
chat + tool calls, apiKey per provider). No on-device models exist today: no
TFLite/MediaPipe/ML Kit/ONNX/Whisper/YOLO dependency in build files (grep-verified).

## Candidate ultra-light models (researched 2026-12-19, official/model-card sources)
| Capability | Candidate | Size | License | Notes |
|---|---|---|---|---|
| Face detection | MediaPipe Face Detector (full-range) | ~260 KB (w8a8), 135K params | Apache-2.0 | Qualcomm HuggingFace card; 256x256 input |
| Face detection (alt) | Qualcomm Lightweight Face Detection | 965 KB (w8a8) / 3.37 MB fp | Apache-2.0 (model card) | 480x640 real-time |
| Face recognition | MobileFaceNet (embedding) | ~1 MB class | Apache-2.0 (typical releases; verify per checkpoint) | Embeddings on-device only; cosine match |
| Image analysis (objects) | NanoDet-Plus / EfficientDet-Lite0 (TFLite) | ~4-6 MB class | Apache-2.0 | Preferred over YOLOv8n/YOLO11n (AGPL-3.0 — copyleft risk for distribution; needs explicit license decision if chosen) |
| Speech/call ASR | whisper.cpp tiny (39M) | ~75 MB | MIT | ~1.5-2x realtime on flagship; Arabic accuracy limited — evaluate on device, escalate to base only inside budget |
| Speech activity | Silero VAD | ~2 MB | MIT | Gate ASR compute; call-segment detection |

Sizes are vendor/model-card figures (estimates until benchmarked on the target device).

## Integration design (when activated)
- New `OnDeviceAiProvider` implementing the existing AiProvider surface +
  capability registry (vision/face/speech) so Android/Web/MCP share one contract.
- Models ship as OPTIONAL downloadable packs (not bundled): download -> SHA256 verify ->
  enable -> delete/rollback per pack. APK size unchanged by default.
- Privacy hard rules: face embeddings and call audio never leave the device by default;
  enrollment requires explicit user consent with a visible enrolled-faces manager and
  one-tap wipe; transcripts stored locally, redacted in exports/logs/screenshots.
- Budgets (acceptance): face detect <100ms/frame on device class; ASR <2x realtime for
  60s call clip; memory per model recorded; thermal-safe throttling (pause when hot).
- Verification: device-only evidence (MCP get_status + on-device test runs); emulator
  results labelled simulation, never device proof.

## Phased adoption
1. Audit AiProviders surface + capability registry design (this spec).
2. Face detection (MediaPipe) behind provider flag + screenshot-free unit tests (JVM) + device check.
3. Face enrollment/matching (MobileFaceNet) with consent UX + wipe.
4. Image analysis model-pack (NanoDet/EfficientDet-Lite; license decision recorded).
5. Call pipeline: Silero VAD -> whisper-tiny pack -> local transcript store.
Each phase: regression tests, roadmap ticks with evidence, rollback = disable pack.
