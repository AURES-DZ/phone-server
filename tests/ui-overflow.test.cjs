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
  assert.match(up, /CLEAN_CERT_SHA256 = "1995e571e0f58819bb903f860084974b2896b499dedae89b7e52a83628c54b1c"/, "clean cert pin (full 64-hex release fingerprint)");
  const pin = /CLEAN_CERT_SHA256 = "([0-9a-f]+)"/.exec(up)?.[1] || "";
  assert.equal(pin.length, 64, "clean cert pin is a full SHA-256 (64 hex), so epochForCert can ever return CLEAN");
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

test("ui overflow: checkbox draws a 20px glyph inside a 44px label target, never over its text", () => {
  const html = css();
  assert.match(html, /label\.check \{[^}]*align-items: center[^}]*gap: 12px[^}]*min-height: 44px/, "label row is the 44px target, centred with a clear gap");
  assert.match(html, /label\.check input \{ margin: 0; \}/, "no offset pulling the box into the text");
  const rules = (html.match(/input\[type="checkbox"\][^}]*\}/g) || []).filter(r => /width:/.test(r));
  assert.ok(rules.length >= 2, "base and mobile checkbox glyph rules both present");
  for (const rule of rules) {
    assert.match(rule, /width: 20px/, "native control draws at 20px, not a 44px square");
    assert.doesNotMatch(rule, /margin:\s*-/, "no negative margin under the following text");
    assert.doesNotMatch(rule, /padding:\s*1[0-9]px/, "no padding inflating the drawn box");
    assert.doesNotMatch(rule, /display:\s*none/, "native control stays keyboard-focusable");
  }
  assert.doesNotMatch(html, /input\[type="checkbox"\][^}]*44px/, "no 44px graphic box returns on the native control");
});

test("ui overflow: drawer Recent rows, language picker and scroll chevron fit the drawer", () => {
  const html = css();
  assert.match(html, /\.ng\[data-group="recent"\] a \{[^}]*display: flex[^}]*gap: 10px/, "recent clones (outside .nav) get the nav row layout");
  assert.match(html, /\.side > \.ng\[data-group="recent"\] \{[^}]*max-height: 34dvh/, "recent group capped on the drawer");
  assert.match(html, /\.side > \.ng\[data-group="recent"\] a \{ min-height: 44px; \}/, "recent rows meet the touch floor");
  assert.match(html, /\.side-foot \.lang-picker \{ height: auto; min-height: 44px;/, "picker grows to the 44px select instead of clipping it");
  assert.match(html, /\.side-foot \.lang-picker select \{[^}]*min-height: 44px/, "language select keeps its target inside the picker");
  assert.match(html, /\.side \.nav-more \{ display: none !important; \}/, "scroll chevron no longer overlays the last nav row");
  assert.match(html, /button\.nav-group \{ min-height: 44px; \}/, "collapsible group headers meet the touch floor");
});

test("ui overflow: pictured surfaces are translated in en/ar/pt", () => {
  const html = css();
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  assert.match(html, /data-i18n="settings\.autostart"/, "autostart row reads from the catalogue");
  for (const key of ["settings.autostart", "login.remember", "theme.mode.auto", "theme.mode.dark", "theme.mode.light"])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
});

test("ui overflow: phone content floors keep names and titles readable rows", () => {
  const html = css();
  assert.match(html, /\.item \{ flex-wrap: wrap; \}/, "phone items may wrap their action cluster");
  assert.match(html, /\.item > \.grow \{ flex: 1 1 170px; min-width: min\(170px, 100%\); \}/, "grow keeps a real floor beside .acts");
  assert.match(html, /\.page-head > \.grow \{ flex: 1 1 220px; min-width: min\(220px, 100%\); \}/, "title block cannot collapse word-wide");
  assert.match(html, /#ovServices \.svc-modswitch \{ display: none; \}/, "only one service switch shows on phones");
  assert.match(html, /class="switch svc-modswitch"/, "module switch carries the phone-hide hook (desktop keeps it)");
  assert.doesNotMatch(html, /head\.insertBefore\(existing, head\.firstChild\)/, "breadcrumbs no longer live inside the flex page-head");
  assert.match(html, /head\.parentNode\.insertBefore\(existing, head\)/, "breadcrumbs render as their own row above the page-head");
});

test("ui overflow: card descriptions wrap in full, dialogs align their details", () => {
  const html = css();
  assert.doesNotMatch(html, /\.mod \.desc \{[^}]*line-clamp/, "no silent truncation of module descriptions");
  assert.match(html, /\.dlg-body dl \{[^}]*grid-template-columns: max-content minmax\(0, 1fr\)/, "dialog definition lists use label/value columns");
  assert.match(html, /dialog::backdrop \{ background: rgba\(8,10,14,\.62\); \}/, "backdrop is opaque enough to mask the page behind");
  assert.ok((html.match(/data-dlg-close/g) || []).length >= 4, "connection/sign-in dialogs carry a header close button (markup + wiring)");
  assert.match(html, /if \(localReq\) showLogin\(\);/, "only a local-node 401 bounces to login");
});

test("ui overflow: updates panel shows signing epochs and the clean-install package exit", () => {
  const html = css();
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  assert.match(html, /updates\.epoch/, "epoch/latestEpoch rendered in the panel hint");
  assert.match(html, /updates\.cleanDownload/, "cleanReq state offers the basic package download");
  assert.match(html, /phone-server-\$\{esc\(l\.version\)\}-arm64-v8a\.apk/, "download targets the latest arm64 asset");
  for (const key of ["updates.epoch", "updates.cleanDownload"])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
});

test("backup scope: vault migration payload rides the settings roots and the restore notice is localized", () => {
  const html = css();
  const backupKt = read("app/src/main/java/dev/phoneserver/Backup.kt");
  const coreKt = read("app/src/main/java/dev/phoneserver/BackupCore.kt");
  const dashKt = read("app/src/main/java/dev/phoneserver/Dashboard.kt");
  assert.match(coreKt, /fun vaultPayload\(entries: List<VaultEntry>\)/, "pure vault payload mapping exists for the round-trip test");
  assert.match(coreKt, /fun parseVaultPayload\(bytes: ByteArray\?\): List<VaultEntry>/, "payload parser tolerates missing/foreign data");
  assert.match(backupKt, /Root\("vault-export", vaultExportFile\(paths\)\)/, "settings roots carry the vault migration payload");
  assert.match(backupKt, /AppArchive\.Root\("prefs", File\(paths\.root\.parentFile, "shared_prefs"\)\)/, "emergency snapshots carry shared_prefs (sessions + config)");
  assert.match(dashKt, /body\.put\("missing", JSONArray\(missing\)\)/, "restore response names categories the backup did not carry");
  assert.match(html, /bk\.restoreMissing/, "dashboard shows the localized missing-categories notice");
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  for (const key of ["bk.restoreMissing", "login.durationHint"])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
  assert.match(html, /data-i18n="login\.durationHint"/, "absolute-expiry hint sits under the duration picker");
});

test("native settings: vault and backup sections are wired to the shared backends", () => {
  const settingsKt = read("app/src/main/java/dev/phoneserver/SettingsActivity.kt");
  assert.match(settingsKt, /fun vaultSheet\(\)/, "vault list sheet exists");
  assert.match(settingsKt, /fun revealVaultEntry\(/, "vault reveal sheet exists");
  assert.match(settingsKt, /fun addVaultSheet\(\)/, "vault add sheet exists");
  assert.match(settingsKt, /CredentialVault\(this\)\.delete\(id\)/, "vault delete goes through the shared vault");
  assert.match(settingsKt, /BackupJob\.start\(/, "native backup reuses BackupJob (same roots as the dashboard)");
  assert.match(settingsKt, /ServerService\.restoreBackup\(this, f\)/, "native restore reuses the restore job");
  assert.match(settingsKt, /settings_backup_restore_missing/, "missing-categories restore notice is localized");
  assert.match(settingsKt, /DashboardActivity\.open\(this, "ssh"\)/, "terminal row opens the existing dashboard ssh page");
});

test("native apps: connection sheet mirrors the web sign-in dialog", () => {
  const appsKt = read("app/src/main/java/dev/phoneserver/AppsActivity.kt");
  assert.match(appsKt, /fun connectionSheet\(app: AppDef\)/, "dedicated connection sheet exists");
  assert.match(appsKt, /firstAccountModules = setOf\([\s\S]*?"forgejo"/, "first-account modules are named (forgejo/gitea path)");
  assert.match(appsKt, /apps_connection_first_account/, "first-account guidance is shown instead of a failure");
  assert.match(appsKt, /connectionSheet\(app\)/, "manage sheet opens the connection sheet");
});
