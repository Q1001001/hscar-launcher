#!/bin/bash
# Сборка оверлеев (RRO) overlays/navhide и overlays/sysui, подпись платформенным ключом AOSP.
# Нужны: Android SDK (build-tools, platforms/android-34), LiteLauncher/keys/platform.jks (tools/make_platform_keystore.sh).
# navhide.apk копируется в assets лаунчера — он ставит его сам.
set -euo pipefail
cd "$(dirname "$0")/.."
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
B=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
KS=LiteLauncher/keys/platform.jks
[ -f $KS ] || { echo "нет $KS — запустите tools/make_platform_keystore.sh"; exit 1; }
for o in navhide sysui; do
  ( cd overlays/$o
    rm -rf build && mkdir build
    "$B/aapt2" compile --dir res -o build/res.zip
    "$B/aapt2" link -o build/unsigned.apk --manifest AndroidManifest.xml -I "$SDK/platforms/android-34/android.jar" \
        build/res.zip --min-sdk-version 30 --target-sdk-version 33
    "$B/zipalign" -f 4 build/unsigned.apk build/aligned.apk
    "$B/apksigner" sign --ks ../../$KS --ks-pass pass:android --ks-key-alias platform --key-pass pass:android \
        --out $o.apk build/aligned.apk
    echo "overlays/$o/$o.apk" )
done
cp overlays/navhide/navhide.apk LiteLauncher/app/src/main/assets/navhide.apk
