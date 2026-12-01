#!/system/bin/sh
# HSCar: системные настройки, которым нужен root. Ставится в /data/adb/service.d/ (Magisk, каждая загрузка).
# Значения задаются в «Настройки HSCar → Система» (persist.tbox.*); этот скрипт:
#  1) отдаёт лаунчеру (uid system) запись нужных файлов sysfs — изменения применяются сразу из настроек;
#  2) применяет сохранённые значения после перезагрузки.
# Откат: удалить файл и перезагрузить.

# --- Страховка пробного Android Auto: HSCar при возврате к CarPlay оставляет отметку. Если служба проекции
#     команду не выполнила (бокс снова загрузился в Android Auto), протокол переключает этот скрипт: cp_aa
#     хранит драйвер qpdata (1000 — CarPlay, 2000 — Android Auto, переживает перезагрузку), писать может только root.
PF=/data/system/hscar/proto_carplay
CP=/sys/devices/platform/soc/soc:qpdata_driver/cp_aa
if [ -f $PF ]; then
  rm -f $PF
  if [ "$(cat $CP 2>/dev/null)" != 1000 ]; then
    echo 1000 > $CP
    log -t TboxProto "отметка HSCar: cp_aa=$(cat $CP 2>/dev/null) — возврат к CarPlay, перезагрузка"
    sync; reboot
  else
    log -t TboxProto "отметка HSCar: уже CarPlay"
  fi
fi

# --- Троттлинг «температура корпуса» (quiet-therm-step): заводские 50/53 °C.
for z in /sys/class/thermal/thermal_zone*; do
  [ "$(cat $z/type 2>/dev/null)" = quiet-therm-step ] || continue
  chown system:system $z/trip_point_0_temp $z/trip_point_1_temp
  t0=$(getprop persist.tbox.thermal.trip0); t1=$(getprop persist.tbox.thermal.trip1)
  case "$t0$t1" in *[!0-9]*|"") ;; *)
    if [ "$t0" -ge 45000 ] && [ "$t1" -le 80000 ] && [ "$t1" -gt "$t0" ]; then
      echo "$t1" > $z/trip_point_1_temp; echo "$t0" > $z/trip_point_0_temp
      log -t TboxThermal "trips $t0/$t1 applied to $z"
    fi ;;
  esac
done

# --- После загрузки: вендорский post_boot выставляет core_ctl (min_cpus=2) позже service.d,
#     поэтому большие ядра и savelog применяем с задержкой после sys.boot_completed.
CC=/sys/devices/system/cpu/cpu4/core_ctl/min_cpus
(
  while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done
  sleep 20
  if [ -f $CC ]; then
    chown system:system $CC
    if [ "$(getprop persist.tbox.perf.bigcores)" = 1 ]; then
      echo 4 > $CC
      log -t TboxPerf "big cores: min_cpus=$(cat $CC)"
    fi
  fi
  if [ "$(getprop persist.tbox.perf.nosavelog)" = 1 ]; then
    setprop ctl.stop savelog
    log -t TboxPerf "savelog stopped"
  fi
) &
