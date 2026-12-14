# MISSION-004 — Advanced Security Audit & Code Hardening

**State:** ACTIVE (audit + source hardening; no live exploitation) · **Opened:** 14 December 2026
**Ledger:** [`../EXECUTION-MASTER-LEDGER.md`](../EXECUTION-MASTER-LEDGER.md)

## Objective

Prove, with evidence, that Phone Server's design, permissions, storage, transport, build and release
paths are as safe as the tests show — then fix what is not. A clean scanner run is not the goal.

## Absolute protection

Same rules as MISSION-001: no stopping/restarting/disabling anything (OpenCode first), no kill or
force-stop, no live active scanning, fuzzing, stress or exploitation, no deleting data, keys,
sessions or backups, no exfiltrating code, logs or secrets to third-party scanners. Dynamic testing
happens on an isolated copy with synthetic data and its own ports.

## Team and areas

| Role | Focus |
|---|---|
| A Security Architect | threat model, attack surface, trust boundaries, least privilege |
| B Android | manifest/exported components, intents, WebView, FileProvider, Keystore, prefs, network security config, Shizuku/root/ADB, device admin |
| C Kotlin/Backend | authn/authz, sessions, validation, path traversal, command injection, SSRF, races, error handling, logging |
| D Rust/Native | unsafe blocks, FFI, pointer/lifetime safety, integer overflow, process and shell handling, ABI |
| E Web/Dashboard | XSS/DOM XSS, CSRF/CORS/CSP, clickjacking, DOM clobbering, unsafe HTML, URL validation, cookies, WS/SSE |
| F Infrastructure/Network | ports, TLS, DNS, proxy, SSH/SFTP, Tailscale, tunnel, bindings, rate limits, DoS surface |
| G MCP/AI | token lifecycle and scopes, per-project confinement, tool permissions, prompt injection, tool poisoning, confused deputy, audit log, local/cloud data boundary |
| H Supply chain/CI | Gradle/npm/Cargo/Alpine pins, native blobs, Actions permissions, signing, checksums, SBOM, provenance |
| I Independent reviewer | re-check every critical finding and every fix; reject unsupported claims |

## Tooling (evaluated, then the minimum useful set)

SAST: CodeQL (Kotlin/Java, JS/TS, Actions), Semgrep CE, Android Lint, Clippy. Secrets: Gitleaks
(history + tree). Dependencies: OSV-Scanner, Trivy, `cargo audit`/`cargo deny`, Gradle dependency
verification, `npm audit` where it applies. Android: MobSF static analysis locally, MASVS/MASTG
checklists, APK signature verification. Web: ZAP baseline **against the isolated mock only**,
Playwright, header checks. Supply chain: OpenSSF Scorecard, CycloneDX SBOM. Never upload the APK or
user data to a public service.

## Standards

OWASP ASVS 5.0.0 for the dashboard/API, MASVS/MASTG for the app, OWASP secure-coding principles
(secure by default, least privilege, defence in depth). Map findings to real CWE/CVE IDs only when
they are known; never invent one.

## Finding record

```
FINDING-0xx   title / component / file:line / affected version
category / CWE / CVE / severity / CVSS (only with the data to justify it)
exploitability / preconditions / observed vs expected
evidence (scanner + version + rule id, code path, data flow)
root cause / impact / affected assets and users
false-positive assessment / independent reviewer / confidence
fix (code + config) / regression tests / compatibility risk / release target / status
```

Statuses: `DISCOVERED → ANALYZING → CONFIRMED → FIXING → FIXED → TESTED → VERIFIED`, plus
`ACCEPTED_RISK`, `FALSE_POSITIVE`, `NOT_VERIFIED`, `BLOCKED`. `VERIFIED` requires a test or a review
that proves it.

## Priority

P0 confirmed exploit / severe leak / auth bypass / unauthorised command execution; P1 high-impact
API, MCP, cluster, storage or system-permission flaw; P2 medium weakness; P3 hardening.

## Hardening rules

Fix the cause, keep the change minimal, add a regression test with both the allowed and the refused
case, and check the side effects. No new production libraries without a proven need, no protocol or
data-format break without a migration plan, no fix applied to the live runtime.

## Release gate

A reusable gate that reports `PASS | FAIL | WARNING | NOT APPLICABLE | NOT VERIFIED` per check:
static analysis, secret scan, dependency scan, Android lint, Rust audit, SBOM, workflow security,
licence, release integrity, security regression tests. No single tool decides the release; confirmed
critical/high findings block it unless an exception is documented and approved.

## Documentation

Create or extend under `docs/security/`: `SECURITY-INVENTORY.md`, `THREAT-MODEL.md`,
`SECURITY-FINDINGS.md`, `DEPENDENCY-AUDIT.md`, `SECRETS-AUDIT.md`, `ANDROID-SECURITY.md`,
`API-SECURITY.md`, `MCP-SECURITY.md`, `CLUSTER-SECURITY.md`, `SUPPLY-CHAIN-SECURITY.md`,
`SECURITY-TEST-RESULTS.md`, `SECURITY-REMEDIATION-PLAN.md`. Quote secrets never — file and line
only, with redacted evidence.

## Tasks

`TASK-004-01` inventory + threat model · `02` auth/session/authorization review · `03` MCP scope and
project confinement · `04` command/file/path safety · `05` crypto and backup protection ·
`06` secrets and privacy · `07` Android surface · `08` dashboard/web · `09` cluster trust ·
`10` native/Rust · `11` dependencies + SBOM · `12` CI/release hardening · `13` isolated dynamic
tests · `14` regression tests for each fix · `15` release security gate.

## Acceptance

Inventory complete; every critical finding independently reviewed; fixes with tests; the gate wired;
unsolved items and unsafe-to-test areas listed; confidence stated; live services demonstrably
untouched.
