// Urgent UI overflow batch + signing-epoch update display: CSS root fixes
// (measured before: edge-case scrollWidth 478 > 360 viewport; after: 360)
// and the epoch-aware updater decision wired through Updater -> dashboard.
// Device rendering remains NOT VERIFIED until the owner installs the update
// (docs/CLEAN-UPDATE-TRIAL.md); these tests pin the repo-side roots.
// Run with node --test tests/ui-overflow.test.cjs.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..");
const read = p => fs.readFileSync(path.join(root, p), "utf8");
const css = () => read("app/src/main/assets/dashboard.html");

test("ui overflow: buttons wrap instead of forcing nowrap height", () => {
  const html = css();
  const btn = /\.btn \{[^}]*\}/.exec(html)?.[0] || "";
  assert.match(btn, /white-space: normal/, ".btn wraps long labels");
  assert.match(btn, /overflow-wrap: anywhere/, ".btn breaks unbroken words");
  assert.match(btn, /min-height: 34px/, ".btn keeps its touch height as a floor");
  assert.match(btn, /min-width: 0/, ".btn can shrink in flex rows");
  assert.doesNotMatch(btn, /(?<!min-)height: 34px/, ".btn no longer fixed-height clips wrapped text");
});

test("ui overflow: flex text truncates inside its container, not beyond it", () => {
  const html = css();
  assert.match(html, /\.fname a \{[^}]*min-width: 0/, "file name link can shrink (min-width:0)");
  assert.match(html, /\.mobile-bar span \{[^}]*min-width: 0/, "mobile bar labels shrink");
  assert.match(html, /\.wtools \.wname \{[^}]*min-width: 0/, "widget name floor removed");
  assert.doesNotMatch(html, /\.wtools \.wname \{[^}]*min-width: 60px/, "no rigid 60px floor");
  assert.match(html, /\.ellipsis \{[^}]*min-width: 0/, "ellipsis helper shrinkable as a flex item");
  assert.match(html, /\.reqcell \{[^}]*min-width: 0/, "request cell shrinkable");
  assert.match(html, /\.context-label \{[^}]*text-overflow: ellipsis/, "context label contained");
  assert.match(html, /\.badge \{[^}]*max-width: 100%[^}]*text-overflow: ellipsis/, "badge contained by its pill");
});

test("ui overflow: dock, grids, mono hashes and the file table at phone widths", () => {
  const html = css();
  assert.match(html, /#dock a \{[^}]*flex: 1 1 0%/, "dock items share the row instead of 4x92px");
  assert.match(html, /\.grid \{[^}]*minmax\(min\(300px, 100%\), 1fr\)/, "card grid fits sub-332px viewports");
  assert.match(html, /\.mono \{[^}]*overflow-wrap: anywhere/, "hashes/URLs wrap anywhere");
  assert.match(html, /@media \(max-width: 640px\) \{\s*\.ftable \.c-date \{ display: none; \}/, "file table drops the date column on phones");
  assert.match(html, /\.menu \{[^}]*max-width: calc\(100vw - 16px\)/, "popup menu capped to the viewport");
  assert.match(html, /#dockStrip > span, #dockStrip > b \{[^}]*text-overflow: ellipsis/, "dock strip contained");
});

test("epoch updater: decision matrix enforced server-side, never cross-signing", () => {
  const up = read("app/src/main/java/dev/phoneserver/Updater.kt");
  assert.match(up, /enum class Epoch \{ LEGACY, CLEAN \}/, "explicit epochs");
  assert.match(up, /CLEAN_CERT_SHA256 = "1995e571e0f58819bb903f860084974b2896b47edae89b7e52a83628994b1c"/, "clean cert pin");
  assert.match(up, /fun decideUpdate\(/, "pure decision function");
  assert.match(up, /CLEAN_INSTALL_REQUIRED/, "cross-epoch decision exists");
  assert.match(up, /put\("cleanInstallRequired", decision == UpdateDecision\.CLEAN_INSTALL_REQUIRED\)/, "status exposes the decision");
  assert.match(up, /A clean install is required: this build and release/, "install path refuses cross-epoch installs");
  assert.match(up, /ownCertSha256/, "installed epoch from the build's own cert");
  const t = read("app/src/test/java/dev/phoneserver/UpdaterTest.kt");
  assert.match(t, /legacy 1\.0\.48 vs clean/, "JVM matrix covers legacy-vs-clean versions");
  assert.match(t, /"1\.0\.0", Updater\.Epoch\.CLEAN, "1\.0\.1"/, "intra-clean upgrade available");
});

test("epoch updater: dashboard renders the honest state, blocks cross-epoch installs", () => {
  const html = css();
  assert.match(html, /const cleanReq = !!u\.cleanInstallRequired;/, "panel reads the epoch decision");
  assert.match(html, /cleanReq \? esc\(tx\('updates\.cleanTitle'/, "honest title branch before the newer branch");
  assert.match(html, /updates\.cleanBadge/, "badge branch");
  assert.match(html, /CLEAN-UPDATE-TRIAL\.md/, "trial checklist linked");
  assert.match(html, /data-act="updInstallVersion" \$\{busy \|\| cleanReq \? 'disabled' : ''\}/, "version install disabled cross-epoch");
  assert.match(html, /!cleanReq && \(u\.ready \|\| u\.downloaded\)/, "downloaded-update install suppressed cross-epoch");
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  for (const key of ["updates.cleanTitle", "updates.cleanBody", "updates.cleanLink", "updates.cleanBadge"])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
});
