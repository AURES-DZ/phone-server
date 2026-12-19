# Updates

*Keep Phone Server and every installed module up to date from one page, without losing settings or data.*

The **Updates** page (System → Updates in the sidebar) collects everything that can update: Phone Server itself and every installed module. The Phone Server card checks the project's own releases; each module is checked against its own source. Every update keeps your settings and data.

## Before you start

- Phone Server reachable from the dashboard.
- For module updates, at least one module installed (Modules → Install).
- For a Phone Server update, let the app install apps the first time Android asks: turn on **Allow from this source**.

## What the page holds

| Card | What it does |
|---|---|
| Phone Server | The version you run, the latest release, and the install buttons. |
| Module updates | Every installed module with its version, status and own Update button. |
| Force update | "Not updating from the card above?" downloads the latest release again. |

## Phone Server updates

The badge at the top of the card summarises the state: **Update available: &lt;version&gt;**, **Up to date**, **Newer build installed: &lt;version&gt;** (a local build ahead of the public release), or **Clean install needed**.

Below it you see the installed version, the latest release and its date, when it was last checked, the install transport (silent install through PackageInstaller, root, Shizuku, local ADB or accessibility; the system installer prompt; or not reported by this build) and, when relevant, the signing epoch.

Buttons:

- **Check now** asks for a fresh release list.
- **Download and install &lt;version&gt; (&lt;size&gt;)** downloads the APK and hands it to Android.
- **Install the downloaded update** appears when a download is ready.
- **Install an APK file…** installs a file you already have.
- **Choose a version** lists every published release. Installing an older one is a downgrade: Android may refuse it, and data written by the newer version may not be readable.

While it runs, the card shows a download meter, then **Handing the update to Android…**, then either **Confirm on the phone** (tap the "Phone Server update ready" notification, then **Update**) or a note that the update is downloaded and ready. A failed install shows its error.

**Update settings** inside the card control the channel (Stable or Beta), automatic checks (every N hours, or only when you ask), and whether to notify, play a sound, check at start or when joining Wi-Fi, download automatically, download only over Wi-Fi, install automatically once downloaded (needs silent install) and keep the downloaded APK. **Use recommended** restores stable, checked every 6 hours, notify on, downloads only when you ask.

The page reloads itself once the new version is running. Settings, apps and data are kept.

## Module updates

Every installed module is listed with its name, version, category, a status badge and its own **Update** button; the same buttons appear on Modules. **Check for updates** asks every module's source at once.

| Status | Badge | Button | What it means |
|---|---|---|---|
| Outdated | **Update available** | **Update** (primary) | A newer version is known. The tooltip shows `installed → available`. |
| Up to date | **Up to date** | **Up to date** (disabled) | Checked and nothing newer. The tooltip shows the version and the check time. |
| Checking | **Checking…** | **Checking…** (disabled, spinner) | A check is running now. |
| Couldn't check | **Check failed** | **Update** (warning) | The check failed (for example the source is unreachable). The tooltip gives the error; the button still updates. |
| Unknown | **Unknown** | **Update** | No check result yet, or the module has a manual update driver. The button runs its install script. |

A module can stay **Unknown** by design: some apps have no reliable way to compare versions on the phone, so Phone Server does not pretend they are current.

## Update one module

Press **Update** on a module's row. The button is disabled while the job runs, and the job with its log appears on **Modules** (the dock strip also shows the running work in the Kiosk layout). Your settings and data are kept.

## Update all

**Update all (N)** only counts modules whose status is **Update available**. It becomes **All up to date** when every module is current, and it is disabled when nothing is outdated or another job is running. Pressing it asks first and lists the modules by name: they are updated one by one, services pause briefly at the start and end, and settings and data are kept.

What happens behind the confirmation:

- Updates run one at a time on a single installer queue, so two updates never overlap.
- When any targeted module is Alpine-based, Alpine packages are upgraded once before the loop ("Upgrading Alpine packages").
- A module that fails does not stop the rest. The job ends with a summary such as `Updated 3 of 4 apps; failed: Jellyfin (install script exited with 1)`.
- Module services are restarted once before the batch and once after it, not once per module.

## Force update to latest

The card under the module list says: **Not updating from the card above? Force a fresh download of the latest release.**

**Force update to latest** asks "Update to the latest version?" (*Downloads and installs the newest published build. Your data is kept.*) and then downloads and installs the newest release in the catalog, whether or not the card above thinks an update is available. Use it when the normal card is stuck or shows the wrong version.

It uses the same updater and the same safety checks. If the installed build and the release use different signing epochs, Android cannot update in place and you get the clean-install message instead: back up, uninstall, install the new build, restore. If the release has no APK or the download fails, the reason appears as a toast.

## Dock colours

In the **Kiosk** layout (Settings → Appearance → Customize… → Kiosk), the thin strip above the dock repeats the server state. It refreshes every 10 seconds and is read-only.

| Dot or text | Meaning |
|---|---|
| Green dot | Up to date |
| Orange, blinking dot | Update available: Phone Server &lt;version&gt; + N modules |
| Red dot | Server stopped, or the last update check failed (N update checks failed) |
| Percentage | A download (or a backup) is running |
| "Update downloaded, ready to install" | The APK is waiting for the install step |
| Spinner and job title | Work is running |
| Cluster: N online … | Phones in the cluster, and whether this one is the HA leader |
| v&lt;version&gt; | The running version |

The in-app dock guide says the same: orange blinking means an update is available, green that everything is current, and red that the last check or update failed.

## Limits

- Phone Server updates come from the project's GitHub releases; without internet the check fails and modules keep their last state.
- Automatic checks only check. Downloading and installing stay opt-in unless you turn those settings on.
- The Beta channel includes pre-releases; Stable does not.
- A build that needs a clean install cannot be updated in place (signing epoch change).

## Troubleshooting

| What you see | What it means |
| --- | --- |
| **Up to date** but you expected a release | Press **Check now** (or **Check for updates** for modules). The release may only be on the Beta channel. |
| **Check failed** on a module | Its source could not be reached. Hover the button for the error; **Update** still runs the install script. |
| **Unknown** | Nothing was checked yet, or the module has a manual update driver. **Update** is still available. |
| **Update all** is greyed out | No module is **Update available**, or another job is running. |
| Update downloaded but nothing happens | Android is waiting for you: tap the update notification and confirm. |
| **Clean install needed** | The signing epoch changed. Follow the clean-update checklist in the docs. |
| Force update shows a toast instead of starting | That toast is the reason: no APK in the release, a signing-epoch mismatch, or a failed download. |
