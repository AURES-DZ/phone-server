# Permissions

Phone Server is a home server on an Android phone, so Android asks for several kinds of
permission. The **Permissions Center** (Phone control → Permissions, or Settings → App
permissions in the app) shows every permission Phone Server uses, its real state, what it is
for, and the exact screen that grants it. Nothing is requested cold: a system dialog or settings
screen only opens from your own tap.

## What the states mean

| State | Meaning |
|---|---|
| Granted | Android reports the permission is granted right now. |
| Denied | It was asked and refused (or the special access is off). |
| Not asked | It was never requested on this phone. |
| Restricted | Android policy blocks it (for example a work profile). |
| Not on this Android | The permission does not apply to this Android version. |

A row turns green only from a fresh Android check. Opening a settings screen is not a grant,
and the dashboard says so: after you grant something, press **Check again**.

## The Grant-All wizard

**Grant all in order** walks the permissions that apply to this phone:

1. runtime permissions first (notifications, background service, Wi-Fi, camera and so on), in
   the order features need them;
2. then the special accesses (usage access, notification listener, overlay, accessibility,
   battery optimisation exemption, all-files access, install unknown apps, exact alarms).

Each step opens the exact system screen. A step is skipped, not faked, when the screen cannot be
opened. The wizard shows how many permissions are granted out of the total and ends with an
honest **still missing: X, Y** list. Call/SMS permissions are only included when you tick
**Include call & SMS permissions** (or grant them from Phone control → Messages/Calls): Phone
Server never asks for them silently.

## Special accesses

Some of these have no manifest permission but are still real switches in Android:

- **Usage access** – battery and power reports.
- **Notification access** – the notification inbox.
- **Draw over other apps** – floating controls and Dock mode.
- **Accessibility** – optional, only for the adaptive-update tier.
- **Battery optimisation exemption** – keeps the server alive with the screen off.
- **All-files access** – move app data to shared storage, an SD card or a USB drive.
- **Install unknown apps** – install updates from the dashboard.
- **Exact alarms** – Dock mode and routines.

## Keeping it alive in the background

Beyond the permissions, phone makers add their own background limits. The center lists your
maker's documented path (Xiaomi, Huawei, Samsung, OPPO, vivo, OnePlus, Realme) and offers only the
vendor screens this phone actually resolves; when there is no deep link it says so and points at
app info instead. Phone Server also posts a notification for screens Android will not open from
the background.

## Privacy

The matrix never contains API keys or secrets, requests are audited by permission name only,
and the permission check reads Android's own grant state – nothing is sent anywhere.
