#!/bin/bash
pwd
ls -la /root/workspace/phone-server/app/build/intermediates/packaged_manifests/fullDebug/processFullDebugManifestForPackage/universal/AndroidManifest.xml
/root/workspace/phone-server/aapt2-wrapper link -o /dev/null --manifest /root/workspace/phone-server/app/build/intermediates/packaged_manifests/fullDebug/processFullDebugManifestForPackage/universal/AndroidManifest.xml -I .tools/android-sdk/platforms/android-36/android.jar 2>&1
