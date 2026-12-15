# New features, explained (1.0.8 - 1.0.14)

This guide explains the features added after 1.0.7 — what each one does, when it helps, what it
needs, and how to check that it is working. It is written for the person using the phone, not for
the developer.

## Before you start

- Check the version for the feature you want: this guide covers 1.0.8 to 1.0.14, and some sections
  note a specific version in their heading.
- Read the **What it needs** note under each feature. Some features need Shizuku or a one-time ADB
  grant, Usage Access, or a signed-in control panel session and an HTTPS address.

## Power profiles

**What it does:** chooses how aggressively the phone saves power while it stays a server. The four
profiles are:

| Profile | Standby dimming | Brightness | Android battery saver | Fixed performance |
|---|---|---|---|---|
| Ultimate | 60 min | 100% | off | on |
| Balanced (recommended) | 10 min | unchanged | off | off |
| Battery saver | 5 min | 60% | on | off |
| Maximum saver | 2 min | 35% | on | off |

**When to use it:** Ultimate while the phone is charging or when a module must never wait;
Balanced for normal use; Battery saver or Maximum saver on a small battery or during a power cut.

**What it needs:** the brightness, battery-saver and performance toggles need Shizuku or a one-time
ADB grant. Without it, the control panel still dims the screen, but Android's own power settings
are left alone.

**How to check it:**

1. Open **Phone control** (sidebar → Devices).
2. Pick a profile. The phone applies it immediately.
3. Change the brightness in the table above and confirm the screen follows.

## App use and screen time

**What it does:** lists installed apps with their screen time and last use, and lets you force-stop
an app or open it. It uses Android's UsageStats, so the numbers cover the whole phone, not only
Phone Server.

**When to use it:** find what is draining the battery, stop a misbehaving app, or open an app that
has no control panel card.

**What it needs:** Usage Access for Phone Server. The control panel links to the Android screen;
grant it once. Force-stop works directly; opening an app may need Shizuku on newer Android
versions.

**How to check it:**

1. Open **Phone control → App use**.
2. Confirm the list fills within a few seconds.
3. Use an app, then confirm the screen-time totals change.

> 💡 Tip: If the list is empty, grant Usage Access.

## Shizuku (optional)

**What it does:** gives Phone Server a shell-level bridge for actions Android does not expose to
normal apps: silent APK updates, some power toggles, and a few device commands. It is optional and
every feature that uses it has a fallback.

**When to use it:** you want silent updates or the power-profile toggles without connecting ADB.

**What it needs:** the Shizuku app installed, Shizuku started after each reboot, and the permission
granted to Phone Server. Shizuku itself uses wireless debugging on Android 11+; no root is needed.

**How to check it:**

1. Open **Phone control → Shizuku**. It should say **Connected** and show a version and UID.
2. If it says **Stopped**, press **Open Shizuku**, start it, then press **Check again**.
3. If it says **Permission needed**, press **Grant permission**.

> 💡 Tip: On Android 13+ the Open button may post a notification instead of jumping to the app;
> tap that notification.

## Backups and save-where

**What it does:** one-file backup of the server (settings, app data, databases where supported) with
a live progress percentage, and a dialog that lets you choose the folder before the backup starts.
Restoring the file does not require registering the phone again.

**When to use it:** before an update, before deleting an app's data, or when moving to another
phone.

**What it needs:** free storage for the backup plus the original data. Large libraries can take a
while; keep the app open or the server in the foreground.

**How to check it:**

1. Open **Settings → Backup & restore**.
2. Press **Save full backup…**.
3. Choose a folder and watch the percentage.
4. After it finishes, confirm the file appears in the folder you chose.
5. Restore it on a test phone before relying on it.

## Dock status strip

**What it does:** a small strip on the dock screen that shows the state of the server without
opening the control panel:

- **Blinking orange:** an update is available.
- **Green:** everything is current.
- **Red:** the last update or check failed.
- It also shows download and backup percentages, the cluster size, and whether this phone is the
  HA leader.

**When to use it:** the phone is on a stand and you want a glanceable status.

**What it needs:** the **Kiosk** layout (Settings → Appearance → Customize…). Updates still work
normally without it.

**How to check it:**

1. Choose Kiosk.
2. Trigger **Check for updates** in the control panel.
3. Confirm the dot blinks orange if an update exists and turns green after it is installed.

## Navigation groups, Settings tabs and the Updates page

**What it does:** the sidebar and split layouts keep one navigation group open at a time (Apps,
Storage, Network, Devices, AI & automation, System). Opening a page expands its own group and the
choice is remembered. Settings has four tabs — Server, Appearance, Backup and Recovery — each with
an address such as `#settings/backup`. **Updates** is a separate page under System, so the update
pills and the menu open it directly instead of passing through Settings.

**When to use it:** when the sidebar feels long, when you only need one part of Settings, or when a
release is waiting and you want to read its notes and install it in one tap.

**What it needs:** nothing. The layout works at phone widths and in every control panel shell.
Old `#settings/updates` links still open the Updates page.

**How to check it:**

1. Open two pages in different groups. The previous group should collapse.
2. Open **Settings** and switch tabs with the mouse or arrow keys.
3. Reload the page. The address keeps the same tab.
4. When an update is available, tap the pill in the sidebar or the sparkle icon at the top. You
   should land on **Updates** immediately.

The author credit is in **Settings → Server → About**, not in the sidebar or the update card.

## Module categories and installed-first ordering

**What it does:** groups the module catalog and the Android app library by the `category` declared
for each app in `apps.json`. With no filter active the control panel shows an **Installed** group first,
then category headings for the apps that are not installed; the existing category filter and search
still narrow the list, with installed apps sorted first. The Android library uses the same category
order and hides a heading when its cards are filtered out.

**When to use it:** the catalog has 24 apps and you want to find media, networking, productivity or
developer tools quickly, you just installed something and want it at the top next to **Update all**,
or you want the phone app and the control panel to agree.

**What it needs:** nothing. A missing or unknown category falls back to **Other apps**.

**How to check it:**

1. Open **Modules** and the Android Apps screen. Both should show Media, Home & automation, Files,
   Developer & monitoring, Security & passwords and Mail in the same order.
2. Install any app. It should move into the **Installed** group at the top.
3. Choose a category in Modules and confirm the cards match.
4. Clear the category to see the grouped headings again.

## Direct Share display and invitations

**What it does:** shows one **Choose files** control, the selected file count or name, and a
**Create invitation** button. Invitation links are the fallback when the other browser is not
listed, including over Tailscale where LAN discovery is intentionally unavailable.

**When to use it:** sending a file to a browser that is not on the same private LAN, or when the
device list stays empty.

**What it needs:** creating an invitation needs a signed-in control panel session and an HTTPS
address. Opening an invitation needs neither. Plain HTTP still works for LAN discovery on a
trusted network.

**How to check it:**

1. Open `/share/` and confirm the Phone Server title and one file picker.
2. Create an invitation and open the link in another browser.
3. Confirm the LAN-only note is informational, not an error, and **Open dashboard** appears when
   sign-in is required.

## Encrypted DNS (HTTPS, DoH and DoT)

**What it does:** AdGuard Home serves its admin UI and DoH over HTTPS on port 8443 and DoT on port
8854 inside the phone. When Tailscale is set to **Serve (tailnet)**, Tailscale Serve publishes them
on the tailnet name: HTTPS and DoH on 443, DoT on 853. In **Funnel** mode the control panel is public but
those 443/853 mappings are not installed; reach DoH and DoT directly at 8443 and 8854 on the phone's
tailnet address. The certificate is the one Tailscale issues for the phone's `.ts.net` name.

**When to use it:** you want DNS filtering to keep working on the tailnet without a browser warning,
and you want DoH/DoT profiles for phones and laptops.

**What it needs:**

- HTTPS Certificates enabled for the tailnet in the Tailscale admin console.
- Tailscale running in **Serve (tailnet)** mode.
- AdGuard Home installed and running.

**Why `tailscale cert` reported 404:** Android builds of tailscaled compile the LocalAPI certificate
route out. Phone Server 1.0.9 and later read the certificate tailscaled caches for HTTPS Serve
instead. 1.0.10 moved AdGuard's DoT to 8854 because the app's own DoH listener already used 8853.

**How to check it:**

1. Open **AdGuard → Encrypted DNS** and press **Enable encrypted DNS**. The card should show
   `certs` and `listening` both true.
2. Open `https://<phone>.<tailnet>.ts.net` from a tailnet device. The certificate should be valid.
3. Send a DoH query to `https://<phone>.<tailnet>.ts.net/dns-query` with
   `Content-Type: application/dns-message` and a DNS wire-format body. A `200` with a DNS answer
   means DoH works. In Funnel mode, use `https://<tailnet-ip>:8443/dns-query` instead.
4. Test DoT on port 853 (or 8854 directly in Funnel mode) with SNI
   `<phone>.<tailnet>.ts.net`. `openssl s_client` should show `Verification: OK` and the `.ts.net`
   certificate.

> 💡 Tip: The control panel's **Test DoH** button checks the local path; the external checks above
> prove the Tailscale Serve mapping and the certificate too.

## New modules

- **Ntfy** — send push notifications from scripts and apps to your phone.
- **Memos** — a small, self-hosted notes app.
- **Radicale** — CalDAV and CardDAV calendars and contacts.
- **Gonic** — a Subsonic-compatible music server.
- **vnStat** — network traffic history per interface.

Install them from **Modules**. They follow the same storage, backup and update rules as the other
apps: choose a storage location during install, and updates keep their data.

## MCP tools for power, apps, Shizuku and backups

**What it does:** AI assistants connected over MCP can read the power profile, list app use, request
Shizuku actions and start a backup, in addition to the existing server, module and file tools.

**When to use it:** you are automating the phone from OpenCode or another MCP client.

**What it needs:** MCP enabled, a bearer token, and for shell-level actions the same Shizuku grant as
the control panel. Write tools are disabled unless **Allow MCP writes** is on.

**How to check it:**

1. Open **MCP → Server addresses**. The Tailscale line is built from this phone's real `.ts.net`
   name, so it is copy-ready; it does not contain a placeholder.
2. Call `tools/list` against `POST /mcp` and look for the power, app, Shizuku and backup tools.
3. Confirm a read-only token is refused for write tools.

**Command tool notes:** `run_command` runs in the `scratch` project when `project` is omitted, and
accepts `timeout` or `timeoutSec` in seconds. Run `list_projects` first if you want another project.

## High availability (HA)

**What it does:** elects one phone as the cluster leader, promotes another when the leader goes
offline, and shows the leader in the control panel and the dock strip. Deployments and module actions go
through the leader.

**When to use it:** you have two or more phones and want a module to survive one phone going down.

**What it needs:** a cluster with at least two nodes on the same network, and the same control
panel password on each. HA does not replicate every app's data; it coordinates which node is in
charge.

**How to check it:**

1. Open **Cluster** and confirm one node is the leader.
2. Stop the server on the leader. Another node should take over within the timeout.
3. Start the first phone again and confirm it rejoins without two leaders.

## Setup guides in the control panel

The same explanations are available inside the control panel, in the existing step-by-step dialog:

- **Phone control → Setup guide**
- **Shizuku → Setup guide**
- **Backup & restore → How backups work**
- **Modules → Categories**
- **Cluster → How failover works**
- **MCP → Setup guide**
- **Settings → Appearance → Dock strip**
- **AdGuard → Encrypted DNS → Setup guide**

Each opens a short English guide with what the feature does, what it needs, and how to check it.

## Device administrator (1.0.14)

The phone can optionally become a device administrator. That lets Phone Server lock the screen,
erase all data or reset the lock-screen password when you ask from **Phone control → Device
administrator** or from MCP (`device_admin`).

- **Activate:** press the card's button or open the phone app's **Settings → Device
  administrator**. Android shows its own confirmation screen; nothing is granted before you
  approve it there.
- **Erase** needs the word `ERASE` typed first and a second confirmation dialog.
- **Password** must be 4–64 characters and takes effect immediately.
- **Device owner** is stronger and only works on a factory-reset phone with no accounts:
  `adb shell dpm set-device-owner dev.phoneserver/.PhoneAdminReceiver`. The card shows the
  command and whether the app already is the owner.

Without the administrator everything else keeps working. The dangerous parts are gated in
`PhoneAdminCore` and unit-tested, but the activation and the three actions need a phone to
verify.

## Project tokens and the opencode card (1.0.14)

The MCP page can now issue **project tokens** beside the master token. A project token is bound to
one project, only exposes the developer tools (`list_project_files`, `read_project_file`,
`write_project_file`, `apply_patch`, `search_project`, `run_command`, `git`) and cannot touch
services, settings or other projects. Tokens are stored as SHA-256 hashes, shown once when
created, and can be revoked individually.

The client tabs also include **opencode**, with the exact `opencode.json` snippet and a connection
line read from the audit log (`Connected. Last call from opencode: …`). See
[`docs/guides/opencode.md`](opencode.md) and [`docs/guides/mcp.md`](mcp.md).

**How to check it:**

1. Create a token for one project.
2. Connect a client.
3. Ask it to read a file from another project. The call must be refused.
4. Confirm the audit log shows only that project's tools.

## LAN names, gateway discovery and single-active HA (1.0.14)

- **LAN naming:** device discovery now includes the default gateway, resolves hostnames and keeps
  the names you give devices in the `network` prefs. Named LAN devices join the tailnet devices as
  `<name>.home.arpa` rewrites in AdGuard Home, refreshed by the 15-minute sync. Existing rewrites
  with a different answer are left alone.
- **Single-active HA:** **Cluster → High availability → Only one active copy** stops each
  follower's copy of the HA apps, so only the leader serves them. Phone Server remembers what it
  stopped and starts those apps again when the phone becomes leader, when the option is turned
  off, or when the cluster goes away. A failover then includes a short outage.

## Forgejo (1.0.14)

Forgejo is available as an optional module beside Gitea. Both are one code lineage; install one
of the two.

| Setting | Value |
| --- | --- |
| Port | 13001 |
| Configuration and data | Its own `app.ini` and data folder under `/var/lib/phoneserver-forgejo` |
| Update driver | `apk` (the same as Gitea) |

## Troubleshooting and help

If a check above fails, open the control panel's **Diagnostics** page and copy the relevant log. The
release notes list the verification limits for each version, and the
[issue tracker](https://github.com/mecheri-abdellatif-dz/phone-server/issues) is the place to report
a reproducible problem.
