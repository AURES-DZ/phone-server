# Gradle/Build Audit — Phone Server

**Date:** 2026-12-30
**Branch:** my-main (tip: bfd38e2)
**Auditor:** GAPGS Orchestrator

---

## 1. Root build.gradle.kts (Project Level)

**File:** `build.gradle.kts` (3 lines)

```kotlin
plugins {
    id("com.android.application") version "9.5.3" apply false
}
```

### Observations

| Aspect | Finding | Notes |
|--------|---------|-------|
| **AGP Version** | 9.5.3 | Current as of 2026-12; AGP 9.x requires JDK 21 |
| **Plugin Application** | `apply false` | Correct — only declares plugin for subprojects |
| **Dependencies** | None declared at root level | Good — all deps in app module |
| **Repositories** | None declared | Uses defaults (Google, Maven Central via AGP) |
| **SHA Pinning** | N/A | Only AGP plugin declared; version is explicit |

### Issues

- None critical. Minimal root build file is correct for single-module Android project.

---

## 2. App Module build.gradle.kts

**File:** `app/build.gradle.kts` (136 lines)

### Dependencies

| Dependency | Version | Type | Notes |
|------------|---------|------|-------|
| `dev.rikka.shizuku:api` | 13.1.5 | implementation | Optional, user-granted shell control |
| `dev.rikka.shizuku:provider` | 13.1.5 | implementation | Optional, user-granted shell control |
| `junit:junit` | 4.13.2 | testImplementation | JUnit 4 (legacy; project uses JUnit 4 only) |
| `org.json:json` | 20260814 | testImplementation | JSON parsing for tests |

### Key Configuration

| Setting | Value | Notes |
|---------|-------|-------|
| **compileSdk** | 36 | Android 14 (UpsideDownCake) |
| **minSdk** | 29 | Android 10 |
| **targetSdk** | 36 | Android 14 |
| **Java/Kotlin Version** | Java 17 | `sourceCompatibility = JavaVersion.VERSION_17` |
| **Namespace** | `dev.phoneserver` | |
| **Version Source** | `version.properties` | Single source of truth (VERSION_CODE, VERSION_NAME) |

### Product Flavors

| Flavor | Dimension | BuildConfigField |
|--------|-----------|------------------|
| `lite` | edition | `LITE = true` |
| `full` | edition | `LITE = false` |

- Same package name and version → switching edition replaces app, keeps data
- This is a deliberate design for minimal vs full distribution

### Build Types

| Type | Minify | Shrink Resources | ProGuard | Signing |
|------|--------|------------------|----------|---------|
| `release` | true | true | `proguard-android-optimize.txt` + `proguard-rules.pro` | Release key (from keystore.properties or CI env) |
| `debug` | false | false | — | Debug key |

**Signing Config:**
- Reads from `keystore.properties` (local, never committed) or CI env vars (`PHONE_SERVER_KEYSTORE*`)
- Falls back to debug key if neither present
- `SIGNING_FINGERPRINT` env var baked into `BuildConfig.EXPECTED_SIGNING_SHA256`

### ABI Splits

```kotlin
abi {
    isEnable = true
    reset()
    include("arm64-v8a", "armeabi-v7a", "x86_64")
    isUniversalApk = true
}
```

- Three APKs per flavor (6 total per build)
- Universal APK also produced
- Release workflow collects all: `app/build/outputs/apk/**/app-*-release.apk`

### Native Libraries Packaging

```kotlin
packaging {
    jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/*.so"
    }
}
```

- Daemons are executables disguised as `lib*.so`
- Must extract to `nativeLibraryDir` (only exec-allowed location for targetSdk >= 29)
- Kept unstripped for debugging

### Gradle Properties (`gradle.properties`)

| Property | Value | Purpose |
|----------|-------|---------|
| `org.gradle.jvmargs` | `-Xmx8g -Dfile.encoding=UTF-8 -Djava.util.concurrent.ForkJoinPool.common.parallelism=2 -Dandroid.enableAapt2Daemon=false` | Heap, encoding, parallelism, disable AAPT2 daemon |
| `org.gradle.workers.max` | `2` | Limit worker processes |
| `android.nonTransitiveRClass` | `true` | Faster builds |
| `kotlin.code.style` | `official` | Kotlin formatter |
| `android.sync.suppressAgpWarnings` | `MISSING_SDK_PACKAGE` | Suppress specific AGP warning |
| `android.enableAapt2Daemon` | `false` | Disable AAPT2 daemon (stability) |
| `android.enableAapt2FromSdk` | `true` | Use SDK AAPT2 |
| `org.gradle.unsafe.disable-transform-cache-verification` | `true` | Disable transform cache verification (performance) |

### Version Properties (`version.properties`)

```
VERSION_CODE=10201
VERSION_NAME=1.2.1
```

- Single source of truth for version
- Used by `app/build.gradle.kts`, `tools/preflight.mjs`, `tools/handoff.mjs`
- Release notes at `docs/releases/v{VERSION_NAME}.md`

---

## 3. CI Workflow Analysis (Build-Related)

### Build Workflow (`.github/workflows/build.yml`)

**Jobs:**
1. **checks** (ubuntu-latest, 25 min) — Preflight, Node tests, SECMON baseline, Unit tests + lint
2. **secrets** (ubuntu-latest, 10 min) — Gitleaks scan (free CLI v8.24.2)
3. **apk** (ubuntu-latest, 40 min) — Native binary cache, NDK install, native build, Gradle assembleRelease

**Key Observations:**

| Aspect | Status | Notes |
|--------|--------|-------|
| **Timeouts** | ✅ Partial | checks=25, secrets=10, apk=40 (from CI-WORKFLOW-AUDIT W-01) |
| **Permissions** | ✅ Fixed | `contents: read` at workflow level (W-02) |
| **Concurrency** | ✅ | `build-${{ github.ref }}`, cancel only PR |
| **SHA Pins** | ✅ | All `uses:` actions pinned to 40-hex SHA |
| **Caching** | ✅ | Native binaries keyed by ABIS+NDK+Go+hashFiles; Gradle via `setup-gradle` |
| **Failure Artifacts** | ✅ | Upload on failure: `.ci-logs/`, test reports, lint SARIF (W-05) |
| **Gitleaks Checksum** | ❌ Open | Tarball not sha256-verified (W-06) |
| **Preflight Gate** | ✅ | Named step running `node tools/preflight.mjs` |

### Release Workflow (`.github/workflows/release.yml`)

**Key Observations:**
- Triggered by tags `v*` or workflow_dispatch
- Concurrency lock per tag: `release-${{ github.event.inputs.tag || github.ref_name }}`, `cancel-in-progress: false` (W-03 fixed)
- Builds native binaries, llama.cpp runtime, signed APKs
- Signs with keystore from secrets, verifies fingerprint (pinned: `1995e571e0f58819bb903f860084974b2896b499dedae89b7e52a83628c54b1c`)
- Asserts release completeness + signer before publishing

### Desktop Workflow (`.github/workflows/desktop.yml`)

- Rust project in `desktop/`
- Uses `dtolnay/rust-toolchain@stable` with rustfmt, clippy
- `cargo audit` for security advisories
- Cross-compiles for linux-x86_64, linux-aarch64, windows-x86_64
- Optional Windows Authenticode signing

### Visual Workflow (`.github/workflows/visual.yml`)

- Weekly (Mondays 05:00 UTC) + manual dispatch
- Playwright + Chromium for visual regression
- Tests against mock dashboard server
- Uploads screenshots to `docs/design/screens`

---

## 4. Native Build System

### Scripts

| Script | Purpose |
|--------|---------|
| `native/build-all.sh` | Build all native binaries for all ABIs |
| `native/build.sh` | Build individual components |
| `native/build-proot.sh` | Build proot |
| `native/build-ffmpeg.sh` | Build ffmpeg |
| `native/build-llama.sh` | Build llama.cpp runtime |
| `native/security-check.sh` | Go vulnerability check (`govulncheck`) |

### Patches

- Located in `native/patches/`
- Must be valid unified diffs with `---/+++` headers
- Each patch must be referenced by a build script
- Verified by `tools/preflight.mjs` check #6

### Go Dependencies

- `native/sshd/go.sum` — SSH daemon dependencies
- `native/go-security-deps.txt` — Security deps list
- `native/go-jose-v3-patched` — Patched go-jose

---

## 5. Issues & Recommendations

### Critical (Must Fix)

| ID | Issue | Recommendation |
|----|-------|----------------|
| GB-01 | Gitleaks tarball not checksum-verified (W-06) | Pin sha256 of gitleaks v8.24.2 tarball, verify before extraction |

### High (Should Fix)

| ID | Issue | Recommendation |
|----|-------|----------------|
| GB-02 | Missing timeouts on pages.yml, release-docs.yml, roadmap-write-test.yml (W-01 remainder) | Add timeout-minutes: pages=10, release-docs=10, roadmap-write-test=10 |
| GB-03 | roadmap-write-test.yml missing permissions/timeout (W-08) | Add `permissions: contents: read` + `timeout-minutes: 10` |

### Medium (Consider Fixing)

| ID | Issue | Recommendation |
|----|-------|----------------|
| GB-04 | JUnit 4 only (legacy) | Consider migrating to JUnit 5 for modern test features; but project standard is JUnit 4 |
| GB-05 | No dependency version catalog (`libs.versions.toml`) | Could centralize versions; current explicit versions are fine for small project |
| GB-06 | `org.gradle.unsafe.disable-transform-cache-verification=true` | Unsafe flag; investigate if still needed with AGP 9.5.3 |

### Low (Nice to Have)

| ID | Issue | Recommendation |
|----|-------|----------------|
| GB-07 | Version catalog for Kotlin/AGP | Could use `libs.versions.toml` for plugin versions |
| GB-08 | Kotlin compiler options | Could add `-Xjsr305=strict` for better nullability |

---

## 6. Compliance with AGENTS.md Standards

| Standard | Status | Evidence |
|----------|--------|----------|
| **Minimal dependencies** | ✅ | Only Shizuku (optional), JUnit 4, org.json |
| **Testable core split** | ✅ | `*Core.kt` files with zero Android imports + JVM tests |
| **Single-file dashboard** | ✅ | `dashboard.html` with section markers |
| **Zero telemetry** | ✅ | No external calls in update checks |
| **No permanent wake locks** | ✅ | `ServerPower` follows `ServerPowerCore` |
| **Non-blocking status endpoints** | ✅ | `/api/modules`, `/api/overview` serve cached status |
| **App catalog update standards** | ✅ | `apps.json` uses standard drivers (apk, oci, stamp, pypi, npm, manual) |
| **Update execution rules** | ✅ | Job serialization, Update all contract, supervisor restart model |
| **Localization (i18n)** | ✅ | EN/AR/PT-BR catalogs; Android lint passes |
| **Testing standards** | ✅ | JUnit 4 + Node built-ins only; pure seams extracted to `*Core.kt` |

---

## 7. Summary

**Overall Grade: A-**

The build system is well-structured, minimal, and follows Android best practices. The CI workflows are hardened with SHA pins, failure artifacts, preflight gate, and per-tag release locking. The native build system is properly cached and versioned.

**Top 3 Priority Fixes:**
1. **GB-01**: Add sha256 verification for Gitleaks tarball
2. **GB-02**: Add missing timeouts to pages.yml, release-docs.yml, roadmap-write-test.yml
3. **GB-03**: Fix roadmap-write-test.yml permissions and timeout

**Blocking Issues:** None for development. The git push issue (ARM64 git-remote-https crash) is a host environment bug, not a project issue.