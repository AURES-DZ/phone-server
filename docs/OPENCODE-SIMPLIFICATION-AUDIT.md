# OpenCode simplification audit (REQ-20261223-086 / 084)

Owner ask: a professional, simple OpenCode re-integration — a ChatGPT-like UI
inside Phone Server (not the raw :4096 UI): conversation list, streaming replies,
stop, new chat, model picker limited to configured providers, markdown/code with
copy, dark/light, Arabic RTL, mobile. No second chat engine.

## Current state (verified)

| Piece | File | Notes |
|---|---|---|
| Wrapper | `OpenCode.kt` (602 lines) | Starts the module server, probes `/provider` then `/api/provider`, caches the live catalog, self-heals stale defaults |
| Pure core | `OpenCodeCore.kt` (486 lines) | `parseLiveCatalog` reconciles legacy `/provider` (`all`+`connected`) and newer shapes; configured-only filtering (OPENCODE-R4) |
| Routes | `DashboardAiRoutes.kt` (49 lines) + AI page card in `dashboard.html` (`#openCodeBox`) | Provider card with test-then-save, model/agent/session/fallback pickers |
| Keys | CredentialVault (`opencode.provider.<id>.apiKey`), never logged, verified by a real models+completion probe before save enables | Keep as-is |

## Simplification proposal (smallest safe slice)

1. **One catalog path:** keep `parseLiveCatalog` (it fixed the real config-error
   incident) but stop probing both endpoints on every refresh — cache the working
   shape per server version, re-probe only on failure.
2. **Chat surface, not a new engine:** reuse the existing AI chat renderer
   (`renderAi` streaming) with an OpenCode session source; conversation list =
   OpenCode sessions API, stop = abort controller, model picker = the already
   filtered configured-provider catalog. Markdown/code rendering reuses the
   existing sanitizer + copy button; no new dependency.
3. **Keep the guards:** test-before-save, configured-only models, key never
   displayed/logged, audit on provider changes.
4. **Drop when proven dead:** the stale-default self-heal write path stays only
   while a test proves a stale default can still be persisted by an older build.

## Acceptance for the implementation slice

- Conversation list/new/stop/streaming work against the mock OpenCode server;
  model picker shows only configured providers (mock with an unconfigured
  provider proves exclusion).
- Arabic RTL + 360px: no horizontal overflow (mobileui-tables guard pattern).
- Key security re-verified: probes in tests assert no key in logs/responses.
- Node + JVM tests green; real OpenCode answer NOT VERIFIED until device check.
