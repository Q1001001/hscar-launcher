#!/bin/bash
# HSCar Launcher — установщик для Mac (и Linux). Запускается из «Install-HSCar-Mac.command».
#   install.sh            — установка
#   install.sh uninstall  — удаление HSCar и возврат заводского состояния
set -u
cd "$(dirname "$0")"
HERE=$(pwd)
ROOT=$(cd .. && pwd)
DEV=/data/local/tmp/hscar
MODE=${1:-install}

c_ok=$'\033[32m'; c_warn=$'\033[33m'; c_err=$'\033[31m'; c_b=$'\033[1m'; c_0=$'\033[0m'
step() { echo; echo "${c_b}▶ $*${c_0}"; }
warn() { echo "${c_warn}  $*${c_0}"; }
die()  { echo; echo "${c_err}✖ $*${c_0}"; echo; read -r -p "Нажмите Enter, чтобы закрыть окно… " _; exit 1; }
ask()  { local a; read -r -p "  $1 [д/н]: " a; case "$a" in [дДyY]*) return 0;; *) return 1;; esac; }
val()  { echo "$2" | tr -d '\r' | sed -n "s/^$1=//p" | head -1; }

APK=$(ls "$ROOT"/HSCar-*.apk 2>/dev/null | sort -V | tail -1)
VER=$(basename "${APK:-HSCar-?.apk}" .apk | sed 's/^HSCar-//')
echo "${c_b}HSCar Launcher $VER — $( [ "$MODE" = uninstall ] && echo удаление || echo установка )${c_0}"

# ---------------------------------------------------------------- adb
step "Ищу adb"
ADB=""
for a in "$HERE/platform-tools/adb" "$(command -v adb 2>/dev/null)"; do
  [ -n "$a" ] && [ -x "$a" ] && { ADB=$a; break; }
done
if [ -z "$ADB" ]; then
  case "$(uname)" in Darwin) OS=darwin ;; *) OS=linux ;; esac
  URL="https://dl.google.com/android/repository/platform-tools-latest-$OS.zip"
  echo "  adb не найден. Скачаю официальный Android SDK Platform-Tools от Google (~8 МБ):"
  echo "  $URL"
  echo "  (условия использования: https://developer.android.com/studio/releases/platform-tools)"
  ask "Скачать?" || die "Без adb установка невозможна."
  curl -fL --progress-bar -o "$HERE/platform-tools.zip" "$URL" || die "Не удалось скачать. Проверьте интернет."
  unzip -q -o "$HERE/platform-tools.zip" -d "$HERE" && rm -f "$HERE/platform-tools.zip" || die "Не удалось распаковать архив."
  xattr -dr com.apple.quarantine "$HERE/platform-tools" 2>/dev/null
  ADB="$HERE/platform-tools/adb"
fi
echo "  $ADB"
sh_() { "$ADB" shell "$@" | tr -d '\r'; return ${PIPESTATUS[0]}; }

# ---------------------------------------------------------------- бокс
step "Подключение к боксу"
echo "  Соедините бокс с компьютером USB-кабелем (бокс питается от этого же кабеля)."
"$ADB" start-server >/dev/null 2>&1
# Бокс — устройство, подключённое по USB (или ANDROID_SERIAL): к adb могут быть подключены и другие
# устройства по сети (телевизор и т. п.), и тогда команды без -s отказываются работать.
for i in $(seq 1 90); do
  if [ -n "${ANDROID_SERIAL:-}" ]; then line=$("$ADB" devices -l | tr -d '\r' | awk -v s="$ANDROID_SERIAL" '$1 == s')
  else line=$("$ADB" devices -l | tr -d '\r' | awk '/ usb:/ { print; exit }'); fi
  st=$(echo "$line" | awk '{ print $2 }')
  if [ "$st" = device ]; then export ANDROID_SERIAL=$(echo "$line" | awk '{ print $1 }'); break; fi
  case "$st" in *unauthorized*) [ $((i % 10)) = 1 ] && warn "Бокс просит разрешить отладку — нажмите «Разрешить» на его экране." ;; esac
  [ $((i % 15)) = 1 ] && echo "  жду бокс… (если долго — другой кабель или порт USB; бокс должен полностью загрузиться)"
  sleep 2
done
[ "$st" = device ] || die "Бокс не найден. Проверьте кабель и повторите."
CHK=$(sh_ "id -u")
[ "$CHK" = 0 ] || die "adb на этом боксе работает без прав root — такой бокс установщик не поддерживает."
echo "  бокс подключён ($("$ADB" get-serialno | tr -d '\r'))"

step "Копирую файлы на бокс"
"$ADB" shell "mkdir -p $DEV" >/dev/null
"$ADB" push "$HERE/payload/." $DEV/ >/dev/null || die "Не удалось скопировать файлы."
[ -n "$APK" ] || die "Не найден HSCar-<версия>.apk рядом с установщиком."
"$ADB" push "$APK" $DEV/HSCar.apk >/dev/null || die "Не удалось скопировать $APK."
INFO=$(sh_ "sh $DEV/setup.sh check")
MAGISK=$(val MAGISK "$INFO"); TESTED=$(val TESTED "$INFO"); SLOT=$(val SLOT "$INFO")
echo "  прошивка $(val BUILD "$INFO"), Android SDK $(val SDK "$INFO"), Magisk: $MAGISK"

reboot_wait() {
  step "Перезагружаю бокс"
  "$ADB" reboot
  sleep 5; "$ADB" wait-for-device
  for i in $(seq 1 90); do [ "$(sh_ getprop sys.boot_completed 2>/dev/null)" = 1 ] && break; sleep 2; done
  echo "  загрузился, жду применения настроек (~30 с)…"; sleep 30
}

# ---------------------------------------------------------------- удаление
if [ "$MODE" = uninstall ]; then
  ask "Удалить HSCar и вернуть штатный лаунчер?" || die "Отменено."
  step "Удаляю HSCar"
  sh_ "sh $DEV/setup.sh uninstall" || die "Удаление не удалось."
  if [ "$MAGISK" != none ]; then
    IMG=$(ls -t "$ROOT"/backup/*/boot"$SLOT".img 2>/dev/null | head -1)
    if [ -n "$IMG" ] && [ -f "$IMG.sha256" ]; then
      echo "  Найдена резервная копия загрузочного раздела: $IMG"
      if ask "Вернуть исходный загрузочный раздел (удалить Magisk)?"; then
        "$ADB" push "$IMG" $DEV/restore.img >/dev/null || die "Не удалось скопировать резервную копию."
        sh_ "sh $DEV/setup.sh restore-boot $(cat "$IMG.sha256")" || die "Восстановление не удалось — бокс не тронут."
      fi
    else
      warn "Magisk остаётся: резервной копии загрузочного раздела в папке backup нет. Он ничему не мешает."
    fi
  fi
  reboot_wait
  echo; echo "${c_ok}✔ HSCar удалён.${c_0}"; read -r -p "Нажмите Enter, чтобы закрыть окно… " _; exit 0
fi

# ---------------------------------------------------------------- установка
step "Устанавливаю HSCar"
sh_ "sh $DEV/setup.sh app" || die "Установка не удалась (см. сообщение выше)."

FULL=0
if [ "$MAGISK" != none ]; then
  step "Расширенный режим (Magisk уже установлен)"
  sh_ "sh $DEV/setup.sh boot-script" || die "Не удалось установить скрипт загрузки."
  FULL=1
elif [ "$TESTED" = 1 ]; then
  step "Расширенный режим"
  cat <<'EOF'
  Даёт: пороги троттлинга 65/70 °C вместо 50/53 °C (бокс не сбрасывает частоты в жару),
  все 4 больших ядра (меньше рывков), без записи системного журнала на флеш.
  Для этого на загрузочный раздел ставится Magisk. Исходный раздел сначала сохраняется
  на этот компьютер (папка backup) — удалить всё можно «Uninstall-HSCar».
  Обновления системы по воздуху будут отключены (они стёрли бы Magisk).
EOF
  if ask "Включить расширенный режим?"; then
    PREP=$(sh_ "sh $DEV/setup.sh magisk-prep"); rc=$?
    echo "$PREP" | grep -v '=' ; [ $rc = 0 ] || die "Подготовка Magisk не удалась — бокс не изменён."
    BSHA=$(val BACKUP_SHA "$PREP"); PSHA=$(val PATCHED_SHA "$PREP")
    DIR="$ROOT/backup/$("$ADB" get-serialno | tr -d '\r')_$(date +%Y%m%d_%H%M)"
    mkdir -p "$DIR"
    "$ADB" pull "$(val BACKUP "$PREP")" "$DIR/boot$SLOT.img" >/dev/null || die "Не удалось сохранить резервную копию — бокс не изменён."
    [ "$(shasum -a 256 "$DIR/boot$SLOT.img" | cut -d' ' -f1)" = "$BSHA" ] || die "Резервная копия повреждена — бокс не изменён."
    echo "$BSHA" > "$DIR/boot$SLOT.img.sha256"
    echo "  резервная копия: $DIR/boot$SLOT.img"
    sh_ "sh $DEV/setup.sh magisk-flash $PSHA" || die "Запись не удалась (см. выше)."
    FULL=1
  else
    echo "  пропущено — пороги троттлинга и ядра останутся заводскими."
  fi
else
  warn "Расширенный режим для этой прошивки не проверен — установлен только лаунчер."
fi

reboot_wait
step "Проверка"
V=$(sh_ "sh $DEV/setup.sh verify")
echo "  лаунчер по умолчанию: $(val HOME "$V")"
echo "  оверлей навигационной панели: $(val NAVHIDE "$V")"
if [ $FULL = 1 ]; then
  echo "  Magisk: $(val MAGISK "$V"), пороги: $(val TRIPS "$V"), больших ядер минимум: $(val BIGCORES "$V")"
fi
"$ADB" shell "rm -f $DEV/*.apk $DEV/*.zip; rm -rf $DEV/magisk" >/dev/null 2>&1

step "Режим для машины"
cat <<'EOF'
  Сейчас бокс в режиме «Отладка»: он виден компьютеру, но не магнитоле. Чтобы бокс показывал экран
  на магнитоле через CarPlay, нужен режим «Машина». В нём adb по USB не работает — вернуть «Отладку»
  для следующего обновления можно в HSCar → Система → Режим бокса.
EOF
if ask "Перевести бокс в режим «Машина» и перезагрузить?"; then
  sh_ "sh $DEV/setup.sh carmode" || die "Не удалось выбрать режим «Машина»."
  "$ADB" reboot
  echo; echo "${c_ok}✔ Готово. Бокс перезагружается в режиме «Машина» — отключите его и подключите к магнитоле.${c_0}"
else
  echo; echo "${c_ok}✔ Готово. Перед поездкой включите HSCar → Система → Режим бокса → «Машина».${c_0}"
fi
echo "  Настройки — список приложений → плитка «HSCar»."
read -r -p "Нажмите Enter, чтобы закрыть окно… " _
