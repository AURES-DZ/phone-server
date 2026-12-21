# Phone Server Agent Standards

Repository guidelines for contributors and coding agents working in Phone Server.

**Starting work?** Read [`docs/AGENT-PROMPT.md`](docs/AGENT-PROMPT.md) (permissions first, repo map,
stages, release steps, MCP tools, current state) and [`docs/HANDOFF.md`](docs/HANDOFF.md).

## Keeping track of requested features

Every feature the maintainer asks for is tracked in `docs/ROADMAP.md`. Update it in the **same
change** that ships a feature (move the item to `[x]` with the version, or adjust `[~]`/`[ ]`).
Never drop an item. The Contents list, the Status snapshot table and the Totals line are generated:
run `node tools/roadmap-count.mjs --write` in the same change, and `node tools/roadmap-count.mjs
--check` (run by `tests/roadmap.test.cjs`) fails when they are stale. When replying, list the open
items so nothing is forgotten between sessions.

Every fault, complaint or note reported by the maintainer is tracked in `docs/NOTES.md` in the
**same change** that addresses it, with the reporter's words, the cause, the fix and a status
(`Open`, `Fixed — needs device check`, `Fixed — verified`). Read that file before starting work;
never delete a closed entry. `tests/notes.test.cjs` guards its structure.

**Priority order until 1.1 (adopted 15 December 2026):** freeze new 1.1 starts while more than 15
items are `[~]` in progress. Order: safety releases first (loopback trust, IR-005 token safety, CI
pinning by SHA) → 1.1 platform (accounts local tier, MCP rebuild + live audit, unified ingress +
keep-alive) → 1.2 (HA completion, scheduled backups, cluster accounts, local ADB). Finishing an
started item outranks starting a new one.

**Roadmap hygiene:** any `[~]` item older than two releases is re-scoped, parked visibly, or split;
items longer than ~120 words split into a parent checkbox with sub-bullets; every new section states
its release target up front. The monthly review gate (Next major release section) runs this checklist.

## Long-running missions and the resume point

Feature work and fault work are tracked above, but multi-session programmes are tracked as
**missions** so they never depend on one chat: read [`docs/MISSIONS.md`](docs/MISSIONS.md) for the
four charters (`docs/missions/MISSION-001…004`), then
[`docs/EXECUTION-MASTER-LEDGER.md`](docs/EXECUTION-MASTER-LEDGER.md) for the current mission, phase,
task, agent, findings, incidents, coverage matrix, blockers and deferred device tests. The ledger is
updated in the same change as the work. Resuming means: read the ledger → run `node tools/handoff.mjs`
→ continue at its "Current checkpoint", never from the top of a backlog. `tests/missions.test.cjs`
guards the charters, the ledger and the ID scheme.

Rules that outrank any task in this repository: never stop/restart/disable/reinstall a running
service (OpenCode first); never run fault-injection, stress, fuzz or failover tests against the live
phone or cluster (use an isolated copy or the mock); audit with GET only; never destroy uncommitted
work; and never claim a result that was not verified — `NOT VERIFIED` is a valid answer.

## Core Architecture & Constraints

- **Minimal dependencies:** The Android app (`app/src/main/java/dev/phoneserver/`) uses only the Android SDK and Kotlin standard library. Do not add third-party Android/Kotlin libraries (only `junit` and `org.json` are used for JVM `testImplementation`).
- **Testable core split:** Keep pure validation, parsing, version comparison, and formatting logic in `*Core.kt` files with zero Android imports, paired with JVM unit tests in `app/src/test/java/dev/phoneserver/*CoreTest.kt`.
- **Single-file dashboard:** `app/src/main/assets/dashboard.html` has no build step. Preserve all `// ---- ...` section markers and method boundaries sliced by `tests/*.test.cjs` (notably `ACT.updateMod` ending right before `\n  retry:` and `ACT.checkModUpdates`–`ACT.updateAllMods` ending right before `\n  toggleMod,` in `tests/dashboard-redesign.test.cjs`).
- **Zero telemetry:** Never contact external services on behalf of uninstalled apps, and never include identifying device/user metadata in update checks.
- **No permanent wake locks:** CPU and Wi-Fi locks are owned by `ServerPower` and follow `ServerPowerCore`: held while charging, while an install/update/deploy/restore/backup runs, or under the explicit Ultimate profile; released on battery under the other profiles when idle. Do not acquire a partial wake lock or `WIFI_MODE_FULL_HIGH_PERF` for the service lifetime. Changing a polling loop or interval requires updating `docs/BATTERY.md` and keeping `power_status.server` truthful.
- **Non-blocking status endpoints:** `GET /api/modules` and `GET /api/overview` are polled every 5 s and forwarded across cluster phones. Never perform network I/O or run `proot` synchronously inside them — always serve the cached status immediately and trigger background checks explicitly (`GET /api/modules?check=1`, `POST /api/modules/check-updates`).

## App Catalog & Update Standards (`apps.json`)

Every app in `app/src/main/assets/apps.json` MUST declare an `"update"` object matching one of the standard drivers below, evaluated by `AppUpdatesCore` / `AppUpdates` and enforced by `tests/apps-update.test.cjs`.

Choose the highest-priority driver that works cleanly inside unrooted Android/proot:

1. **`apk` (Default for Alpine packages)**
   ```json
   "update": { "kind": "apk", "packages": ["<primary-pkg>", "..."] }
   ```
   - `packages[0]` must be the primary package installed by `apk add` in `install`.
   - Checked together for all installed `apk` apps via one shared background `apk update && apk version -l '<'`.

2. **`oci` (Container images)**
   ```json
   "update": { "kind": "oci" }
   ```
   - All image refs in `"images"` MUST use pinned immutable version tags or digests (never `:latest`).
   - `Oci.pull()` writes `ref` and `digest` to `.phoneserver-image-meta.json` (`Oci.META_FILE`) without modifying `.phoneserver-image.json` (`ImageConfig`). `installApp()` skips re-pulling images whose `installedRef` matches.
   - Checked offline by comparing `.phoneserver-image-meta.json` against `app.images`. Older installs lacking `.phoneserver-image-meta.json` report `unknown`.

3. **`stamp` (Pinned upstream binaries / archives)**
   ```json
   "update": { "kind": "stamp", "file": "/path/to/stamp", "source": "media-stack" }
   ```
   or
   ```json
   "update": { "kind": "stamp", "file": "/path/to/stamp", "target": "<version-stamp>" }
   ```
   - Keep a **single source of truth** for pinned versions/hashes: `source: "media-stack"` reads the pinned SHA-256 and version directly from `app/src/main/assets/media-stack.sh` instead of duplicating hashes in `apps.json`.
   - Install scripts MUST verify SHA-256 checksums, unpack atomically beside the existing directory, and write `"file"` **last** only after installation succeeds.

4. **`pypi` (Exception for Python/uv apps without Alpine packages)**
   ```json
   "update": { "kind": "pypi", "package": "<pypi-package>", "venv": "/opt/<app>" }
   ```
   - Set `UV_LINK_MODE=copy` (because `proot` fakes hard links).
   - Reads `.dist-info/METADATA` and `pyvenv.cfg` locally, and checks `https://pypi.org/pypi/<package>/json` filtering releases by `requires_python` against the venv's Python version.

5. **`npm` (Node tools and prebuilt npm binaries)**
   ```json
   "update": { "kind": "npm", "package": "<npm-package>", "file": "/opt/<app>/version" }
   ```
   - Checks `https://registry.npmjs.org/<package>/latest` in the background and compares its `version` with the stamp in `"file"`.
   - The install script must verify the registry `dist.integrity` (SHA-512), unpack atomically beside the existing directory, and write `"file"` **last** only after the binary is in place (as OpenCode does).
   - When the runtime comes from a platform package (`<package>-linux-<arch>-musl`), keep `"package"` as the main package whose version is recorded, so the driver compares like with like.

6. **`manual` (Explicit escape hatch)**
   ```json
   "update": { "kind": "manual" }
   ```
   - Always reports `unknown`. Keeps the manual **Update** button enabled while excluding the app from `Update all`.

### When an app cannot be standardized under existing drivers

1. **Never** add per-app `if (app.id == ...)` branches in `AppUpdates.kt`, `Dashboard.kt`, or `ServerService.kt`.
2. **Never** report `"current"` (`Up to date`) unless the installed version/stamp was actually verified against the target.
3. If multiple apps share a new ecosystem (for example, Cargo or a Go module runner), implement a new reusable driver in `AppUpdatesCore.kt` + `AppUpdates.kt`, unit-test it in `AppUpdatesCoreTest.kt`, and add its schema rules to `tests/apps-update.test.cjs`.
4. If the app is a one-off whose upstream version cannot be safely verified on-device, declare `"update": { "kind": "manual" }` so users still have manual **Update** access without false warnings or broken `Update all` runs.

## Update Execution & UI Rules

- **Job serialization:** Single (`POST /api/modules/<id>/update`) and batch (`POST /api/modules/update-all`) updates run sequentially on `ServerService`'s single-threaded `installer` executor and publish progress through `Jobs`.
- **`Update all` contract:** Must target only installed apps with status `outdated` (never `current`, `checking`, `error`, or `unknown`), update them one by one, continue past individual app failures with a combined summary (`AppUpdatesCore.formatBatchSummary`), and invalidate + refresh `AppUpdates` after `Jobs.finish`.
- **Supervisor restart model:** Batch updates currently batch `shutdown(); launch()` once before and once after the loop (Option 3A). Keep `Supervisor.kt` untouched unless implementing full per-daemon rolling restarts (Option 3B).
- **Web & Phone UI parity:** `#modules` in `dashboard.html` and `AppsActivity.kt` must handle all five statuses consistently (`outdated`: enabled primary Update; `current`: disabled "Up to date"; `checking`: disabled "Checking…"; `error`: warning notice + clickable warning Update fallback; `unknown`: enabled default Update).

## Localization (i18n)

Read `docs/i18n.md` before adding or changing user-facing copy. **Every new user-visible UI string
must be internationalizable from its first change.** Do not add visible copy as a literal and plan
to translate it later.

- Android: add every visible string to the English base resources and the matching resource file
  under each supported locale (currently `values-pt-rBR/`) in the same change. This includes
  `strings.xml`, widget/manifest labels, descriptions and accessibility text; use `getString(R.string.key)`
  or `resources.getQuantityString(...)` at call sites. English is the source catalogue and fallback;
  a fresh app defaults to English, and PT-BR remains selectable.
- Website and web UI: put copy in the surface's locale catalogue/locale route and provide the same
  UI in English and PT-BR for any new or changed page/component. Follow the route/catalogue pattern
  documented in `docs/i18n.md`; keep the language selector, canonical URLs and `hreflang` links in
  sync. Do not create language-specific FAQ questions as a substitute for locale selection.
- Keep all supported catalogues in parity for keys, placeholders, plurals and accessible names;
  Android lint must pass without suppressing missing translations for visible strings.
  New language catalogues must include every visible string for that surface before the language is
  offered. A missing entry may use English fallback only when the surface's documented fallback
  mechanism is in use; it must not silently omit the key from a supported catalogue.
- **Use resources at call sites:** no user-facing literal in Android `design.*`, sheet titles,
  snackbars, content descriptions or validation messages. Preserve placeholders (`%1$s`, `%1$d`)
  exactly; use `<plurals>` for counts.
- **Migrate whole screens, not lines.** Add an Android screen to `tests/i18n-migrated.txt` only
  when every visible string is translated.
- **Do not translate:** app ids, JSON keys, API names, shell/log output, user data, upstream product
  names (Caddy, Tailscale, Cloudflare, MCP, SSH, SFTP, SOCKS5, APK) or URLs.
- **Verify** catalogue parity and page routes with `node --test tests/i18n.test.cjs`, all Node tests,
  and Android resource/unit checks as described in `docs/i18n.md`. Update its coverage table and
  README/site copy for actual shipped coverage. Never claim full product localization while any
  major surface remains English.

## Testing Standards

- **No third-party test frameworks:** JVM unit tests in `app/src/test/java/dev/phoneserver/` use only `junit:4.13.2` and `org.json` (no Robolectric or Mockito); Node tests in `tests/*.test.cjs` use only Node built-ins (`node:test`, `node:assert/strict`, `node:vm`).
- **Keep Android-coupled logic thin and extract pure seams:** Never leave parsing, version comparison, path validation, filtering, or state formatting untested inside Android-coupled classes (`Dashboard`, `ServerService`, `AppUpdates`, `AppsActivity`). Extract that logic into `*Core.kt` (zero Android imports) or `Companion` helpers (such as `Apps.parse`, `Oci.writeMeta` / `Oci.isUpToDate`, `AppUpdatesCore.readPypiInstalled`) and test them directly with JUnit + `TemporaryFolder`.
- **Direct JVM tests for shared infrastructure:** Changes to Android-free or file-based classes (`Oci`, `Jobs`, `Apps.parse`, `*Core.kt`) must include unit tests covering both success paths and malformed/legacy/boundary cases (and clean up shared singleton state such as `Jobs` in `@After`).
- **Dashboard & mock API parity:** Every new `/api/*` endpoint, module status, or dashboard action in `dashboard.html` must have matching simulation support in `tests/dashboard-mock/` + `tests/dashboard-mock.test.cjs` and `node:vm` render/action tests in `tests/dashboard-redesign.test.cjs` (or the feature's `tests/*.test.cjs`).
- **Report test scope honestly:** Always distinguish what was verified in automated JVM/Node tests from Android runtime behavior (`proot`, `Service`, `Activity` UI) that requires an emulator or physical phone.

## CI red protocol (strict, RULE-026 CI_FAILURE_PREVENT)

Every failed GitHub workflow / CI notification must be triaged immediately in the same session and
never repeated blindly:

1. **Read the failing log first** — open Actions → the run → the failing job and step, and quote the
   real error line. Do not re-push or guess.
2. **Name the root cause** (commit message / `docs/NOTES.md` / reply) before changing anything.
3. **Fix it and add a regression guard** — a test, preflight check or workflow guard so the same
   class cannot recur. Never stack changes on a red `my-main`: while it is red, fix the red first
   and push no new feature.
4. **Never tag or release from a failed Build.** Releases start only from a green Build on
   `my-main` (or `main` after sync).
5. **Docs edits regenerate the indexes before pushing:** run `node tools/handoff.mjs` (updates
   `docs/status.json`) and `node tools/roadmap-count.mjs --write` (roadmap Contents / snapshot /
   Totals), then `node tools/roadmap-count.mjs --check` and `node --test tests/*.test.cjs`
   (`tests/handoff.test.cjs`, `tests/roadmap.test.cjs`, `tests/notes.test.cjs`,
   `tests/readme-links.test.cjs` guard them). `docs/NOTES.md` entries keep the exact
   `- **Report:** / - **Cause:** / - **Fix:** / - **Status:**` fields and the `## <version>` section.
6. **Any CI failure notification older than 24 h requires a triage entry** (cause, fix commit,
   guard) in `docs/CI-FAILURE-POSTMORTEM-*.md`.
7. **The same failure class occurring twice requires a permanent CI/harness guard**, not another
   manual fix. Batch docs commits into one push so successive pushes do not cancel each other's
   Build runs.

Current triage: `docs/CI-FAILURE-POSTMORTEM-20261221.md`; workflow audit (triggers, concurrency,
caching, timeouts, SHA pins, failure artifacts, Dependabot): `docs/CI-WORKFLOW-AUDIT.md`.

## Sync & Verification Checklist

When changing `apps.json`, `media-stack.sh`, or module endpoints:
- Keep `app/src/main/assets/resources.json`, `README.md`, `site/index.html`, and `tests/dashboard-mock/` in sync.
- Run all Node checks (requires no third-party packages):
  ```sh
  node --test tests/*.test.cjs
  ```
- Run Kotlin compilation and JVM unit tests:
  ```sh
  source tools/dev.sh && ./gradlew testFullDebugUnitTest compileFullDebugKotlin
  ```
