#!/bin/bash
# Запуск scrcpy с проверенными параметрами + остановка qfp-daemon (до перезагрузки бокса).
# Откат qfp-daemon: adb shell setprop ctl.start qfp-daemon
#
# Устройство: ANDROID_SERIAL, если задан, иначе первое устройство, подключённое по USB (бокс).
# Так скрипт работает и когда к adb подключены другие устройства по сети (например, телевизор).
if [ -z "$ANDROID_SERIAL" ]; then
  adb start-server >/dev/null 2>&1
  for i in $(seq 1 30); do
    ANDROID_SERIAL=$(adb devices -l | awk '/ usb:/ && $2 == "device" { print $1; exit }')
    [ -n "$ANDROID_SERIAL" ] && break
    [ "$i" = 1 ] && echo "жду бокс по USB…"
    sleep 1
  done
  [ -n "$ANDROID_SERIAL" ] || { echo "бокс по USB не найден (adb devices -l)"; exit 1; }
fi
export ANDROID_SERIAL
echo "устройство: $ANDROID_SERIAL"
if [ "$(adb shell getprop init.svc.qfp-daemon | tr -d '\r')" != "stopped" ]; then
  adb shell setprop ctl.stop qfp-daemon && echo "qfp-daemon остановлен"
fi
exec scrcpy -s "$ANDROID_SERIAL" --no-audio --video-codec=h264 --max-size=1280 --max-fps=30 --video-bit-rate=4M "$@"
