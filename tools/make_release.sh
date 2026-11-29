#!/bin/bash
# Сборка комплекта release/HSCar-<версия>/ и архива release/HSCar-<версия>.zip.
# Документация, скрипты установщика и скриншоты лежат в git; бинарные файлы собираются здесь:
#   HSCar-<версия>.apk, installer/payload/{navhide.apk,bootanimation.zip,Magisk-v31.1.apk}.
# Magisk не хранится в git: берётся из magisk/dl/ или скачивается с GitHub с проверкой SHA-256.
set -euo pipefail
cd "$(dirname "$0")/.."
TOP=$(pwd)
VER=$(sed -n "s/.*versionName '\(.*\)'.*/\1/p" LiteLauncher/app/build.gradle)
R=release/HSCar-$VER
P=$R/installer/payload
MAGISK_URL=https://github.com/topjohnwu/Magisk/releases/download/v31.1/Magisk-v31.1.apk
MAGISK_SHA=89cefac0a318afa39fb3880c45c87b036c05bc1ebf02a7a715b7f8d7c26ac6e7
[ -d $R ] || { echo "нет $R (документация и скрипты установщика)"; exit 1; }
export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}

echo "▶ оверлеи";  tools/build_overlays.sh
echo "▶ APK $VER"; ( cd LiteLauncher && ./gradlew --offline -q assembleRelease )
cp LiteLauncher/app/build/outputs/apk/release/app-release.apk $R/HSCar-$VER.apk
cp overlays/navhide/navhide.apk tools/tbox-thermal.sh $P/
mv $P/tbox-thermal.sh $P/tbox-boot.sh
cp tools/make_bootanim.py $R/extras/

echo "▶ экран загрузки"
python3 tools/make_bootanim.py $P/bootanimation.zip >/dev/null
rm -f "release/HSCar-$VER/installer/payload/bootanimation_preview.png"   # превью генератора в комплект не нужно

echo "▶ Magisk"
M=magisk/dl/Magisk-v31.1.apk
[ -f $M ] || { mkdir -p magisk/dl; curl -fL -o $M $MAGISK_URL; }
[ "$(shasum -a 256 $M | cut -d' ' -f1)" = $MAGISK_SHA ] || { echo "SHA-256 Magisk не совпадает"; exit 1; }
cp $M $P/

chmod +x $R/*.command $R/installer/install.sh
find $R -name .DS_Store -delete
rm -f release/HSCar-$VER.zip
( cd release && zip -qr -X HSCar-$VER.zip HSCar-$VER )
echo "▶ готово: release/HSCar-$VER.zip"
shasum -a 256 $R/HSCar-$VER.apk
