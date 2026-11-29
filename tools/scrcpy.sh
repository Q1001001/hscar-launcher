#!/bin/bash
# Запуск scrcpy с проверенными параметрами + остановка qfp-daemon (до перезагрузки бокса).
# Откат qfp-daemon: adb shell setprop ctl.start qfp-daemon
adb wait-for-device
if [ "$(adb shell getprop init.svc.qfp-daemon | tr -d '\r')" != "stopped" ]; then
  adb shell setprop ctl.stop qfp-daemon && echo "qfp-daemon остановлен"
fi
exec scrcpy --no-audio --video-codec=h264 --max-size=1280 --max-fps=30 --video-bit-rate=4M "$@"
