# Release signing key — where it lives and how to recover it

The release APKs are signed with one long-lived key. Every installed Phone Server
(device-admin app included) only updates in place while the signer stays the same, so
this key is the app's identity. Losing it means a new key, a forced uninstall/reinstall
on every installed phone, and a backup restore — never lose it silently.

## Where it lives today

- **GitHub Actions secrets** on `mecheri-abdellatif-dz/phone-server` (write-only: the
  values cannot be read back through the API):
  `HOMEDROID_KEYSTORE_B64`, `HOMEDROID_KEYSTORE_PASSWORD`, `HOMEDROID_KEY_ALIAS`,
  `HOMEDROID_KEY_PASSWORD` (created 2026-12-05). `release.yml` reads them in the order
  `PHONE_SERVER_*` → `PHONESERVER_*` → `HOMEDROID_*`. **These names are frozen** — a
  branding sweep once dropped the `HOMEDROID_*` fallback and the v1.0.48 tag run died
  at "Build signed APKs" (see `docs/BRANDING.md` item 13). Renaming the secrets needs
  the maintainer to re-enter the values; there is no API path around that.
- The certificate in every release so far: subject
  `C=DZ, OU=Fork, O=Homedroid, CN=Mecheri Abdellatif`, valid 2026-12-05 → 2054-04-22,
  SHA-256 `5dde3d131794e586c5502daa090a2ad9ca1c9b231a383de68350bddc3e2914c9`.
  Verify any published APK with `python3 tools/apk-cert-sha256.py app.apk`; the release
  workflow asserts this pin after publishing (see the "Assert release completeness and
  signer" step in `.github/workflows/release.yml`).

## What the owner still has to do (once)

Export the keystore from its original creation place and store **two offline copies**
(password manager secret + one encrypted backup the maintainer controls), then record
only the location ("password manager, vault X, item Y") — never the password — in this
file. On 15 December 2026 the keystore was **not found on the inspected machine**; until
an offline copy exists, the GitHub secret is the only copy and deleting or rotating that
secret breaks in-place updates for every install.

## If the key is ever lost

1. Generate a new keystore and new `PHONE_SERVER_KEYSTORE_*` secrets (the workflow
   prefers them), and update the pinned fingerprint in `release.yml` in the same change.
2. Existing installs cannot update over the old signature: users must uninstall and
   reinstall, then restore their backup (the app's backup/restore covers settings and
   module data; Android permissions must be re-granted — the permissions tour is the
   guided path).
3. Cluster pairing certificates are separate per-phone identities and are not affected
   by the release key change itself, but reinstalled phones re-pair as needed.

## Rules

- Never print, log, commit or copy the keystore or its passwords anywhere but the
  password manager. CI decodes it only into `$RUNNER_TEMP` and deletes it in the same step.
- Never rename the Actions secrets in a sweep. `release.yml` and the secret names are
  out of scope for branding work (`docs/BRANDING.md`).
- Changing the pinned fingerprint is a deliberate, reviewed act: it means a new signer.
