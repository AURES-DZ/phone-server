# Notifications on your phone (ntfy and Telegram)

*Get notifications from Phone Server on your phone through ntfy or Telegram for failed jobs, waiting updates, low battery, and server events.*

Phone Server can tell you when something happens on the phone: a job failed, updates are waiting,
the battery is low, or the server came back. It sends those events through the **ntfy** or
**Telegram** settings you already use for routines. There is no second notification server and no
account with Phone Server.

The same guide is inside the control panel: **AI → Notifications → Guide**.

## Before you start

- The ntfy app on the phone that should receive the message (Android, iOS or the web app), **or** a
  Telegram account.
- Phone Server reachable at home or over Tailscale.
- Nothing else. ntfy.sh and Telegram are free for personal use, and the phone talks to them
  directly.

## Connect ntfy

> ⚠️ Warning: Treat the ntfy topic as a password: on a public server, anyone who knows it can
> read it.

1. Install ntfy.
2. Subscribe to a long, random topic.
3. In the control panel, open **AI → Routines → Email and push settings for routines**.
4. Enter the server (`https://ntfy.sh` unless you host your own), the same topic, and an access
   token if your server requires one. Save.
5. Open **AI → Notifications** and press **Send test**. The message arrives in the ntfy app and a
   line appears in the history with `ntfy: sent`.

## Connect Telegram

1. Open [@BotFather](https://t.me/BotFather), send `/newbot`, choose a name and a username, and copy
   the token it returns.
2. Open your new bot and send it any message. A bot cannot start a chat with you first.
3. Ask [@userinfobot](https://t.me/userinfobot) for your numeric chat id.
4. Paste both the token and the chat id into the same routines settings form and save.
5. Press **Send test** in **Notifications**; Telegram shows the message and the history shows
   `telegram: sent`.

## Choose what is sent

| Setting | What it does |
|---|---|
| **Send notifications** | The master switch. |
| **Only this severity and above** | Filters info, warning and critical events. |
| **Repeat at most every** | Mutes a repeated event for the chosen window. Critical alerts are never muted by the cooldown. |
| **Quiet hours** | Silences info and warnings between the two times; critical alerts still arrive. A window that starts and ends at the same minute is off. |
| **Event list** | Controls each event separately: server online, job finished, job failed, updates waiting, battery low. Failed jobs are critical and always pass the severity filter. |

Delivery results, failures included, are kept in the history under the card. **Mark read** clears the
unread badge; **Clear history** deletes the stored entries.

## Limits

- The phone needs a network path to ntfy or Telegram. On a private ntfy server that may be the LAN
  or the tailnet.
- The history keeps the last 100 entries and never leaves the phone.
- Event text is English on the channel; the control panel card and the in-app guide follow the selected
  language.
- Module-down and disk-space events are not part of this release yet; they are tracked in
  [`docs/ROADMAP.md`](../ROADMAP.md).

## Troubleshooting

| What you see | What it means |
| --- | --- |
| `HTTP 403` from ntfy | The topic is reserved on ntfy.sh, or the server needs a token. Pick another topic or add the token. |
| `HTTP 401` from ntfy | The token is wrong or expired. |
| Telegram `chat not found` | You have not messaged the bot yet, or the chat id is wrong. |
| Telegram `Unauthorized` | The bot token is wrong. Copy it again from @BotFather. |
| `no channel configured` | Add an ntfy topic or both Telegram fields, then save the routines settings. |
| Nothing in the history | The event is turned off, below the minimum severity, inside quiet hours, or still in its cooldown. |

The server writes the channel result into each history entry, so a failed send is visible instead of
being reported as delivered.
