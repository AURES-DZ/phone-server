# Workflow Findings (2026-12-18)

| ID | Sev | Finding | Evidence | Fix in this change | Verification |
|---|---|---|---|---|---|
| W-01 | P1 | build.yml push trigger [main] only: direct pushes to my-main got NO validation (only PRs/dispatch) | build.yml read; runs API (build latest = pull_request) | branches: [main, my-main]; concurrency unchanged (cancel PR only) | push run after this change (see report) |
| W-02 | P1 | Historical gitleaks license failure risk | build.yml secrets job already uses pinned free CLI v8.24.2 + .gitleaks.toml + --redact | none needed in workflow; validated locally: repo scan clean, synthetic high-entropy fixture detected (1 leak), AKIA EXAMPLE allowlisted by design | local gitleaks 8.24.2 runs |
| W-03 | P1 | Pages workflow failing: README local targets missing (docs/guides/remote-access.md, docs/modules.md, docs/guides/alpine-packages.md) | run 50091980292 step "Validate website content and links" failure log | created the 3 docs (real, pointing at live guides/inventory) | check-site.mjs PASS (44 pages) |
| W-04 | P2 | CHANGELOG lagged version.properties by two releases (top 1.0.50 vs 1.0.52; docs/releases had both) | file heads | added 1.0.51 + 1.0.52 entries condensed from docs/releases/v1.0.5x.md | roadmap-count --check PASS; node tests |
| W-05 | P3 | Site JSON-LD softwareVersion hardcoded 1.0.45 while app is 1.0.52 (check-site enforces the literal) | tools/marketing/check-site.mjs | NOT changed here (would touch every page + release asset links); recorded as staged fix: derive expected version from version.properties in checker + regenerate | OPEN |
| W-06 | P3 | fuzz-nightly + visual have zero recorded runs | runs API: NO RUNS | recorded; first scheduled/manual run is verification debt | OPEN |
| W-07 | P3 | README download links point at v1.0.45 assets while 1.0.52 is current | README.md lines 144/189/206-208 | NOT changed here (assets for 1.0.52 exist under their tags; release-docs workflow owns repointing at release time) | OPEN (release-docs dispatch verified working 2026-12-17) |

Historical vs current: build PR failure 95d7db33 (2026-12-17) superseded by
success f3bd7eaf same day; pages failure 6138ed3a is CURRENT until this fix
lands and a new pages run passes on main (my-main push cannot trigger pages.yml
— it triggers on main push/dispatch only, by design).
