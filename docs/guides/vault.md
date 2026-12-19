# Credential Vault

*Keep the passwords Phone Server's modules and tools need encrypted on your phone, out of config files and screenshots.*

The **Vault** page (System → Vault in the sidebar) is secure storage for module passwords and API keys. It is built into Phone Server: no account, no extra module, no separate network service. Each password is encrypted with a key that lives in the Android Keystore, so the stored entries alone are useless on another phone.

## What the vault stores

Each entry has:

| Field | Meaning |
|---|---|
| ID | A unique name, used by the list and the API. |
| Module | The module or app the credential belongs to. Empty is shown as `general`. |
| Label | What the list displays. Falls back to the ID. |
| Username | Optional. |
| Password | The secret, encrypted before it is stored. |
| Updated | When the entry was last saved. |

Entries are a flat list: no folders, tags, sharing or autofill.

On disk, entries live in the app's private `vault_meta` preferences as `entry.<id>`. The password field is encrypted with AES-GCM (256-bit key, alias `phoneserver_vault_aes` in the Android Keystore); the key never leaves the phone and cannot be exported. Listing entries returns only the metadata above. A password is decrypted only when you press **Reveal**.

## Protection

The page describes the vault as protected by biometric authentication. What is actually enforced:

- **Encryption at rest:** the Keystore key encrypts every stored password.
- **Phone app:** the optional app lock (Settings → App lock) asks for a 4–8 digit PIN, and offers fingerprint or face when you turn on biometric unlock. The lock screen covers the app again after it has been in the background for the configured time (60 seconds by default).
- **Web dashboard:** protected by the dashboard password. Use HTTPS (Tailscale Serve or a tunnel) when you reach it from outside your home network.
- The Keystore key is not set to require user authentication for each use, and the web dashboard does not show a separate biometric prompt on each Reveal. The protection is the app/dashboard sign-in around the vault.
- Treat an unlocked phone or an open dashboard session as access to the vault.

## Add a credential

From the web dashboard: **Vault → Add Credential**. Five prompts follow:

1. A unique **ID** (required; cancelling stops here).
2. **Module/app name** (optional, defaults to `general`).
3. **Display label** (defaults to the ID).
4. **Username** (optional).
5. **Password** (required; an empty password saves nothing).

The server also refuses a request without an ID or without a password (HTTP 400). The list refreshes after saving.

From the phone app: **Settings → Credential vault → Add credential**, with Module, Label, Username and Password fields. The ID is generated from the label (or the module when the label is empty), lowercased with runs of other characters turned into dashes, and suffixed `-2`, `-3`… if it is already taken.

## Stored Credentials

Each saved entry is a card with the label (or ID), a module badge, the username (or "No username") and the last update time. Two actions:

- **Reveal** decrypts that one password and shows it in a dialog. **Copy** puts it on the clipboard; **Done** closes it. Anything on the clipboard can be read by other apps, so clear it if that matters.
- **Delete** asks for confirmation first. Deleting cannot be undone.

The phone app shows the same list under Settings, with Copy and Delete in the entry sheet.

## Backup and restore

- Whole-server backups include the vault. Because the Keystore key is deleted if the app is uninstalled, the backup carries the entries in a migration payload, and a restore re-encrypts them under the current key.
- A `.psbackup` already holds SSH and Tailscale keys and password hashes, so treat it as secret and keep it somewhere safe.
- Uninstalling Phone Server destroys the Keystore key: without a backup, the encrypted entries cannot be recovered.

## Vault vs Vaultwarden (Bitwarden)

These are two different things with similar names.

| | Credential Vault | Vaultwarden module |
|---|---|---|
| What it is | A page built into Phone Server | A separate installable module: a Bitwarden-compatible password manager server |
| Who uses it | You, in the Phone Server dashboard or phone app | Official Bitwarden apps (Android, iOS, desktop, browser extension, CLI) |
| Accounts | None: one list, protected by the app/dashboard sign-in | Accounts with a master password and a web vault |
| Network | No listening service | Runs on `127.0.0.1:8000` and needs an HTTPS route for Bitwarden clients |
| Data | Keystore-encrypted entries, included in Phone Server backups | Its own database, keys and attachments in `/var/lib/vaultwarden` |
| Features | ID, module, label, username, password; reveal and delete | Full password manager: sync, sharing, attachments, browser autofill |
| Use it for | The handful of passwords Phone Server itself needs | Your personal passwords across devices |

Keep Phone Server's own module and tool credentials in the Vault. Keep your personal vault in the Vaultwarden module (see the [Vaultwarden guide](vaultwarden.md)) and connect the official Bitwarden apps to it.

## Limits

- No autofill, browser extension, sharing or folders; it is not a replacement for a personal password manager.
- Entries are not a cluster-wide service: they travel with a Phone Server backup and restore.
- The list shows metadata to anyone who can open the page; only the passwords are encrypted.

## Troubleshooting

| What you see | What it means |
| --- | --- |
| "Missing password" (HTTP 400) | Enter a password when adding the entry. |
| "Missing id" (HTTP 400) | The ID is required and cannot be blank. |
| "Entry not found" on Reveal | The entry was deleted, or the ID is wrong. |
| Entries disappeared after reinstalling | The Keystore key went with the old install. Restore a backup. |
| Reveal shows nothing | The entry cannot be decrypted on this install; restore it from a backup. |
