# MCP bridge credential re-provisioning (2026-12-15)

## What broke (diagnosed, TASK-002-58)

Every seat using this host's phone bridge (`phone-server-bridge.mjs`)
now fails MCP `initialize` with HTTP 401, escalating to 429. Chain, all
verified in repo code at HEAD:

1. The bridge token stopped matching server-side midday 2026-12-15
   (token file `~/.config/opencode/phone-server-token` unchanged since
   2026-12-14, 67 bytes, and calls succeeded that morning — the
   credential was rotated/expired on the phone, not on this host).
2. The installed 1.0.48 guard (`AuthSecurity.password`) checks the
   cooldown **before** verifying and counts failures in a global
   budget (50) that a success never resets. The bridge retries every
   ~60 s, so within the hour the global budget locked **every** client
   sharing this address — including seats with valid tokens — behind
   429 cooldown windows (15 min each, re-poisoned by continuing retries).

The server-side fix is already in the repo (`6aea4751`: cheap token
compares verify before the guard; successes clear both budgets) but
the installed 1.0.48 cannot be patched remotely. The cure below works
on 1.0.48 today; the fix then prevents recurrence after the update.

## Procedure (exact, in order)

**Step 0 — stop the poisoning.** Do not keep retrying with the stale
token: each attempt extends the shared lockout. The steps below take
minutes; until step 2 completes, leave the bridge alone.

**Step 1 — read the current valid token on the phone.**
Open the Phone Server dashboard (logged in) → **MCP** view →
**Clients & tokens** tab → **Token** card → **Reveal** → **Copy**.
That is the current main MCP token (`ps_…`, 67 characters). Do **not**
press **Regenerate…**: that invalidates the old token everywhere
(including any other seat still using it) and is only needed if the
revealed token also fails, which would mean the reveal itself is not
the server-side truth (not expected).

Fallback if the main token cannot be revealed in your build: in the
same tab issue a new scoped token (label e.g. `bridge-host`, broad
scopes: read, write, device, cluster, shell, services, network,
files, git, firewall, tailscale, device-admin, telemetry), copy it
when shown once, and use it exactly like the main token below.

**Step 2 — install it into the bridge token file via secret card.**
The token value must never be pasted into chat or logs. From a session
with the secret-card tool, run one command equivalent to:

```sh
printf %s "$PS_BRIDGE_TOKEN" > ~/.config/opencode/phone-server-token
chmod 600 ~/.config/opencode/phone-server-token
```

(`PS_BRIDGE_TOKEN` = the value from step 1, supplied through the
card's environment, never echoed.) The file must end up containing
exactly the token (bridge trims whitespace; 67 bytes for a `ps_` token
is the expected shape).

**Step 3 — restart is automatic, with one caveat.** The bridge reads
the token **once at process start**. A refused token is fatal to the
bridge (`HTTP 401 — the MCP token was refused`), after which the
harness respawns it on the next call and the new process re-reads the
file. So after step 2 the *next* MCP call normally picks the new token
up with no manual restart. If a bridge process is somehow still alive
holding the old token (long-lived SSE streams), restart the MCP server
(or the OpenCode session) once.

**Step 4 — expect up to 15 minutes of 429s, then success.** On the
installed 1.0.48 the global cooldown window from the poisoning retries
must lapse before even a correct token is admitted again (the guard
rejects before verifying during cooldown). Each wrong-token retry
restarts poisoning; a correct token after the window succeeds and, on
the fixed build, would also have cleared the budget. Verify with one
`get_status` call; do not loop retries while waiting — one attempt
per few minutes.

**Step 5 — confirm both seats.** Diagnostics that prove the cure:
`get_status` succeeds from the research session **and** the diag path
works from the monitoring/Sanad seat (same host bridge file heals all
seats using it). Report both literally.

## If the revealed token still fails

Then the server-side stored token differs from what the dashboard
previews (should not happen) — the remaining path is **Regenerate…**
in the same Token card (old token stops working everywhere, by
design), copy the new one, and repeat step 2. Scoped-token issuance
(step 1 fallback) is the alternative that leaves the main token
untouched.

## After the app update installs

The `6aea4751` fix makes this failure class structurally impossible
(correct tokens bypass the guard; successes reset budgets), so this
procedure should never be needed again. The token file itself remains
the bridge credential and survives app updates (it lives on this host,
not on the phone).
