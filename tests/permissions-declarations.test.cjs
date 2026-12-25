'use strict';
// P0 permissions: draw-over-apps (SYSTEM_ALERT_WINDOW) and the optional accessibility service
// must be DECLARED in the manifest so Phone Server appears in both Android system lists, with
// matching config, permission catalog and in-app settings deep links. Grants remain owner action.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const manifest = read('app/src/main/AndroidManifest.xml');

test('manifest declares SYSTEM_ALERT_WINDOW so the app appears in Draw over other apps', () => {
  assert.match(manifest, /<uses-permission android:name="android\.permission\.SYSTEM_ALERT_WINDOW"\s*\/>/);
  const audit = read('app/src/main/java/dev/phoneserver/PermissionAuditCore.kt');
  assert.match(audit, /Entry\("android\.permission\.SYSTEM_ALERT_WINDOW", Kind\.SPECIAL, true\)/);
  const center = read('app/src/main/java/dev/phoneserver/PermissionCenter.kt');
  assert.match(center, /out\["\$\{P\}SYSTEM_ALERT_WINDOW"\] = Settings\.canDrawOverlays\(ctx\)/);
  assert.match(center, /"special:overlay", "\$\{P\}SYSTEM_ALERT_WINDOW" -> pc\.requestOverlayPermission\(\)/);
});

test('manifest declares the accessibility service with permission, intent filter and config', () => {
  const svc = manifest.slice(manifest.indexOf('android:name=".PhoneAccessibilityService"') - 200, manifest.indexOf('android:name=".PhoneAccessibilityService"') + 700);
  assert.ok(svc.length > 100, 'service declared');
  assert.match(svc, /android:exported="true"/);
  assert.match(svc, /android:permission="android\.permission\.BIND_ACCESSIBILITY_SERVICE"/);
  assert.match(svc, /android\.accessibilityservice\.AccessibilityService/);
  assert.match(svc, /android:name="android\.accessibilityservice"/);
  assert.match(svc, /android:resource="@xml\/accessibility_service_config"/);
  const cfg = read('app/src/main/res/xml/accessibility_service_config.xml');
  assert.match(cfg, /android:accessibilityEventTypes="typeWindowStateChanged"/);
  assert.match(cfg, /android:accessibilityFeedbackType="feedbackGeneric"/);
  assert.match(cfg, /android:canRetrieveWindowContent="false"/);
  assert.match(cfg, /android:description="@string\/accessibility_service_description"/);
  const service = read('app/src/main/java/dev/phoneserver/PhoneAccessibilityService.kt');
  assert.match(service, /class PhoneAccessibilityService : AccessibilityService\(\)/);
  assert.match(service, /override fun onAccessibilityEvent\(/);
  assert.match(service, /override fun onInterrupt\(\)/);
  assert.doesNotMatch(service, /Log\.|println|textContent|event\.text/, 'service never logs or reads content');
  // Localized description exists in all three Android catalogues.
  for (const dir of ['values', 'values-ar', 'values-pt-rBR']) {
    const strings = read(`app/src/main/res/${dir}/strings.xml`);
    assert.match(strings, /<string name="accessibility_service_description">/, dir);
    assert.match(strings, /<string name="accessibility_service_label">/, dir);
  }
});

test('in-app permission guidance deep-links both system screens and the catalog stays in sync', () => {
  const center = read('app/src/main/java/dev/phoneserver/PermissionCenter.kt');
  assert.match(center, /"special:accessibility" -> start\(ctx, Intent\(Settings\.ACTION_ACCESSIBILITY_SETTINGS\)\)/);
  assert.match(center, /requestOverlayPermission\(\)/);
  const html = read('app/src/main/assets/dashboard.html');
  assert.match(html, /phone\.perm\.special\./, 'dashboard renders special permission labels from the catalogue');
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const key of ['phone.perm.special.overlay', 'phone.perm.special.accessibility'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  const audit = read('app/src/main/java/dev/phoneserver/PermissionAuditCore.kt');
  assert.match(audit, /CATALOG\.size == 36/);
  assert.match(audit, /verifyCatalogSize\(\): Boolean = CATALOG\.size == 36/);
});
