#!/bin/bash
echo "Testing sandbox access..."
ls -la /root/workspace/phone-server/app/build/intermediates/packaged_manifests/fullDebug/processFullDebugManifestForPackage/universal/AndroidManifest.xml
cat /root/workspace/phone-server/app/build/intermediates/packaged_manifests/fullDebug/processFullDebugManifestForPackage/universal/AndroidManifest.xml | head -5
