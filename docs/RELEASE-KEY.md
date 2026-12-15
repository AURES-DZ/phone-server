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
  SHA-256 `1995e571e0f58819bb903f860084974b2896b499dedae89b7e52a83628c54b1c`.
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

## Clean-slate key (15 December 2026)

The operative signing key is the master PKCS#12 key generated on the
owner's device via openssl (subject `C=DZ, CN=Mecheri Abdellatif,
O=Mecheri Abdellatif`, fingerprint `19:95:E5:71:E0:F5:88:19:BB:90:3F:86:00:84:97:4B:28:96:B4:99:DE:DA:E8:9B:7E:52:A8:36:28:C5:4B:1C`,
valid until 2056-12-07), transferred by the maintainer into the
`PHONE_SERVER_KEYSTORE_*` GitHub secrets (alias `mecheri-signing`).
No keystore material or password ever enters this repo. The legacy
`HOMEDROID_*` secret fallbacks in release.yml are dropped only after the
first successful clean signed build under the new key.
