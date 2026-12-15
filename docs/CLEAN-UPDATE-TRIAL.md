# Clean-update trial — step-by-step checklist (for the owner, by hand)

Purpose: move the OnePlus from the installed 1.0.48 to a current build
carrying the telemetry aggregator, by clean uninstall + fresh install +
backup restore. The signing key changed, so an in-place update is
impossible (`INSTALL_PARSE_FAILED_UPDATE_INCOMPATIBLE` territory) — the
old build must be uninstalled first. **Do not skip the backup
verification in step 2.** No step here is executed by any agent session;
after step 8 the research session runs the aggregator end-to-end proof
(TASK-002-47) and reports it literally.

## Choice of install source (named, weighed)

**Chosen: the latest successful CI build artifact** (`phone-server-apks`
from the newest green `Build` run on `my-main`). Why: the published
v1.0.0 assets (tagged `ebfe15c8`, 2026-12-15) predate the telemetry
aggregator — they have no `telemetry_report` tool, so the proof that
must follow this trial could not run on them. The CI artifact carries
everything merged since (aggregator, wake listener+sender, Shizuku MCP
tools, alerts v1).

Costs of that choice, accepted deliberately:

- CI APKs are **debug-signed** (`build.yml` injects no release keystore;
  the fallback in `app/build.gradle.kts` is the debug key). When the
  next properly signed release publishes, installing it over this build
  will again require this same clean cycle — the `.psbackup` on shared
  storage makes that a repeat of these steps, not a loss.
- CI artifacts expire. Download the zip now and keep the extracted APK
  in Downloads until installed (step 5) succeeds.
- The v1.0.0 published assets remain the fallback if the artifact is
  gone: identical steps, but the aggregator proof then waits for the
  next signed release.

## Steps (1.0.48 dashboard wording; buttons quoted verbatim)

0. **Prepare.** Plug the phone in or charge above ~50%. Know your
   dashboard password. Free a little space if prompted later.
1. **Export the backup.** Open Phone Server → Dashboard → Settings →
   **Backup & restore**. Leave all four include checkboxes ticked
   (**Settings and identity**, **Module data**, **Media files**,
   **Database dumps**). Press **Save full backup…**, wait for the backup
   dialog to finish preparing, then save the file
   `phone-server-backup.psbackup` into **Downloads** (shared storage —
   this location survives the uninstall in step 4; anything inside the
   app's private folder would not).
2. **Verify the file exists.** Open your Files app → **Downloads** →
   `phone-server-backup.psbackup` is there and its size is **not zero**
   (note the size down: ______ MB). If the save dialog put it somewhere
   else, move/find it in shared storage (`/storage/emulated/0/...`) and
   note the folder. **Stop here if the file is missing or empty.**
3. **Turn off uninstall protection (only if it is on).** Dashboard →
   Settings → security/device-administrator card → turn the uninstall
   protection off and confirm. Equivalent Android path: Settings →
   Security & privacy → Device admin apps → Phone Server → turn off.
   (With the administrator active, Android refuses the uninstall in
   step 4.)
4. **Uninstall the old build.** Long-press the Phone Server icon →
   **Uninstall** → confirm. (Or Settings → Apps → Phone Server →
   Uninstall.) The `.psbackup` in Downloads is untouched by this; the
   app-private data (including cluster identity/pairings) is removed —
   that is expected, the restore brings settings and module data back,
   and cluster re-pairing is redone afterwards if you use it.
5. **Get the new APK.** On any browser: GitHub → `phone-server` repo →
   **Actions** → the latest **Build** run on `my-main` with a green
   success → scroll to **Artifacts** → download **phone-server-apks** →
   unzip → inside `full/release/` take the APK whose name contains
   `arm64-v8a` and `release` → put it in Downloads. (If you use SAI:
   turn **Sign APKs OFF** first — re-signing caused
   `INSTALL_PARSE_FAILED_NO_CERTIFICATES` on 1.0.47; the system installer
   is the safe path.)
6. **Install.** Tap the APK in Downloads → **Install** → **Open**.
   Answer the first-launch permission prompts (notifications, files as
   asked). If the dashboard asks you to set a password, set the same one
   as before; the restore in step 7 brings the saved settings back.
7. **Restore.** Dashboard → Settings → **Backup & restore** →
   **Restore from a file…** → choose
   `Downloads/phone-server-backup.psbackup` from shared storage. Wait
   for it to finish: missing modules are installed, their data is put
   back, and the server restarts (the dashboard may reload several
   times — normal). If databases come back as dumps only, press
   **Import the SQL dumps** in the same pane afterwards.
8. **Verify.** (a) Modules page: your previous apps are installed and
   running again (AdGuard, Forgejo, Gitea, MariaDB, OpenCode…).
   (b) Open the vault directly: append `#vault` to the dashboard
   address → the vault page lists your entries → tap **Reveal** on a
   signing entry and confirm the value appears → hide it again.
   (c) Log in with your previous dashboard password.
9. **Stop and report.** Tell the monitoring session:
   “installed + restored + vault OK” (plus anything that deviated).
   Then, and only then, the research session runs the aggregator proof
   (signed `telemetry_report` → resend → duplicate by fingerprint →
   summary appears → monitoring wake path) and reports ids/counters
   literally (TASK-002-47).

## If something fails

- Install refused with a signature error: you are installing over a
  leftover of the old build — uninstall fully (step 4) and retry step 6;
  make sure SAI/other installers are not re-signing (step 5).
- Restore does not find the file: it must be in shared storage the
  picker can read (step 2 location) — app-private paths are invisible
  after a fresh install by design.
- Vault empty after restore: the backup's **Settings and identity**
  checkbox matters; if it was unticked in step 1, re-export from the old
  build is impossible after uninstall — restore the `.psbackup` you do
  have and re-enter secrets manually (they were shown once at creation).
