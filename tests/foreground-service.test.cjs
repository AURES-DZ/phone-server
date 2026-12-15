// Foreground service contracts: Android 14+ rejects (and kills) a service that asks for a type
// it did not declare in the manifest. 1.0.16 asked for dataSync on a specialUse service and
// stopped as soon as it started. Run with node --test tests/foreground-service.test.cjs.
"use strict";
const {test} = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");

const manifest = fs.readFileSync("app/src/main/AndroidManifest.xml", "utf8");
const server = fs.readFileSync("app/src/main/java/dev/phoneserver/ServerService.kt", "utf8");

/** Manifest names are camelCase; ServiceInfo constants and permissions are UPPER_SNAKE. */
const camelToConstant = {
  specialUse: "SPECIAL_USE",
  dataSync: "DATA_SYNC",
  camera: "CAMERA",
  microphone: "MICROPHONE",
  location: "LOCATION",
  connectedDevice: "CONNECTED_DEVICE",
  mediaPlayback: "MEDIA_PLAYBACK",
  mediaProjection: "MEDIA_PROJECTION",
  phoneCall: "PHONE_CALL",
  remoteMessaging: "REMOTE_MESSAGING",
  shortService: "SHORT_SERVICE",
  systemExempted: "SYSTEM_EXEMPTED",
  health: "HEALTH",
};

function serviceBlock(name) {
  const re = new RegExp(`<service\\s+[^>]*android:name="\\.${name}"[\\s\\S]*?(?:/>|</service>)`);
  const block = re.exec(manifest)?.[0];
  assert.ok(block, `.${name} is missing from AndroidManifest.xml`);
  return block;
}

function declaredTypes(block) {
  const value = /android:foregroundServiceType="([^"]+)"/.exec(block)?.[1] || "";
  return new Set(value.split("|").filter(Boolean));
}

function usedTypes(source) {
  return [...new Set([...source.matchAll(/ServiceInfo\.FOREGROUND_SERVICE_TYPE_([A-Z_]+)/g)].map(m => m[1]))];
}

test("the server only asks for foreground types its manifest declares", () => {
  const block = serviceBlock("ServerService");
  const declared = declaredTypes(block);
  const used = usedTypes(server);
  assert.ok(used.length > 0, "Android 14+ needs an explicit foreground service type");
  for (const type of used) {
    assert.ok(
      [...declared].some(t => camelToConstant[t] === type),
      `ServerService requests ${type} but the manifest only declares ${[...declared].join("|") || "nothing"}`,
    );
    if (type === "DATA_SYNC") {
      assert.match(manifest, /android\.permission\.FOREGROUND_SERVICE_DATA_SYNC/, "dataSync needs its own permission");
    }
  }
});

test("specialUse keeps the permission and the subtype Android 14 requires", () => {
  assert.match(manifest, /android\.permission\.FOREGROUND_SERVICE_SPECIAL_USE/);
  assert.match(serviceBlock("ServerService"), /PROPERTY_SPECIAL_USE_FGS_SUBTYPE/);
  assert.ok(declaredTypes(serviceBlock("ServerService")).has("specialUse"));
});

test("the wake listener only asks for foreground types its manifest declares", () => {
  const block = serviceBlock("WakeListenerService");
  const declared = declaredTypes(block);
  const source = fs.readFileSync("app/src/main/java/dev/phoneserver/WakeListenerService.kt", "utf8");
  const used = usedTypes(source);
  assert.ok(used.length > 0, "wake listener needs an explicit foreground service type");
  for (const type of used) {
    assert.ok(
      [...declared].some(t => camelToConstant[t] === type),
      `WakeListenerService requests ${type} but the manifest only declares ${[...declared].join("|") || "nothing"}`,
    );
  }
  assert.match(block, /PROPERTY_SPECIAL_USE_FGS_SUBTYPE/, "specialUse subtype present");
});

test("camera services declare camera and microphone before asking for them", () => {
  for (const [name, file] of [["CameraService", "app/src/main/java/dev/phoneserver/CameraService.kt"],
    ["DesktopWebcamService", "app/src/main/java/dev/phoneserver/DesktopWebcamService.kt"]]) {
    const block = serviceBlock(name);
    const declared = declaredTypes(block);
    const source = fs.readFileSync(file, "utf8");
    const used = usedTypes(source);
    for (const type of used) {
      assert.ok(
        [...declared].some(t => camelToConstant[t] === type),
        `${name} requests ${type} but the manifest only declares ${[...declared].join("|") || "nothing"}`,
      );
    }
  }
});
