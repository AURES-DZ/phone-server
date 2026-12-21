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


---

## Feasibility confirmation on current HEAD (REQ-20261219-013, tsk_d73f1689)

The llama.cpp runtime is shipped as optional release assets (`llama-runtime-arm64-v8a.tar.gz`
and `llama-runtime-x86_64.tar.gz`, v1.0.53+; installed on first use by `LlamaRuntime` into the
app-private runtime directory). It is a **text GGUF runtime** (OpenAI-compatible `/v1` on
127.0.0.1:8091) and is the right home for the command-execution model. It does **not** run
vision, face or audio models on its own; those need separate on-device packs (below) and are
not bundled in the APK.

### Picks (lightest viable first)

| Role | Pick | Why / budget |
|---|---|---|
| Command-execution LLM (fast fallback, low-RAM phones) | **Qwen2.5 0.5B Instruct Q4_K_M** (491 MB weights in `AiCore.CATALOG`) | Short tool-call-shaped prompts and summaries; ~1.0 GB live RAM at 4k context (weights ×1.3 + 400 MB runtime); usable on 4 GB phones while other services run |
| Command-execution LLM (recommended default) | **Qwen2.5 1.5B Instruct Q4_K_M** (1.12 GB) or **Gemma 3 1B** (0.81 GB) | Better instruction/tool-call reliability and multilingual (Arabic); ~1.8 GB / ~1.35 GB live RAM; `AiCore.advise()` recommends these on 8+ GB phones when measured ≥5 tok/s |
| Newest small general model (already catalogued) | **Gemma 4 E2B QAT q4_0** (3.35 GB file, ~1.45 GB active weights) | Newest Gemma small model, multilingual; ~2.2 GB live RAM; file is large for 64 GB phones, so it is a choice not the default. Text-only through the shipped llama runtime; image/face/call analysis still uses dedicated tiny packs |
| Face detection | **MediaPipe Face Detector** (~260 KB w8a8) | 256×256 input; <100 ms/frame target; on-device only, embeddings never stored for detection |
| Face recognition | **MobileFaceNet** (~1 MB embedding model) | Enrollment explicit consent; cosine match on-device; manager with one-tap wipe |
| Image/object analysis | **EfficientDet-Lite0** or **NanoDet-Plus** (~4–6 MB) | Apache-2.0 class; avoid AGPL YOLOv8n/YOLO11n unless license decision recorded |
| Call/voice activity | **Silero VAD** (~2 MB) | Gates ASR compute; call-segment detection without uploading audio |
| Call speech-to-text | **whisper.cpp tiny (39M int8)** (~75 MB) | MIT; ~1.5–2× realtime on flagship; Arabic quality needs device evaluation before claiming accuracy |

### Resource budget (design envelope, not a benchmark)

| Pack | Download | Live RAM (est.) | Notes |
|---|---|---|---|
| llama runtime (arm64-v8a) | ~20 MB archive | ~60–120 MB process overhead | already attached to releases |
| Qwen2.5 0.5B Q4_K_M | 491 MB model | ~1.0 GB with 4k context | lightest command model; pin to `local/ai-llama` in the provider matrix |
| Qwen2.5 1.5B Q4_K_M | 1.12 GB model | ~1.8 GB | recommended where RAM ≥6–8 GB and speed ≥5 tok/s |
| Gemma 3 1B Q4_K_M | 0.81 GB model | ~1.35 GB | multilingual alternative |
| Gemma 4 E2B QAT q4_0 | 3.35 GB model | ~2.2 GB | newest small general model; optional |
| Vision/face packs (MediaPipe + MobileFaceNet + EfficientDet/NanoDet) | <10 MB total | ~150–300 MB | optional downloads, verified by SHA-256, per-pack enable/delete |
| Silero VAD + whisper.cpp tiny | ~77 MB | ~200–400 MB during a call clip | local transcript store; redacted from logs/exports |

**Feasibility verdict:** command execution is feasible today on the shipped llama runtime with
the existing 0.5B/1.5B catalog entries and the `AiCore.advise()` RAM/space/speed gates. Image,
face and call analysis are feasible as opt-in tiny model packs under ~100 MB download and
<400 MB transient RAM, but are not shipped and need a device benchmark before any accuracy or
latency claim (CI and emulator results are simulations only). Default is local-first: cloud
providers stay opt-in, and call audio/face embeddings never leave the device without explicit
consent; redaction fixtures guard exports/logs. Activation stays phased per the plan above;
nothing in this confirmation changes the current APK size or adds a model dependency.
