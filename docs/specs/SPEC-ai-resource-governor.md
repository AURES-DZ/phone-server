# SPEC: AI Model Resource Governor (REQ-20261231-XXX)

**Target release:** 1.2.x (spec-first, after on-device AI items)
**Status:** DRAFT — awaiting human approval before Phase 3 planning

---

## 1. Problem Statement

Users need explicit, granular control over on-device AI model resource consumption. Currently, models (Gemma, Qwen, Llama.cpp CPU/GPU) can consume unbounded CPU, RAM, and battery with no user-facing governor. The Phone Server dashboard shows model status but lacks:
- A clear **on/off master toggle** for the entire AI subsystem
- A **resource consumption ratio slider** (CPU %, RAM limit, max concurrent tokens, battery profile)
- **Per-model limits** with hard enforcement
- **Real-time telemetry** (tokens/s, CPU%, RAM, battery drain) in the AI card

---

## 2. Scope

### In Scope
- Dashboard AI card: toggle + slider + per-model limits + live telemetry
- `ServerPowerCore` / `ServerPower` integration: wake locks, CPU affinity, memory cgroups (where available)
- Governor core: `AiResourceGovernorCore` (pure Kotlin, zero Android imports) + JVM tests
- API: `GET /api/ai/governor/status`, `POST /api/ai/governor/settings`, `POST /api/ai/governor/toggle`
- MCP tools: `ai_governor_status` (read), `ai_governor_configure` (write+audited)
- EN/AR/PT-BR i18n for all user-facing strings
- Node + JVM tests for governor logic
- Device check: real model run on phone with governor active, telemetry verified

### Out of Scope
- Cloud/model provider quota management (separate item)
- Model download/install UI (existing in AI page)
- GPU path crash investigation (llama.cpp Adreno — separate item)
- Cross-device cluster AI coordination (HA item)

---

## 3. Architecture

### 3.1 Core Types (`AiResourceGovernorCore.kt`)

```kotlin
data class AiGovernorSettings(
    val enabled: Boolean = true,           // Master on/off
    val cpuPercentLimit: Int = 80,         // 10–100, hard cap
    val ramLimitMb: Int = 2048,            // 256–8192, hard cap
    val maxConcurrentTokens: Int = 2048,   // 256–8192
    val batteryProfile: BatteryProfile = BatteryProfile.BALANCED,
    val perModelLimits: Map<String, ModelLimit> = emptyMap(),
)

enum class BatteryProfile {
    PERFORMANCE,  // No battery throttling
    BALANCED,     // Throttle at 20% battery
    POWER_SAVE,   // Aggressive throttle at 50% battery
    OFFLINE_ONLY  // Only run when charging
}

data class ModelLimit(
    val cpuPercentLimit: Int? = null,      // Null = inherit global
    val ramLimitMb: Int? = null,
    val maxConcurrentTokens: Int? = null,
    val allowedBatteryProfiles: Set<BatteryProfile> = BatteryProfile.values(),
)

data class AiGovernorTelemetry(
    val tokensPerSecond: Double,
    val cpuPercent: Double,
    val ramUsedMb: Long,
    val batteryDrainMa: Double,
    val activeModel: String?,
    val isThrottled: Boolean,
    val throttleReason: String?,
    val timestamp: Long = System.currentTimeMillis(),
)

data class AiGovernorCheck(
    val ok: Boolean,
    val error: String? = null,
    val wouldThrottle: Boolean = false,
)
```

### 3.2 Governor Logic (Pure, Testable)

```kotlin
object AiResourceGovernorCore {
    fun validate(settings: AiGovernorSettings): AiGovernorCheck
    fun checkModelStart(settings: AiGovernorSettings, modelId: String, telemetry: AiGovernorTelemetry): AiGovernorCheck
    fun applyLimits(settings: AiGovernorSettings, modelId: String): GovernorEnforcement
    fun mergeTelemetry(base: AiGovernorTelemetry, modelTelemetry: ModelTelemetry): AiGovernorTelemetry
}

data class GovernorEnforcement(
    val cpuAffinityMask: Int?,           // CPU cores bitmask
    val memoryLimitBytes: Long?,         // cgroup limit if available
    val wakeLockLevel: Int,              // ServerPower level
    val maxConcurrentRequests: Int,
)
```

### 3.3 Integration Points

| Component | Responsibility |
|-----------|----------------|
| `AiResourceGovernorCore` | Pure validation, limits merge, telemetry aggregation |
| `ServerPowerCore` | Wake lock acquisition/release per `BatteryProfile` |
| `ServerPower` (Android) | `PowerManager` wake locks, `CPU_AFFINITY` via `sched_setaffinity` (proot) |
| `AiCore` / `LlamaRuntime` | Check `GovernorEnforcement` before model load; fail closed if limits exceeded |
| `Dashboard` | AI card UI, API endpoints, MCP tool declarations |
| `Mcp.kt` | `ai_governor_status` (read), `ai_governor_configure` (write+audited) |

---

## 4. API Endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/ai/governor/status` | dashboard | Returns `AiGovernorSettings` + `AiGovernorTelemetry` |
| POST | `/api/ai/governor/settings` | dashboard | Validate + persist `AiGovernorSettings` |
| POST | `/api/ai/governor/toggle` | dashboard | Toggle `enabled` boolean, persist, apply immediately |

Request/Response bodies use the core data classes (JSON via `org.json`).

---

## 5. Dashboard UI (AI Card)

### 5.1 Layout
```
┌─────────────────────────────────────────────────────┐
│  AI Models                    [● ON]  [○ OFF]       │  ← Master toggle
├─────────────────────────────────────────────────────┤
│  Resource Budget                                       │
│  CPU:    [████████░░] 80%    (slider 10–100%)        │
│  RAM:    [██████░░░░] 2 GB   (slider 256–8192 MB)    │
│  Tokens: [█████░░░░░] 2048  (slider 256–8192)        │
│  Battery: [Performance ▼]  (dropdown)                │
├─────────────────────────────────────────────────────┤
│  Per-Model Limits (expandable)                       │
│  • Gemma 4 E2B Q4_0: CPU 60%, RAM 1.5 GB            │
│  • Qwen3.5-4B:       CPU 70%, RAM 2 GB              │
│  • Llama.cpp CPU:    CPU 80%, RAM 3 GB              │
│  • Llama.cpp GPU:    [Disabled — Adreno crash]       │
├─────────────────────────────────────────────────────┤
│  Live Telemetry (updates every 2s when model running)│
│  ████ tokens/s  ████ CPU%  ████ RAM  ████ Battery    │
│  Model: Gemma 4 E2B Q4_0  |  Throttled: No          │
└─────────────────────────────────────────────────────┘
```

### 5.2 i18n Keys (EN/AR/PT-BR)
- `ai.governor.title` — "AI Resource Governor"
- `ai.governor.master_toggle` — "Enable AI Models"
- `ai.governor.cpu_limit` — "CPU Limit"
- `ai.governor.ram_limit` — "RAM Limit"
- `ai.governor.token_limit` — "Max Concurrent Tokens"
- `ai.governor.battery_profile` — "Battery Profile"
- `ai.governor.battery.performance` — "Performance"
- `ai.governor.battery.balanced` — "Balanced"
- `ai.governor.battery.power_save` — "Power Save"
- `ai.governor.battery.offline_only` — "Charging Only"
- `ai.governor.per_model_limits` — "Per-Model Limits"
- `ai.governor.telemetry.tokens` — "Tokens/s"
- `ai.governor.telemetry.cpu` — "CPU %"
- `ai.governor.telemetry.ram` — "RAM"
- `ai.governor.telemetry.battery` — "Battery"
- `ai.governor.telemetry.throttled` — "Throttled"
- `ai.governor.telemetry.throttle_reason` — "Reason"

---

## 6. MCP Tools

| Tool | Scope | Audit | Description |
|------|-------|-------|-------------|
| `ai_governor_status` | `ai.read` | read | Returns current settings + telemetry |
| `ai_governor_configure` | `ai.write` | write | Validates + applies new `AiGovernorSettings` |

---

## 7. Acceptance Criteria

| # | Criterion | Verification |
|---|-----------|--------------|
| 1 | Dashboard AI card shows master toggle, sliders, dropdown, per-model expandable section, live telemetry | Visual inspection + `tests/ai-governor-ui.test.cjs` |
| 2 | Toggle OFF → all model starts fail closed with "AI disabled by governor" | JVM `AiResourceGovernorCoreTest` + device check |
| 3 | CPU slider at 50% → model throttled at ~50% CPU (measured via `top`/`pidstat`) | Device check with `stress-ng` + model run |
| 4 | RAM slider at 1 GB → model OOM-killed or fails to load above 1 GB | Device check with large context |
| 4 | Battery profile "Power Save" → wake locks released at 50% battery | Device check (drain to 50%) |
| 5 | Per-model limit overrides global (e.g., Gemma CPU 60% while global 80%) | JVM test + device check |
| 6 | Telemetry updates every 2s when model running; shows tokens/s, CPU%, RAM, battery drain | Visual + `tests/ai-governor-telemetry.test.cjs` |
| 7 | MCP `ai_governor_configure` audited, requires `ai.write`, validates input | `McpCoreTest` + audit log inspection |
| 8 | All strings in EN/AR/PT-BR; Android lint passes | `tests/i18n.test.cjs` + `./gradlew lint` |
| 9 | Governor persists across restarts (stored in `Config`) | Device check: reboot, verify settings restored |
| 10 | `ServerPower` acquires/releases wake locks per `BatteryProfile` | `ServerPowerCoreTest` + device `dumpsys power` |

---

## 8. Test Plan

### 8.1 JVM Unit Tests (`AiResourceGovernorCoreTest.kt`)
- `validate()` — all bounds, null per-model limits, battery profile enum
- `checkModelStart()` — throttled when telemetry exceeds limits, ok when under
- `applyLimits()` — correct `GovernorEnforcement` for each profile
- `mergeTelemetry()` — aggregation across multiple models
- Edge cases: zero/negative inputs, missing model limits, profile transitions

### 8.2 Node Tests (`tests/ai-governor.test.cjs`)
- API schema validation (request/response shapes)
- Dashboard mock parity (UI renders all controls, telemetry updates)
- i18n key parity (EN/AR/PT-BR all present)
- Governor state persistence across mock restarts

### 8.3 Android Tests (NOT VERIFIED — requires device)
- Real model run with governor active, telemetry verified
- Battery drain measurement at each profile
- CPU affinity via `sched_getaffinity` (proot)
- cgroup memory limit enforcement (if kernel supports)

---

## 9. Configuration Storage

`Config` (encrypted) keys:
- `ai_governor_enabled` (Boolean)
- `ai_governor_cpu_percent` (Int)
- `ai_governor_ram_mb` (Int)
- `ai_governor_max_tokens` (Int)
- `ai_governor_battery_profile` (String enum)
- `ai_governor_per_model_limits` (JSON Map<String, ModelLimit>)

---

## 10. Rollout Plan

| Wave | Deliverable |
|------|-------------|
| W1 | `AiResourceGovernorCore.kt` + `AiResourceGovernorCoreTest.kt` (JVM green) |
| W2 | `Config` keys + persistence, `ServerPowerCore` integration |
| W3 | Dashboard API endpoints + MCP tools + audit events |
| W4 | Dashboard AI card UI (HTML/JS/CSS) + i18n keys |
| W5 | Node tests + `tests/ai-governor.test.cjs` green |
| W6 | Device check: real model run with governor, telemetry verified |
| W7 | Release note + `docs/AI-RESOURCE-GOVERNOR.md` |

---

## 11. Open Questions (Resolve Before Approval)

1. **cgroups availability:** Android kernels vary — fallback to `ulimit -v` / `prlimit` if cgroups v1/v2 not accessible from proot?
2. **CPU affinity via proot:** `sched_setaffinity` works in proot? Test on device.
3. **Telemetry source:** `LlamaRuntime` exposes tokens/s? `AiCore` aggregates? Need common telemetry interface.
4. **Battery drain measurement:** `BatteryManager` API in Android — accessible from Alpine/proot? Or read from `/sys/class/power_supply/battery/`?

---

## 12. Approval

**Human review required.** This SPEC is DRAFT until approved. No code changes until approval.

**Approve:** [ ] Yes — proceed to Phase 3 planning
**Defer:** [ ] Move to 1.3+
**Reject:** [ ] Not needed / out of scope

---

*Generated by GAPGS Chief Orchestrator per REQ-20261231-001*