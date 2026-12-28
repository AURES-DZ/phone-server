# Free Model Routes — free-only, strength-ordered (updated 2026-12-28, REQ-116/117 + REQ-20261228-006 Phase 1)

Supersedes the 2026-12-24 list. Rule: **free and live-proven only**. Paid
entries and entries that failed or were never proven live are deleted from
routing (`gapgs/model_routing.py` MODEL_ALIASES + DB `model_routes`).
Strength order = live-proven first, then parameter/context size (models.dev
metadata); quality beyond that is NOT VERIFIED — no benchmark claims.

## Adopted free routes (strength order)

| # | Route | Evidence (isolated live test, this host) |
|---|---|---|
| 1 | `nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b` | PONGSVLN exit 0 (subagent, 2026-12-25) — largest VL |
| 2 | `tokenharbor/deepseek-v4.1-flash:free` | PONG41TH exit 0 after plugin account-rotation retry |
| 3 | `nvidia/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning` | PONGNANO1 parts=2 |
| 4 | `nvidia2/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning` | PONGNANO2 parts=2 |
| 5 | `nvidia3/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning` | last-resort account fallback only — NOT VERIFIED live (test killed) |

## Deleted (paid or unusable/unproven — removed 2026-12-25; agent-module prefix routes removed 2026-12-28, REQ-20261228-006 Phase 1)

- `nvidia*/nvidia/nemotron-3-ultra-550b-a55b` — FunctionNotFound proven on nvidia and nvidia2 accounts.
- `nvidia/nvidia/nemotron-3.5-lightning-30b-a3b` — never proven live.
- `nvidia2|nvidia3/.../nemotron-3.5-super-vl-120b-a12b` — unproven accounts for VL; removed (Nano on nvidia2 is proven and kept).
- `nvidia/google/google-paligemma` + "Vision alternative" alias — never proven; VIDEO_ANALYSIS now [Nemotron Super VL, Muse].
- All TokenHarbor non-`:free` variants (deepseek-v4.1-flash, -1017*, -1214*, mimo paid, kimi paid per models.dev cost>0) — never in routes, excluded from the adopted list.
- `tokenharbor/deepseek-v4-flash:free` — free allowance exhausted on all rotated accounts at test (exit 1); retest before any future adoption.

## Rotation layers (automatic account transition, REQ-117)

1. GAPGS `models resolve` — skips catalog-absent models; within an alias it
   walks providers/accounts in order (tokenharbor → nvidia → nvidia2 →
   nvidia3-as-last-resort).
2. TokenHarbor plugin — rotates its own accounts on allowance exhaustion
   (verified live; 2026-12-25 status: 9 available, only #10 exhausted).
3. Guard watchdog schedule (`*/5`, prompt step 1d MODEL HEALTH + ACCOUNT
   ROTATION): on ModelUnavailable/quota errors in a session it resolves the
   next free fallback and switches that session via OpenChamber
   `session.send` model parameter. Step 1e ANTI-IDLE keeps projects moving.
4. Independent `scripts/session_guardian.py` loop + GAPGS monitor daemon
   (`projects.autopush` 30m / watchdog 5m) — revive stuck sessions so a dead
   account/model never silently stops a project.

Raw evidence: prior live-test logs and ephemeral test sessions,
REQ-20261223-101/103/116/117, SOL-133/134/135/137 in SOLUTIONS.md.
