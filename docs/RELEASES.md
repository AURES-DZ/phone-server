# Releases and automation policy

## Batch releases, do not ship every commit

A release is built only when **one** of these is true:

- at least **5 commits that touch `app/src/main/` or `native/`** since the last tag,
- a **critical fix** (security, data loss, a feature that stopped working),
- the maintainer explicitly asks for one.

Small documentation, test-only or translation commits ride along with the next batch; they
never trigger a release by themselves. This keeps the GitHub API and the release page quiet,
which matters because the account already had Actions suspended once.

Check what is pending with:

```sh
git log --oneline "$(git describe --tags --abbrev=0)"..HEAD -- app/src/main native
```

## Why the account was suspended, and how to keep it that way

GitHub disabled Actions on the repository (the API still says `enabled: true`, but dispatch
returns `422 Actions has been disabled for this repository`). The usual cause is automated
churn: many branches, pull requests and tags created by a bot in a short time.

Rules from now on:

- **No per-commit releases.** Follow the batch rule above.
- **No bot-created pull request storms.** Automation opens at most one pull request at a time
  and leaves it alone while it is open.
- **No scheduled job more often than daily.** Nothing else is scheduled.
- **Releases are built and published manually** (see below) until Actions is restored. This
  also means the API sees a handful of requests per release, not per commit.
- Prefer **one organisation or account** with a normal, human-like activity pattern over
  creating repositories or releases in bulk.

## Building and publishing without Actions

The release workflow is `.github/workflows/release.yml`, but it cannot run while Actions is
disabled. The local fallback is:

```sh
dist/build-release.sh            # signed APK, refuses a debug-signed build
gh release create vX.Y.Z dist/release-X.Y.Z/*.apk dist/release-X.Y.Z/SHA256SUMS \
  --title "Phone Server X.Y.Z" --generate-notes --latest
```

`dist/build-release.sh` signs with the maintainer key (`CN=Mecheri Abdellatif`) and fails if the
APK is not signed with it, so a debug build can never be published by mistake.

## Creating the organisation (manual, web only)

Creating an organisation needs the `admin:org` scope, which the local token does not have:

1. <https://github.com/account/organizations/new> → Free plan.
2. Name it (for example `mecheri-labs`), use the maintainer's e-mail for billing.
3. **Settings → General → Danger Zone → Transfer** on the repository, to the new organisation.
4. Re-add the repository secrets there: `PHONE_SERVER_KEYSTORE_B64`, `PHONE_SERVER_KEYSTORE_PASSWORD`,
   `PHONESERVER_KEY_ALIAS`, `PHONESERVER_KEY_PASSWORD`, `SYNC_TOKEN`.
5. Change `REPO` in `Updater.kt` to the new `owner/name`, and release once from there.

## Shipped

- **1.0.1** — restored the control panel after the rebrand corrupted the CSRF header/ids/paths; whole-server one-file backup that reinstalls modules and restarts on restore.
- **1.0.2** — emergency & recovery (safe mode, reset panel layout, pre-update settings snapshot, restore, update-to-latest) from the dashboard and MCP; Solver card fits phones; user-facing text is Phone Server.
- **1.0.3** (CI) — on-phone AI runtime (`llama-runtime-<abi>.tar.gz` + `assets/llama-runtime.json`) built and shipped by `release.yml`; runtime downloaded from this repo.
- **1.0.4** — developer workspace over MCP for OpenCode (`list_projects`, `list_project_files`, `read_project_file`, `write_project_file`, `apply_patch`, `search_project`, `run_command`, `git`), optional shared projects folder; automatic `<name>.home.arpa` rewrites for tailnet devices in AdGuard.
- **1.0.5** — MCP resources + prompts, AdGuard encrypted DNS (HTTPS admin + DoH + DoT 853), write settings/update preferences over MCP, Prometheus and Grafana modules.
- **1.0.6** — update card shows prose release notes; choose-where-to-save for backups and per-app exports; AdGuard encrypted DNS moved into the AdGuard card with raw-TCP DoT on 853; `docs/ROADMAP.md` feature ledger.
- **1.0.7** — high availability across the cluster: leader election, automatic promotion, cluster picker, MCP `ha_status`/`set_ha`.
- **1.0.8** — power & app use (four profiles, UsageStats, force-stop/open), optional Shizuku bridge for shell actions and silent updates, backup progress + save flow, dock status strip, module categories, Ntfy/Memos/Radicale/Gonic/vnStat, MCP power/app/Shizuku/backup tools, encrypted DNS certificate fallback via the Tailscale LocalAPI, Grafana startup fixed.
- **1.0.9** — encrypted DNS on Android: tailscaled has no LocalAPI cert route in Android builds, so the app now reuses the certificate tailscaled caches for HTTPS Serve (with a Serve warm-up and key/certificate validation) instead of relying on `tailscale cert`.
- **1.0.10** — encrypted DNS port collision fixed: AdGuard's DoT moved to 8854 because the app's own DoH listener owns 8853, and the status now checks both HTTPS and DoT. Verified on the phone with a real DoH query and a TLS 1.3 DoT handshake.
- **1.0.11** - Phone control moved out of Settings into its own page under Devices, with a phone-fit Shizuku card and Open/Grant/Re-check/guide actions; in-dashboard setup guides for the 1.0.8-1.0.11 features; MCP now shows the real Tailscale `.ts.net` address instead of a placeholder, and `run_command` defaults to `scratch` and accepts `timeout`.
- **1.0.14** — optional device administrator (lock, erase, reset password; device-owner check) from the dashboard and MCP, project-scoped MCP tokens stored as hashes, an `opencode` tab in the MCP card with its config and last-call status, LAN naming with default-gateway discovery and `<name>.home.arpa` rewrites, opt-in single-active HA that stops follower copies and restores them, Forgejo as an optional module, and Arabic/Portuguese for the new dashboard copy.
- **1.0.13** - Package renamed to `dev.phoneserver` (breaking: backup→uninstall→install→restore required), Updates becomes its own System page and lists installed module updates with What's new (and says when a local build is newer than the public release), working sidebar language picker (English/العربية/Português) with Arabic RTL phase 1, author credit labelled "Maintained by" in the sidebar, dock, home screen and About, installed modules lead the Apps list, cluster remembers alternate peer addresses and recovers moved phones, and module toggles keep the page scroll and focus in place.
- **1.0.12** - De-crowded navigation with one remembered accordion group, Settings split into Server/Appearance/Updates/Backup/Recovery tabs, module categories driven by `apps.json` in both the dashboard and the Android app library, and a Direct Share page cleanup (brand, single file picker, selection summary, always-available invitation fallback, truthful LAN-only note).
- **1.0.47** — module **Open** follows each module's real admin URL (AdGuard HTTPS 8443 over the tailnet name), AdGuard device naming works again over TLS, project MCP tokens are confined to their folder on disk, Gitleaks and `cargo audit` run in CI, and the desktop `serde_json` advisory is fixed.

## Features still to build

Kept here so they survive across sessions:

- **Arabic coverage for the web dashboard, website and guide pages**: the Android app and the new
  dashboard cards are translated; page bodies, the site and the guides still need Arabic and a
  full RTL/phone-fit pass.
- **Two-phone HA validation**: single-active start/stop and its short failover outage are
  implemented and unit-tested; the run with both phones is still to do (`docs/HA-TESTING.md`).
- **Website deployment**: GitHub Pages must be enabled for the repository; site changes are in
  git and deploy from `my-main` when the Pages workflow runs.