#!/bin/bash
# Полный дамп разделов бокса на Mac (кроме userdata). На устройстве только чтение (dd из блочных устройств).
# Запуск из папки tbox:  bash tools/backup.sh            — все разделы, кроме userdata
#                         SKIP_SHA=1 bash tools/backup.sh — без сверки sha256 (быстрее)
set -u
cd "$(dirname "$0")/.." || exit 1
command -v adb >/dev/null || { echo "нет adb"; exit 1; }
[ "$(adb shell id -u | tr -d '\r')" = "0" ] || { echo "adb не root"; exit 1; }

BN=$(adb shell 'for d in /dev/block/by-name /dev/block/bootdevice/by-name; do [ -d $d ] && { echo $d; break; }; done' | tr -d '\r')
[ -n "$BN" ] || { echo "не найден каталог by-name"; exit 1; }
PARTS=$(adb shell "ls $BN" | tr -d '\r' | grep -vE '^(userdata|sd[a-z])$')   # sd[a-z] — целые LUN (sda включает userdata), их GPT сохраняется отдельно

TOTAL=0
for p in $PARTS; do
  s=$(adb shell "blockdev --getsize64 $BN/$p 2>/dev/null" | tr -d '\r'); TOTAL=$((TOTAL + ${s:-0}))
done
FREE=$(df -k . | awk 'NR==2{print $4*1024}')
echo "Разделов: $(echo $PARTS | wc -w), объём: $((TOTAL/1048576)) МБ, свободно на Mac: $((FREE/1048576)) МБ"
[ "$TOTAL" -lt "$FREE" ] || { echo "Не хватает места"; exit 1; }
[ -n "${YES:-}" ] || { read -r -p "Начать? [y/N] " a; [ "$a" = "y" ] || exit 0; }

D=backup_$(date +%Y%m%d_%H%M); mkdir -p "$D"
adb shell "ls -l $BN" > "$D/partitions.txt"
adb shell getprop > "$D/getprop.txt"
adb shell 'getprop ro.boot.slot_suffix; lpdump 2>&1' > "$D/slot_and_lpdump.txt"

# GPT каждого LUN: первый и последний 1 МБ (основная и резервная таблицы)
for l in $(adb shell 'ls /dev/block/ | grep -E "^sd[a-z]$"' | tr -d '\r'); do
  sz=$(adb shell "blockdev --getsize64 /dev/block/$l" | tr -d '\r')
  adb exec-out "dd if=/dev/block/$l bs=1048576 count=1 2>/dev/null" > "$D/gpt_${l}_head.bin"
  adb exec-out "dd if=/dev/block/$l bs=1048576 skip=$((sz/1048576-1)) count=1 2>/dev/null" > "$D/gpt_${l}_tail.bin"
  echo "$l $sz" >> "$D/luns.txt"
done

: > "$D/SHA256SUMS"; FAIL=0
for p in $PARTS; do
  s=$(adb shell "blockdev --getsize64 $BN/$p" | tr -d '\r')
  printf '%-22s %8s МБ ... ' "$p" "$((s/1048576))"
  adb exec-out "dd if=$BN/$p bs=1048576 2>/dev/null" > "$D/$p.img"
  got=$(stat -f%z "$D/$p.img" 2>/dev/null || stat -c%s "$D/$p.img")
  if [ "$got" != "$s" ]; then echo "РАЗМЕР НЕ СОВПАЛ ($got)"; FAIL=1; continue; fi
  if [ -z "${SKIP_SHA:-}" ]; then
    dev=$(adb shell "sha256sum $BN/$p" | tr -d '\r' | awk '{print $1}')
    loc=$(shasum -a 256 "$D/$p.img" | awk '{print $1}')
    [ "$dev" = "$loc" ] && echo "ok" || { echo "SHA НЕ СОВПАЛ"; FAIL=1; }
    echo "$loc  $p.img" >> "$D/SHA256SUMS"
  else echo "ok (размер)"; fi
done
echo; [ $FAIL = 0 ] && echo "Готово без ошибок: $D" || echo "Есть ошибки — перезапустите для этих разделов"
