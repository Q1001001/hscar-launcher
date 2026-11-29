#!/bin/bash
# Только чтение. Выясняет: 1) чьим ключом подписана прошивка; 2) кто рисует вторую панель.
# Перед запуском откройте на боксе наш лаунчер (главную с тремя зонами).
cd "$(dirname "$0")/.." || exit 1
D=syscheck; mkdir -p $D
adb pull /system/framework/framework-res.apk $D/framework-res.apk >/dev/null
P=$(adb shell pm path com.carsyso.main | head -1 | tr -d '\r' | sed 's/^package://')
[ -n "$P" ] && adb pull "$P" $D/carsyso.apk >/dev/null
adb shell 'dumpsys package com.carsyso.main | grep -E "userId=|sharedUser|codePath|flags=|privateFlags"' > $D/carsyso_pkg.txt
adb shell 'dumpsys package android | grep -m3 -E "signatures|userId="' > $D/android_pkg.txt
adb exec-out screencap -p > $D/screen.png
adb shell 'dumpsys window windows' > $D/window_windows.txt
adb shell 'dumpsys window displays' > $D/window_displays.txt
adb shell 'wm size; wm density; settings get global enable_freeform_support; settings get global force_resizable_activities; settings get global development_settings_enabled' > $D/wm.txt
adb shell 'dumpsys activity activities | head -80' > $D/activities.txt
adb shell 'ls -l /system/priv-app | head -80; getprop | grep -iE "overlayfs|remount|verity"' > $D/system_misc.txt
echo "Готово: папка $D"
