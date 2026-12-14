# Dashboard rebuild — plan (requested 11 December 2026)

The maintainer asked for a **full modular rebuild** of the web dashboard because it is slow to open
and has many small faults. Today it is one `assets/dashboard.html` of ~922 KB: ~721 KB of inline
JavaScript, ~110 KB of inline CSS, ~90 KB of markup, plus 67 `// ---- section` blocks. The browser
must parse the 721 KB inline script before anything interactive appears; the page already gzips to
~251 KB on the wire, so the cost is CPU (parse + execute), not bandwidth.

The rebuild keeps every feature and `/api` endpoint, and keeps the "no build step" rule: plain
classic scripts in load order, no bundler.

## Target layout (all under `app/src/main/assets/`)

- `dashboard.html` — the shell: markup + a tiny inline boot (theme + language before first paint).
- `app.css` — the styles (moved out of `<style>`), loaded in `<head>`.
- `js/core.js` — state, helpers (`esc`, `$`, `icon`, `api`, `toast`, `modal`, formatters),
  `DashboardI18n` glue. Everything later files assume.
- `js/router.js` — navigation, the view registry, lazy page init on first visit.
- `js/pages/<name>.js` — one file per page (overview, apps, modules, files, network, domains, ai,
  mail, cluster, phone control, settings, …), each with an `init()` and a `draw()`.
- `js/actions.js` — shared actions (install/update/export/import, jobs, logs, updates).
- `js/app.js` — boot: register pages with the router, start polling, open the first view.

Loaded in order with `<script defer src="…">` (classic deferred scripts execute in document order).
A per-page file is only *executed* once; a page's first `draw()` is deferred until its nav item is
opened, so an initial open parses only the shell, `core.js` and `router.js`, then the first view.

## Phases

1. **Extract (no behaviour change).** Move `<style>` → `app.css`; move the main inline script →
   `js/app.js` (deferred). Serve the new paths from `Dashboard.kt` (and from the mock server). Add
   `tests/dashboard-src.cjs` exporting `{ html, script, scripts }` and point every test that slices
   the script at it. Full Node + JVM green before moving on. **First-paint win on its own**, because
   the shell paints before the deferred script runs.
2. **Split.** Break `js/app.js` into `core.js`, `router.js`, `pages/*`, `actions.js`; lazy-init a
   page on first visit. Keep every `// ---- section` marker so the existing slicing tests keep
   working (they read the assembled concatenation in load order through the helper).
3. **Design system** (roadmap item 24): spacing/radii/elevation/type tokens, mandatory interaction
   states, Comfortable/Compact density, reduced motion, high contrast, six themes.
4. **Enforcement** (roadmap item 29): a perf-budget test (page weight, script bytes, number of
   requests), virtualized long lists, polling only while the tab is visible.

## Guardrails

- `tests/dashboard-syntax.test.cjs` compiles every script (inline and asset) — it stays and covers
  each new file.
- The mock (`tests/dashboard-mock/`) serves the same asset paths, so page tests keep working against
  the real files.
- Every user-visible string stays in the `dashboard-i18n.js` catalogue (EN/AR/PT-BR) and is rendered
  through `tx()`/`modText()`.
