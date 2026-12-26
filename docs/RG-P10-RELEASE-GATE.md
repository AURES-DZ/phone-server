# Runtime Guardian release gate — RG-P10 (REQ-20261223-083)

Reconciled 26 December 2026 under RULE-031 (CI-only verdicts; no local builds/tests).

| Item | Evidence | Verdict |
|---|---|---|
| RG-P6 reboot -> server back (autostart on) | Code paths present (`BootReceiver`, `BootWatchdog`, `ServerService` start-on-boot) and covered by existing guardian/boot source guards; no Android device/emulator/adb in sandbox. | **NOT VERIFIED on device** — needs owner phone reboot with autostart on and `/api/status` proof after boot. |
| RG-P7 app kill (not force-stop) -> watchdog/wake recovery | Existing BootWatchdog re-arm and wake listener code; no device to observe kill -> re-arm latency. | **NOT VERIFIED on device** — needs device kill/re-arm timing evidence. |
| RG-P8 force-stop -> stays down until opened (honest) | Honest force-stop sentence and `wakeAfterForceStop=false` in `/api/phone/guardian`; cannot be proven without a physical device. | **NOT VERIFIED on device** — Android guarantees nothing wakes a force-stopped app; owner device check owed. |
| RG-P9 dashboard guardian surface | Overview calm card `#auroraGuardianCard` from real `/api/phone/guardian` projection (`guardianCardHtml`), guarded by `tests/guardian-card.test.cjs` + `tests/guardian.test.cjs`. Commit `f67f208` -> remote `8fdfa74bd098`; Build run `51944356777` **success**. | **Code/CI verified**; rendered Chromium check **NOT VERIFIED** locally (no Chromium browser binary / `require('playwright')` absent). |
| RG-P10 release gate | This document records every scenario as evidenced or NOT VERIFIED with its exact missing evidence; no device claim is fabricated. | **Gate closed honestly**: P6–P8 device scenarios NOT VERIFIED with reasons; P9 code CI-green; device-only work remains BLOCKED until owner device window. |

## Exact sandbox limits

- No Chromium browser binary (`chromium`, `chromium-browser`, `google-chrome` not found; `require('playwright')` absent).
- `adb` absent; `emulator` and `java` not found; no Android device/JDK/Android SDK.
- Release v1.1.0 is published (14 assets + SHA256SUMS); post-release `my-main` UI commits are CI-gated but not re-tagged by this item.
