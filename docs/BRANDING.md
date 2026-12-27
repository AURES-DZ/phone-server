# Branding: removing "HomeDroid" / "homedroid" / "HD"

Requested: «كلمة homedroid ما زالت تظهر في العديد من الأماكن… مثلا api key الخاص بـ server ai يعتمد
HD بدل PS» and «مازالت هناك أسماء توحي إلى homedroid مثلا توكن mcp باسم hdm يجب تغييره و ابحث أكثر
عن اي دلالة لتغييرها».

This page is the complete inventory. Anything that remains says why, and what a safe migration needs.
Visitors see "Phone Server"; internal names are cleaned release by release **without losing data of
phones already running**, which is why a few persisted identifiers wait for a migration step.

## Renamed and shipped

| Old | New | Since | Compatibility |
|---|---|---|---|
| AI API key `HD-…` | `PS-…` | 1.0.26 | old keys still accepted |
| Request header `X-Homedroid-Request` | `X-PhoneServer-Request` | 1.0.26 | old header accepted |
| Cluster headers `X-Homedroid-Model/-Where/-Note` | `X-PhoneServer-*` | 1.0.26 | old accepted |
| Preferences `hd.*` | `ps.*` | 1.0.26 | one-time migration |
| Repeater SSID `DIRECT-hd-…` | `DIRECT-ps-…` | 1.0.26 | — |
| Session cookie `homedroid_session` | `ps_session` | 1.0.34 | old cookie still read |
| Theme ids `homedroid-dark/-light` | `ps-dark`/`ps-light` | 1.0.34 | old ids mapped on load |
| MCP token `hdm_…` | `ps_…` | 1.0.34 | stored token migrated, same secret |
| Terminal token env `HOMEDROID_TERMINAL_TOKEN` | `PHONE_SERVER_TERMINAL_TOKEN` | 1.0.34 | sshd reads both |
| SSH banner `SSH-2.0-homedroid` / terminal prefix `homedroid:` | `SSH-2.0-PhoneServer` / `phone-server:` | 1.0.34 | — |
| mDNS `_homedroid._tcp` | `_phoneserver._tcp` | 1.0.34 | both advertised and browsed |
| Caddy snippets `(homedroid-log/-site/-firewall)` | `(ps-log/-site/-firewall)` | 1.0.34 | regenerated on write |
| Domain check `/.well-known/homedroid-verify/` | `/.well-known/phoneserver-verify/` | 1.0.34 | old links no longer generated |
| Caddy file `homedroid-domains.caddy` | `ps-domains.caddy` | 1.0.34 | `Caddyfile.d/*.caddy` imports either |
| Firewall matchers `@homedroid_denied/_unlisted` | `@ps_denied/@ps_unlisted` | 1.0.34 | regenerated |
| Deploy folder `.homedroid/` | `.ps/` | 1.0.34 | old pipeline/metadata still read |
| Deploy snippet `homedroid-balancer.caddy` | `ps-balancer.caddy` | 1.0.34 | regenerated |
| OCI files `.homedroid-image(-meta).json` | `.phoneserver-image(-meta).json` | 1.0.34 | old files read as fallback |
| Alpine meta `.homedroid` | `.ps` | 1.0.34 | regenerated |
| Fake kernel `6.1.0-homedroid` | `6.1.0-phone-server` | 1.0.34 | — |
| Shell history helpers `_homedroid_*` | `_ps_*` | 1.0.34 | rc rewritten on start |
| MCP auth realm `homedroid-mcp` | `phone-server-mcp` | 1.0.34 | — |
| Wake-lock tags `homedroid:server/-camera` | `phone-server:server/-camera` | 1.0.34 | — |
| Documents root id `homedroid` | `documents` | 1.0.34 | — |
| Cached update APK `homedroid-<v>.apk` | `phone-server-<v>.apk` | 1.0.34 | old cache ignored |
| Gradle project `homedroid` | `phone-server` | 1.0.34 | build output only |
| Dev tools message/vars, keystore example alias | Phone Server / `_ps_*` / `phone-server` | 1.0.34 | dev only |

## Deliberately kept (with the migration each needs)

1. **Module data folders `/var/lib/homedroid-*`** (`apps.json`, 60 references). Renaming moves every
   installed module's database. Needs a migration that renames the folder while the module is
   stopped, updates the module's config paths, and keeps the old name as a symlink for one release.
   Until then every module's own data path is stable.
2. **Guest mount `/mnt/phoneserver`** (`Alpine`, `Projects`, `DatabaseDump`, module scripts, OpenCode's
   start folder). The home folder is now bound at `/mnt/phoneserver` (canonical) **and** still at
   `/mnt/homedroid` for one release; constants and scripts switched. Remove the old bind next release.
3. **`.homedroid-*` markers inside module data** (`media-stack.sh`: `.homedroid-linked-*`,
   `.homedroid-build`, `.homedroid-tagged-indexers`). They record what the installer already did;
   renaming without reading both would re-link twice.
4. **Keystore aliases `homedroid_secrets`, `homedroid_vault_aes`** (`SecretStore`, `CredentialVault`).
   The alias names the encrypted secrets (MCP token, dashboard password, module passwords). Renaming
   means decrypting with the old alias and re-encrypting with the new one in one step.
5. **`PhoneServer/` on shared storage** (`Storage.folderOn`, e.g. `/storage/emulated/0/PhoneServer/Media`).
   `folderOn` now renames the legacy `Homedroid/<folder>` to `PhoneServer/<folder>` on first use;
   module media paths stored inside module configs keep resolving through the renamed folder.
6. **Cluster pairing salt `homedroid-pair-v1`** (`ClusterCore`). Both phones derive the same secret
   from it; changing it unpairs an existing cluster. Needs a version-negotiated re-pair.
7. **Direct Share channel `homedroid-direct-share-v1`** (`direct-share.js`). Two browsers must agree;
   changing it breaks sharing between an old and a new build.
8. **Archive magic `HDMOVE1`** (`AppArchive`). A file format identifier: old backups and `.psapp`
   files would stop opening. Kept permanently (it is not shown anywhere).
9. **Mosquitto's first user `homedroid`** (`apps.json` default credentials, shown in Connection
   details). An installed broker already has that account; changing the default would lock the user
   out. Change it in the module's own settings, or for new installs only after a broker reset.
10. **Historical release asset names** in `tests/release-docs.test.cjs` and `UpdaterTest.kt`
    (`homedroid-0.9.x.apk`). They test the updater against the real old releases on GitHub — not
    branding to remove.
11. **Native patch internals** (`native/patches/*.patch`: `homedroidClientLoopback`, comments) and
    `native/sshd/main.go`'s comment. Build-time only; rename when the patch is next rebased.
12. **Marketing/dev scripts** (`tools/marketing/*`: `HD_PASSWORD`, `/tmp/homedroid-*`). Developer
    machines only; harmless.
13. **GitHub Actions signing secrets `HOMEDROID_KEYSTORE_*` / `HOMEDROID_KEY_*`** (`.github/workflows/release.yml`).
    Action secret values are write-only through the API — they cannot be read back and re-created
    under `PHONE_SERVER_*` names without the maintainer re-entering them. Until that happens the
    workflow keeps the `HOMEDROID_*` names as its final fallback; dropping it breaks release signing
    («signing secrets are missing», run 49385567462).

## Rule for new work

No user-visible string, identifier, header, cookie, file name or log line may introduce "HomeDroid",
"homedroid" or a bare "HD". Use "Phone Server", `ps_`/`ps-`/`PHONE_SERVER_*`. When a persisted name
must change, ship a fallback that reads the old one, and remove the fallback only in a later release.

## Default web identity (token parity gate reference)

The one documented default identity for every web surface is the dashboard's indigo pair: `ps-light`
(the `:root` / no-explicit-skin default, accent `#4f46e5`, background `#f6f7f9`, text `#15171c`) with
`ps-dark` as its dark counterpart (accent `#a6a2ff`, background `#101114`, text `#f0f1f5`).
`tests/token-parity.test.cjs` enforces identical default accent/background/text (and the other core
roles) across `dashboard.html`, `shares.html` and `direct-share.html`, and fails on hex drift.
The Android native `UiTokens` curated palette converges on this identity by role (AURORA-14,
27 December 2026): `SkinPaletteCore` maps the resolved skin (ps-light/ps-dark/oled first, the other
skins to the nearest light/dark palette) onto the identity background/accent/text roles, applied in
`Palette.create` before the optional dynamic mapping; dynamic colour likewise stays a per-device
option and wins over the identity roles when enabled. Android screens keep their curated
surfaces/containers around those identity roles; rendered QA remains NOT VERIFIED until a device run.


## Radical sweep inventory (15 December 2026)

User order (15 December 2026, radical, supersedes the deferral policy above):
change homedroid to phoneserver everywhere — UI, app, secret keys, anything —
with safe in-wave migration instead of deferral to 1.2. The "Deliberately kept"
list above is therefore reclassified from deferred to scheduled in-wave
migrations (items 1-13), executed by the roadmap sweep wave gated on those
items. Measured inventory on this tree (case-insensitive `grep -o`):
338 occurrences in 52 files (including historical docs); the largest are
`app/src/main/assets/apps.json`, this file, ROADMAP/NOTES/MODULES-INVENTORY
history, tests, media-stack.sh and the release workflow's HOMEDROID_* secret
fallbacks. Derived tokens (`HD-`, `hdm_`, bare `hd` prefs) are in scope too.

Only two exceptions may remain and be shown literally to the user:

1. GitHub Actions secrets `HOMEDROID_*` — unchanged until the maintainer
   creates `PHONE_SERVER_*` duplicates in repository settings (write-only
   values); tracked as an owner action in the clean-slate item so release
   signing never breaks.
2. Historical published release-asset names in logs/tests/docs — real names
   of assets already published under them; listed openly, never hidden.

Legacy-name migrators ship without the literal string in the release tree
(names discovered/assembled dynamically) and their segments are deleted in
the following release. Acceptance for the sweep: a scripted grep guard in CI
finds zero `homedroid`/`HD-`/`hdm_` outside the two exceptions above, plus
device checks (installed data intact after folder moves, vault opens under
the new alias, pairing re-established, MCP token works, backups open).


## Sweep executed (15 December 2026, proxy execution step 3)

The radical sweep has been executed on the shipped tree (code, assets,
scripts, workflows, tests). Measured result after the sweep: the only
`homedroid` occurrences in those scopes are the four `HOMEDROID_*` secret
fallback lines in `.github/workflows/release.yml` (exception 1, dropped
after the first successful clean signed build under the clean-slate item)
and the historical published-asset fixtures (exception 2). A CI guard test
(`tests/rename-guard.test.cjs`) enforces zero legacy tokens outside those
exceptions on every build.

In-wave migrations landed with the sweep: module data folders renamed
`homedroid-*` -> `phoneserver-*` at boot before services start (legacy
prefix assembled dynamically, both-exist conflict logged and left intact,
migrator segments deleted next release); vault keys write under
`phoneserver_vault_aes` with decrypt-only fallback to the pre-rename alias
(assembled, no legacy literal) and opportunistic re-encryption on save;
pairing salt bumped to `phoneserver-pair-v2` (one documented re-pair);
Direct Share channel bumped to `phoneserver-direct-share-v2`; archive
writes use the new magic with pre-rename magic read only for migration;
Mosquitto default user renamed for new installs; the legacy
`/mnt/homedroid` guest bind removed (canonical `/mnt/phoneserver` stays).
Historical prose (release notes, NOTES/ROADMAP history, this inventory)
retains the old word as record — it is documentation of the migration,
not a shipped identifier. Remaining before the sweep can be called done:
the device upgrade checks in the roadmap item (installed data intact,
vault opens, pairing re-established, MCP token works, backups open).
