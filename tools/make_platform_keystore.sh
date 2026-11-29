#!/bin/bash
# Создаёт LiteLauncher/keys/platform.jks из ПУБЛИЧНОГО тестового ключа AOSP
# (им подписана прошивка бокса: SHA-256 C8:A2:E9:BC:...:2A:B8). Ничего не меняет на боксе.
set -e
cd "$(dirname "$0")/../LiteLauncher/keys"
BASE=https://android.googlesource.com/platform/build/+/refs/heads/main/target/product/security
curl -fsSL "$BASE/platform.pk8?format=TEXT"      | openssl base64 -d -A > platform.pk8
curl -fsSL "$BASE/platform.x509.pem?format=TEXT" | openssl base64 -d -A > platform.x509.pem
openssl pkcs8 -inform DER -nocrypt -in platform.pk8 -out platform.key.pem
openssl pkcs12 -export -in platform.x509.pem -inkey platform.key.pem -name platform \
        -out platform.p12 -password pass:android
KT=keytool
command -v keytool >/dev/null || KT="/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool"
rm -f platform.jks
"$KT" -importkeystore -srckeystore platform.p12 -srcstoretype PKCS12 -srcstorepass android \
      -destkeystore platform.jks -deststoretype JKS -deststorepass android -destkeypass android -alias platform -noprompt
rm -f platform.p12 platform.key.pem
FP=$("$KT" -list -v -keystore platform.jks -storepass android | grep "SHA256:" | head -1 | awk '{print $2}')
echo "SHA256 ключа: $FP"
if [ "$FP" = "C8:A2:E9:BC:CF:59:7C:2F:B6:DC:66:BE:E2:93:FC:13:F2:FC:47:EC:77:BC:6B:2B:0D:52:C1:1F:51:19:2A:B8" ]; then
  echo "OK: совпадает с сертификатом прошивки"
else
  echo "НЕ СОВПАДАЕТ с прошивкой — не устанавливайте системную сборку"; exit 1
fi
