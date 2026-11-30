#!/system/bin/sh
# HSCar Launcher — установка на самом боксе. Запускается установщиком с компьютера:
#   adb shell sh /data/local/tmp/hscar/setup.sh <этап> [аргументы]
# adbd на боксе работает от root — поэтому скрипту доступны разделы и /data/adb.
#
# Этапы: check | app | magisk-prep | magisk-flash <sha> | boot-script | verify | carmode | uninstall | restore-boot <sha>
# Строки вида КЛЮЧ=ЗНАЧЕНИЕ читает установщик, остальное — сообщения для пользователя.

D=/data/local/tmp/hscar
M=$D/magisk
B=$D/backup
PKG=ru.tbox.lite
SLOT=$(getprop ro.boot.slot_suffix)
PART=/dev/block/by-name/boot$SLOT

# Прошивка, на которой проверен автоматический Magisk (патч загрузочного раздела).
TESTED_BOARD=sdm660
TESTED_BUILD=SC218-T6.00.05
TESTED_INC=eng.zhangz.20251231.152214

say()  { echo "  $*"; }
ok()   { echo "  [OK] $*"; }
fail() { echo "  [ОШИБКА] $*"; exit 1; }

sha() { sha256sum "$1" | cut -d' ' -f1; }

magisk_ver() {
  v=$(magisk -V 2>/dev/null)
  [ -n "$v" ] && [ -x /data/adb/magisk/magisk ] && echo "$v" || echo none
}

case "$1" in

check)
  echo "ROOT=$(id -u)"
  echo "SDK=$(getprop ro.build.version.sdk)"
  echo "BOARD=$(getprop ro.product.board)"
  echo "BUILD=$(getprop ro.build.display.id)"
  echo "SLOT=$SLOT"
  echo "MAGISK=$(magisk_ver)"
  if [ "$(getprop ro.product.board)" = $TESTED_BOARD ] && [ "$(getprop ro.build.display.id)" = $TESTED_BUILD ] \
     && [ "$(getprop ro.build.version.incremental)" = $TESTED_INC ] && [ -n "$SLOT" ] && [ -e "$PART" ]; then
    echo "TESTED=1"
  else
    echo "TESTED=0"
  fi
  echo "HSCAR=$(dumpsys package $PKG 2>/dev/null | grep -m1 versionName= | sed 's/.*versionName=//')"
  ;;

app)
  [ "$(getprop ro.build.version.sdk)" = 33 ] || fail "нужен Android 13, на боксе SDK $(getprop ro.build.version.sdk)"
  say "Устанавливаю лаунчер…"
  out=$(pm install -r -g $D/HSCar.apk 2>&1)
  case "$out" in
    *Success*) ok "HSCar установлен" ;;
    *SHARED_USER_INCOMPATIBLE*|*SIGNATURE*|*NO_MATCHING_ABIS*)
      fail "прошивка бокса подписана не тестовым ключом AOSP — HSCar на ней работать не может ($out)" ;;
    *) fail "установка не удалась: $out" ;;
  esac
  # Оверлей «убрать старую навигационную панель»: лаунчер ставит его и сам, но так надёжнее.
  pm install -r $D/navhide.apk >/dev/null 2>&1 && ok "оверлей навигационной панели установлен"
  cmd package set-home-activity $PKG/.MainActivity >/dev/null 2>&1 && ok "HSCar — лаунчер по умолчанию"
  # Штатный лаунчер мелькал своим экраном при загрузке. Включить обратно: HSCar → Система → Лаунчер по умолчанию.
  if pm list packages -e 2>/dev/null | grep -qx package:com.android.launcher3; then
    pm disable-user --user 0 com.android.launcher3 >/dev/null 2>&1 && ok "штатный лаунчер отключён"
  fi
  if [ -f $D/bootanimation.zip ]; then
    cp $D/bootanimation.zip /data/bootanimation.zip && chmod 644 /data/bootanimation.zip && ok "экран загрузки HSCar установлен"
  fi
  input keyevent KEYCODE_HOME
  ;;

magisk-prep)
  [ -e "$PART" ] || fail "не найден загрузочный раздел $PART"
  mkdir -p $B
  say "Сохраняю загрузочный раздел boot$SLOT…"
  dd if=$PART of=$B/boot$SLOT.img bs=1048576 2>/dev/null || fail "не удалось прочитать $PART"
  sha $B/boot$SLOT.img > $B/boot$SLOT.img.sha256
  echo "BACKUP=$B/boot$SLOT.img"
  echo "BACKUP_SHA=$(cat $B/boot$SLOT.img.sha256)"
  say "Готовлю Magisk…"
  rm -rf $M && mkdir -p $M/x || fail "нет места в /data/local/tmp"
  unzip -q -o $D/Magisk-v31.1.apk 'lib/arm64-v8a/*' 'assets/*' -d $M/x || fail "не удалось распаковать Magisk"
  for f in busybox magiskboot magiskinit magiskpolicy magisk init-ld; do
    cp $M/x/lib/arm64-v8a/lib$f.so $M/$f || fail "в Magisk нет $f"
  done
  for f in boot_patch.sh util_functions.sh addon.d.sh; do cp $M/x/assets/$f $M/$f || fail "в Magisk нет $f"; done
  chmod 755 $M/*
  cp "${SRC_IMG:-$B/boot$SLOT.img}" $M/boot.img
  cd $M && KEEPVERITY=true KEEPFORCEENCRYPT=true BOOTMODE=true ./busybox sh ./boot_patch.sh boot.img >$M/patch.log 2>&1
  [ -s $M/new-boot.img ] || { cat $M/patch.log; fail "Magisk не смог пропатчить загрузочный раздел"; }
  echo "PATCHED_SHA=$(sha $M/new-boot.img)"
  ok "загрузочный раздел пропатчен"
  ;;

magisk-flash)
  [ -n "$2" ] && [ "$(sha $M/new-boot.img)" = "$2" ] || fail "пропатченный образ не совпадает с проверенным — запись отменена"
  [ -s $B/boot$SLOT.img ] || fail "нет резервной копии — запись отменена"
  say "Записываю загрузочный раздел boot$SLOT…"
  dd if=$M/new-boot.img of=$PART bs=1048576 2>/dev/null; sync
  n=$(stat -c %s $M/new-boot.img)
  if [ "$(head -c $n $PART | sha256sum | cut -d' ' -f1)" != "$2" ]; then
    dd if=$B/boot$SLOT.img of=$PART bs=1048576 2>/dev/null; sync
    fail "проверка записи не прошла — возвращён исходный раздел"
  fi
  ok "загрузочный раздел записан и проверен"
  # Окружение Magisk (обычно его раскладывает приложение Magisk; здесь — без приложения).
  mkdir -p /data/adb/magisk
  for f in busybox magiskboot magiskinit magiskpolicy magisk init-ld boot_patch.sh util_functions.sh addon.d.sh; do
    cp $M/$f /data/adb/magisk/$f
  done
  chmod 755 /data/adb/magisk/*; chown -R 0:0 /data/adb/magisk; chmod 700 /data/adb
  ok "окружение Magisk разложено"
  exec sh $0 boot-script
  ;;

boot-script)
  mkdir -p /data/adb/service.d
  cp $D/tbox-boot.sh /data/adb/service.d/tbox-boot.sh && chmod 755 /data/adb/service.d/tbox-boot.sh || fail "не удалось записать скрипт загрузки"
  rm -f /data/adb/service.d/tbox-thermal.sh       # прежнее имя того же скрипта
  ok "скрипт загрузки HSCar установлен"
  # Рекомендуемые значения — только если пользователь ещё ничего не выбирал в настройках HSCar.
  [ -z "$(getprop persist.tbox.thermal.trip0)" ] && setprop persist.tbox.thermal.trip0 65000 && setprop persist.tbox.thermal.trip1 70000 \
    && ok "пороги троттлинга 65/70 °C"
  [ -z "$(getprop persist.tbox.perf.bigcores)" ] && setprop persist.tbox.perf.bigcores 1 && ok "все 4 больших ядра активны"
  [ -z "$(getprop persist.tbox.perf.nosavelog)" ] && setprop persist.tbox.perf.nosavelog 1 && ok "системный журнал не пишется на флеш"
  # Обновление по воздуху перезаписало бы загрузочный раздел вместе с Magisk.
  for p in com.abupdate.fota_demo_iot com.suding.ota; do
    pm list packages -e 2>/dev/null | grep -qx package:$p && pm disable-user --user 0 $p >/dev/null 2>&1 && ok "обновления по воздуху отключены ($p)"
  done
  true
  ;;

verify)
  echo "MAGISK=$(magisk_ver)"
  echo "HOME=$(cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN 2>/dev/null | tail -1)"
  echo "NAVHIDE=$(cmd overlay list android 2>/dev/null | grep ru.tbox.navhide | cut -c1-3)"
  for z in /sys/class/thermal/thermal_zone*; do
    [ "$(cat $z/type 2>/dev/null)" = quiet-therm-step ] || continue
    echo "TRIPS=$(cat $z/trip_point_0_temp)/$(cat $z/trip_point_1_temp)"
  done
  echo "BIGCORES=$(cat /sys/devices/system/cpu/cpu4/core_ctl/min_cpus 2>/dev/null)"
  ;;

carmode)
  # Режим «Машина»: бокс представляется магнитоле как iPhone (CarPlay). Применяется скриптом прошивки при загрузке.
  setprop persist.sdcarplay.reverse.disable 0
  [ "$(getprop persist.sdcarplay.reverse.disable)" = 0 ] || fail "не удалось выбрать режим «Машина»"
  ok "выбран режим «Машина» — включится после перезагрузки"
  ;;

uninstall)
  pm enable com.android.launcher3 >/dev/null 2>&1
  cmd package set-home-activity com.android.launcher3/.uioverrides.QuickstepLauncher >/dev/null 2>&1 && ok "штатный лаунчер включён"
  for p in $PKG ru.tbox.navhide ru.tbox.sysui; do pm uninstall $p >/dev/null 2>&1 && ok "удалён $p"; done
  rm -f /data/bootanimation.zip && ok "экран загрузки — штатный"
  rm -f /data/adb/service.d/tbox-boot.sh /data/adb/service.d/tbox-thermal.sh
  for k in persist.tbox.thermal.trip0 persist.tbox.thermal.trip1 persist.tbox.perf.bigcores persist.tbox.perf.nosavelog; do setprop $k ""; done
  for p in com.abupdate.fota_demo_iot com.suding.ota; do pm enable $p >/dev/null 2>&1; done
  ok "настройки HSCar сброшены, обновления по воздуху включены"
  ;;

restore-boot)
  [ -n "$2" ] && [ -s $D/restore.img ] && [ "$(sha $D/restore.img)" = "$2" ] || fail "резервная копия повреждена — запись отменена"
  dd if=$D/restore.img of=$PART bs=1048576 2>/dev/null; sync
  n=$(stat -c %s $D/restore.img)
  [ "$(head -c $n $PART | sha256sum | cut -d' ' -f1)" = "$2" ] || fail "проверка записи не прошла"
  rm -rf /data/adb/magisk
  ok "исходный загрузочный раздел восстановлен, Magisk удалён"
  ;;

*)
  echo "этапы: check | app | magisk-prep | magisk-flash <sha> | boot-script | verify | uninstall | restore-boot <sha>"
  exit 2 ;;
esac
