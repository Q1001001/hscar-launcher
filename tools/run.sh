#!/bin/bash
# Запуск из папки tbox на Mac:  bash tools/run.sh check|start|snap|stop
# Все действия на устройстве — только чтение; запись только в /data/local/tmp.
set -u
cd "$(dirname "$0")/.." || exit 1
command -v adb >/dev/null || { echo "adb не найден в PATH (brew install android-platform-tools)"; exit 1; }
A="adb shell"
TS=$(date +%Y%m%d_%H%M%S)
case "${1:-}" in
check)
  { adb devices; $A getprop ro.build.fingerprint; $A id; $A uptime; $A getenforce
    $A 'ls /proc/pressure 2>&1; ls /data/tombstones | tail -20'; } 2>&1 | tee check.txt ;;
start)
  adb push tools/thermal_log.sh /data/local/tmp/thermal_log.sh
  $A 'pkill -f thermal_log.sh; rm -f /data/local/tmp/thermal_log.txt /data/local/tmp/thermal_log.txt.1; chmod 755 /data/local/tmp/thermal_log.sh'
  $A "nohup sh /data/local/tmp/thermal_log.sh >/dev/null 2>&1 &"
  sleep 12
  if $A 'grep -q "cpu0 cur=[0-9]" /data/local/tmp/thermal_log.txt'; then
    echo "OK: логгер пишет реальные значения:"; $A 'grep -m3 -E "^(F|G|ISO) " /data/local/tmp/thermal_log.txt'
  else
    echo "ОШИБКА: значений sysfs в логе нет, пришлите вывод:"; $A 'head -c 1500 /data/local/tmp/thermal_log.txt'; exit 1
  fi
  echo "Лог идёт. Запускайте сценарий нагрузки; через 10–15 минут — bash tools/run.sh snap" ;;
snap)
  D=snap_$TS; mkdir -p $D; echo "-> $D"
  $A 'top -b -n 1 -m 25' > $D/top.txt
  $A 'top -H -b -n 1 -m 40' > $D/top_threads.txt
  for s in thermalservice cpuinfo gfxinfo media.resource_manager media.player media.audio_flinger media.audio_policy audio usb power; do
    $A "dumpsys $s" > $D/dumpsys_$s.txt 2>&1; done
  $A 'dumpsys batterystats --checkin' > $D/batterystats_checkin.txt 2>&1
  $A 'for k in cpu memory io; do echo "== $k"; cat /proc/pressure/$k 2>&1; done; echo "== loadavg"; cat /proc/loadavg; cat /proc/meminfo; echo "== vmstat"; cat /proc/vmstat | grep -E "pgscan|pgsteal|allocstall|kswapd|pswp"' > $D/proc.txt 2>&1
  $A 'for c in 0 4; do echo cpu$c; cat /sys/devices/system/cpu/cpu$c/cpufreq/stats/time_in_state 2>&1; done' > $D/time_in_state.txt
  $A 'logcat -d -b crash' > $D/crash.txt 2>&1
  $A 'logcat -d -v threadtime' > $D/logcat_full.txt 2>&1
  grep -iE "thermal|throttl|mitigat|limits|lmh|oom|lowmemory|anr|audioserver|AudioFlinger|Duplicat|EasyConnect|sd_carplay" $D/logcat_full.txt > $D/logcat_grep.txt
  $A 'dmesg' > $D/dmesg.txt 2>&1
  $A 'ls -l /data/tombstones' > $D/tombstones_list.txt 2>&1
  mkdir -p $D/tombstones
  for t in $($A 'grep -l "audioserver" /data/tombstones/tombstone_[0-9]* 2>/dev/null | tail -4' | tr -d '\r'); do adb pull "$t" $D/tombstones/ >/dev/null; done
  adb pull /data/local/tmp/thermal_log.txt $D/thermal_log_partial.txt >/dev/null
  echo "Готово: $D" ;;
stop)
  $A 'pkill -f thermal_log.sh'
  adb pull /data/local/tmp/thermal_log.txt thermal_log_$TS.txt
  $A 'test -f /data/local/tmp/thermal_log.txt.1' && adb pull /data/local/tmp/thermal_log.txt.1 thermal_log_${TS}_prev.txt
  echo "Сохранено: thermal_log_$TS.txt" ;;
*) echo "usage: bash tools/run.sh check|start|snap|stop" ;;
esac
