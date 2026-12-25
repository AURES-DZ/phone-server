# SECMON-R1 — Security baseline & findings register

Owner request `REQ-20261223-079` («إضافة مهمة مراقبة و تحليل وجود ثغرات امنية و معالجتها»).
Skill: `security-and-hardening`. Scope: Phone Server Android app, Kotlin server routes, web
dashboard and MCP surface (phone-work only; no other project touched).

## Executive summary — الملخص التنفيذي

- خط الأساس (25 ديسمبر 2026): **لا أسرار حقيقية** في الملفات المتتبَّعة (0 مطابقة عالية الثقة؛ 9
  مواضع PEM هي عناصر نائبة/اختبارات فقط)، و**48 مرجع Action مثبّت بـ SHA** في 10 ملفات Workflow،
  وبوابة **gitleaks v8.24.2** مكوّنة في CI مع allowlist للملفات الاختبارية.
- لا توجد ثغرات Critical/High مكتشفة في خط الأساس المحلي. النتائج المفتوحة منخفضة/متوسطة وتُراجَع
  في الدفعة القادمة؛ لم تُسنَد أي مخاطرة مقبولة بدون موافقة المالك.
- حدود صريحة: لا يوجد ثنائي gitleaks محلي في الساندبوكس (الحكم النهائي لتشغيل CI المثبّت)، ولا
  مسح شبكي لقاعدة الاستشارات الأمنية (NOT RUN locally)، ولا Android lint محلي (CI هو الحكم).

## Inventory (reproducible)

Run `node tools/secmon-baseline.mjs --json` (no network, no secret values printed; guarded by
`tests/secmon-baseline.test.cjs`).

| Check | Result |
|---|---|
| Tracked files / scanned text files | 1266 tracked / 1002 text scanned |
| Secret-pattern hits (high confidence) | 0 real hits |
| PEM placeholder/fixture hits | 9 across 6 files (dashboard placeholder/parser text, Mail/Tailscale core parsers, tests) |
| Android manifest | 35 `<uses-permission>`, 11 `exported="true"` components, `allowBackup="false"`, `usesCleartextTraffic="true"` |
| Dependencies (Gradle) | `dev.rikka.shizuku:api:13.1.5`, `dev.rikka.shizuku:provider:13.1.5` (implementation); `junit:junit:4.13.2`, `org.json:json:20260814` (test) |
| CI workflows | 10 files, 48 action refs, 0 unpinned, gitleaks v8.24.2 gate configured |

## Findings register

Lifecycle: `NEW -> TRIAGED -> FIXING -> VERIFIED -> CLOSED`, or `ACCEPTED_RISK` only with the
owner's explicit approval. Severity SLA: Critical ≤24h, High ≤72h, Medium ≤2 weeks, Low next
batch. No finding closes without evidence (test, diff or scan re-run).

| ID | Severity | Component | Evidence | Fix / remediation | Status |
|---|---|---|---|---|---|
| SEC-001 | Low | Android transport | `app/src/main/AndroidManifest.xml` sets `android:usesCleartextTraffic="true"` (local LAN/tailnet HTTP dashboard and module traffic) | Keep HTTP for local LAN by design; evaluate a `network_security_config` restrict to local/tailnet or document as accepted local-only risk in the release notes; no remote plaintext endpoint introduced by this baseline | TRIAGED — next batch |
| SEC-002 | Low | Exported provider | Manifest `.ShizukuProvider` `exported="true"` guarded by `android:permission="android.permission.INTERACT_ACROSS_USERS_FULL"` (system signature permission) | Upstream Shizuku requirement; permission prevents third-party access; keep dependency pinned `13.1.5` and re-check on upgrade | TRIAGED — verified permission guard in inventory; re-check on upgrade |
| SEC-003 | Low | Exported entry points | 11 exported components: `.MainActivity` (launcher), `.SaveFileActivity` + `.AdminActivity` (custom `phoneserver://` VIEW scheme, `noHistory`), `.DockSettings`, `.DockDream`, `.WakeSmsReceiver` (`BROADCAST_SMS` protected), `.BootReceiver` (system boot actions), `.PhoneAdminReceiver` (`BIND_DEVICE_ADMIN`), `.StatusWidget` + `.DockClockWidget` (appwidget update) | Review each intent handler for input validation; SMS wake verifies paired cluster certificate before action (`tests/wake-security.test.cjs`); keep exported set minimal and re-audit on new components | TRIAGED — inventory pinned in baseline tool |
| SEC-004 | Medium | Dependency supply chain | Gradle has no committed verification metadata or local advisory scan; inventory is 4 coordinates only, advisory DB status NOT RUN locally | Add Gradle dependency verification/checksums and an advisory scan to CI (free scanner); no package-lock/Node runtime deps exist for the web dashboard (node:test built-ins only) | NEW/TRIAGED — offline scan NOT RUN locally |
| SEC-005 | Low | Secrets | `node tools/secmon-baseline.mjs` reports 0 real secret-pattern hits; 9 PEM placeholders/fixtures; `.github/workflows/build.yml` runs pinned gitleaks v8.24.2 `--redact --exit-code 1` with `.gitleaks.toml` allowlist for tests/vendor | Keep vault-only policy; CI gitleaks is the authoritative verdict; never add real PEMs to fixtures; local binary not present in sandbox | VERIFIED — CI gate configured and baseline scan clean |
| SEC-006 | Info | Permissions surface | 35 manifest permissions (camera, microphone, SMS, call log, storage, location, notification, install packages, battery/usage etc.) with runtime permission centre and permission-web tests | Continue permission-centre review per capability; no new permission added in this slice | TRIAGED — inventory recorded |
| SEC-007 | Info | CI supply chain | 10 workflows, 48 `uses:` references, all SHA-pinned (0 unpinned); Dependabot config present | Keep pinning enforced by preflight (`workflow policy` 8/8); review Dependabot PRs one dependency at a time | VERIFIED — preflight workflow policy check |

## Standing rule

Every new security finding from a scan, review, CI failure or the owner gets a `SEC-NNN` entry
in this register with severity, component, evidence (command output/file:line), fix and
verification status. Run `node tools/secmon-baseline.mjs` before a release and keep the CI
gates (gitleaks secret scan, workflow SHA pins, unit/route tests) green. No finding is closed
without evidence; `ACCEPTED_RISK` needs the owner's explicit approval.

## Verification

- `node tools/secmon-baseline.mjs` — reproducible baseline output (guarded by
  `tests/secmon-baseline.test.cjs`).
- Existing security tests: `tests/wake-security.test.cjs`, `tests/mcp-auth-cascade.test.cjs`,
  `tests/permission-audit.test.cjs`, `tests/permission-web.test.cjs`,
  `tests/approval.test.cjs`, `tests/guardian-boot.test.cjs`.
- Honest limits: no gitleaks binary installed locally — CI runs the pinned scanner; no
  network advisory scan was run for SEC-004.
