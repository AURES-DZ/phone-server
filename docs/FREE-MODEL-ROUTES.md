# Free Model Routes — free-only, strength-ordered (updated 2026-12-25, REQ-116/117)

Supersedes the 2026-12-24 list. Rule: **free and live-proven only**. Paid
entries and entries that failed or were never proven live are deleted from
routing (`gapgs/model_routing.py` MODEL_ALIASES + DB `model_routes`).
Strength order = live-proven first, then parameter/context size (models.dev
metadata); quality beyond that is NOT VERIFIED — no benchmark claims.

## Adopted free routes (strength order)

| # | Route | Evidence (isolated live test, this host) |
|---|---|---|
| 1 | `nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b` | PONGSVLN exit 0 (subagent, 2026-12-25) — largest VL |
| 2 | `opencode/deepseek-v4.1-flash-free` | PONG41 exit 0 (twice) |
| 3 | `tokenharbor/deepseek-v4.1-flash:free` | PONG41TH exit 0 after plugin account-rotation retry |
| 4 | `opencode/muse-ember-1.1-free` | running orchestrator sessions |
| 5 | `opencode/nemotron-3.5-super-vl-free` | PONGSVLF exit 0 (subagent, 2026-12-25) |
| 6 | `nvidia/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning` | PONGNANO1 parts=2 |
| 7 | `nvidia2/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning` | PONGNANO2 parts=2 |
| 8 | `opencode/nemotron-3.5-lightning-free` | PONGLTG parts=2 |
| 9 | `opencode/mimo-v2.6-flash-free` | PONGMIMO2 exit 0 (2026-12-25; earlier quota failure was transient) |
| 10 | `opencode/flint-v1.1-free` | PONGFLINT exit 0 (subagent) |
| 11 | `opencode/iceman-free` | PONGICE exit 0 (subagent) |
| 12 | `opencode/hy4-flash-free` | PONGHY4 exit 0 (subagent) |
| 13 | `opencode/big-pickle` | PONGPICKLE exit 0 (subagent) |
| 14 | `nvidia3/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning` | last-resort account fallback only — NOT VERIFIED live (test killed) |

## Deleted (paid or unusable/unproven — removed 2026-12-25)

- `opencode/subq-savant-1.4-free` — removed from provider catalog; Model unavailable on all paths (SOL-133/134). Alias SubQ deleted; slots replaced by Muse/DeepSeek.
- `nvidia*/nvidia/nemotron-3-ultra-550b-a55b` — FunctionNotFound proven on nvidia and nvidia2 accounts.
- `nvidia/nvidia/nemotron-3.5-lightning-30b-a3b` — never proven live; Lightning alias now opencode-free only.
- `nvidia2|nvidia3/.../nemotron-3.5-super-vl-120b-a12b` — unproven accounts for VL; removed (Nano on nvidia2 is proven and kept).
- `nvidia/google/google-paligemma` + "Vision alternative" alias — never proven; VIDEO_ANALYSIS now [Nemotron Super VL, Muse].
- All TokenHarbor non-`:free` variants (deepseek-v4.1-flash, -1017*, -1214*, mimo paid, kimi paid per models.dev cost>0) — never in routes, excluded from the adopted list.
- `tokenharbor/deepseek-v4-flash:free` — free allowance exhausted on all rotated accounts at test (exit 1); retest before any future adoption.

## Rotation layers (automatic account transition, REQ-117)

1. GAPGS `models resolve` — skips catalog-absent models; within an alias it
   walks providers/accounts in order (opencode → tokenharbor → nvidia →
   nvidia2 → nvidia3-as-last-resort).
2. TokenHarbor plugin — rotates its own accounts on allowance exhaustion
   (verified live; 2026-12-25 status: 9 available, only #10 exhausted).
3. Guard watchdog schedule (`*/5`, prompt step 1d MODEL HEALTH + ACCOUNT
   ROTATION): on ModelUnavailable/quota errors in a session it resolves the
   next free fallback and switches that session via OpenChamber
   `session.send` model parameter. Step 1e ANTI-IDLE keeps projects moving.
4. Independent `scripts/session_guardian.py` loop + GAPGS monitor daemon
   (`projects.autopush` 30m / watchdog 5m) — revive stuck sessions so a dead
   account/model never silently stops a project.

Raw evidence: opencode server log, ephemeral test sessions in opencode.db,
REQ-20261223-101/103/116/117, SOL-133/134/135/137 in SOLUTIONS.md.
