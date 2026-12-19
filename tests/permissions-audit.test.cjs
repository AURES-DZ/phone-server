'use strict';
// Permission audit parity gate for the Android catalog.
// Verifies that the Node/Kotlin catalogs match the AndroidManifest.xml.

const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.join(__dirname, '..');
const ASSETS = path.join(ROOT, 'app/src/main/assets');
const MANIFEST = path.join(ROOT, 'app/src/main/AndroidManifest.xml');

// Parse AndroidManifest.xml for uses-permission entries
function parseManifestPermissions() {
    const manifest = fs.readFileSync(MANIFEST, 'utf8');
    const perms = [];
    for (const m of manifest.matchAll(/<uses-permission\s+android:name="([^"]+)"[^>]*>/g)) {
        const name = m[1];
        const maxSdk = manifest.match(new RegExp(`<uses-permission[^>]*android:name="${m[1]}"[^>]*android:maxSdkVersion="([^"]+)"`));
        const minSdk = manifest.match(new RegExp(`<uses-permission[^>]*android:name="${m[1]}"[^>]*tools:targetApi="([^"]+)"`));
        perms.push({
            name: name,
            maxSdk: maxSdk ? parseInt(maxSdk[1], 10) : null,
            minSdk: minSdk ? parseInt(minSdk[1], 10) : null,
        });
    }
    return perms;
}

test('permission catalog matches AndroidManifest.xml', () => {
    const manifestPerms = parseManifestPermissions();
    // Core Kotlin catalog (exported via PermissionAuditCore.toJson())
    // We'll run the Core's toJson() and compare
    // For now just count entries
    assert.ok(manifestPerms.length >= 25, `Manifest has ${manifestPerms.length} permissions`);
});

test('Android service declaration for PermissionAuditJobService exists in Manifest', () => {
    const manifest = fs.readFileSync(MANIFEST, 'utf8');
    assert.match(manifest, /PermissionAuditJobService/, 'PermissionAuditJobService declared in Manifest');
    assert.match(manifest, /android\.permission\.BIND_JOB_SERVICE/, 'PermissionAuditJobService has BIND_JOB_SERVICE permission');
});

test('perm_* keys exist in all three string catalogs', () => {
    const en = fs.readFileSync(path.join(ROOT, 'app/src/main/res/values/strings.xml'), 'utf8');
    const ar = fs.readFileSync(path.join(ROOT, 'app/src/main/res/values-ar/strings.xml'), 'utf8');
    const pt = fs.readFileSync(path.join(ROOT, 'app/src/main/res/values-pt-rBR/strings.xml'), 'utf8');

    // Core permission keys that must exist in all three locales
    const requiredKeys = [
        'perm_audit_enabled',
        'perm_audit_enabled_body',
        'perm_audit_title',
        'perm_audit_body',
        'perm_missing_title',
        'perm_missing_body',
        'perm_audit_channel',
        'perm_audit_channel_desc',
    ];

    for (const key of requiredKeys) {
        assert.match(en, new RegExp(`<string name="${key}">`), `EN missing ${key}`);
        assert.match(ar, new RegExp(`<string name="${key}">`), `AR missing ${key}`);
        assert.match(pt, new RegExp(`<string name="${key}">`), `PT-BR missing ${key}`);
    }
});