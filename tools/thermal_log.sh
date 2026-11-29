#!/system/bin/sh
# Только чтение. Пишет /data/local/tmp/thermal_log.txt каждые 10 с, ротация при 5 МБ.
OUT=/data/local/tmp/thermal_log.txt
MAX=5242880
INT=10
rd() { [ -r "$1" ] && cat "$1" 2>/dev/null || echo NA; }

header() {
  echo "=== HEADER $(date '+%F %T') uptime=$(cut -d' ' -f1 /proc/uptime)"
  for z in /sys/class/thermal/thermal_zone*; do
    t=$(rd $z/type); trips=""
    for tp in $z/trip_point_*_temp; do
      [ -e "$tp" ] || continue
      n=${tp##*trip_point_}; n=${n%_temp}
      trips="$trips $n:$(rd $tp)/$(rd ${tp%_temp}_type)"
    done
    echo "TZ ${z##*/} $t mode=$(rd $z/mode) policy=$(rd $z/policy) trips:$trips"
  done
  for c in /sys/class/thermal/cooling_device*; do
    echo "CD ${c##*/} $(rd $c/type) max_state=$(rd $c/max_state)"
  done
  for p in 0 4; do
    d=/sys/devices/system/cpu/cpu$p/cpufreq
    echo "CPU$p cpuinfo_max=$(rd $d/cpuinfo_max_freq) avail=$(rd $d/scaling_available_frequencies)"
  done
  for p in 0 4; do cc=/sys/devices/system/cpu/cpu$p/core_ctl
    [ -d $cc ] && for f in $cc/*; do [ -f $f ] && echo "CORECTL cpu$p ${f##*/}=$(rd $f | tr '\n' ' ' | cut -c1-200)"; done; done
  g=/sys/class/kgsl/kgsl-3d0
  echo "GPU avail=$(rd $g/gpu_available_frequencies) max_gpuclk=$(rd $g/max_gpuclk) num_pwrlevels=$(rd $g/num_pwrlevels)"
  for f in /sys/class/power_supply/*; do echo "PSY ${f##*/} type=$(rd $f/type) online=$(rd $f/online)"; done
  echo "=== END HEADER"
}

[ -f "$OUT" ] || header > "$OUT"
while true; do
  sz=$(stat -c %s "$OUT" 2>/dev/null || echo 0)
  if [ "$sz" -ge "$MAX" ]; then mv "$OUT" "$OUT.1"; header > "$OUT"; fi
  {
    echo "### $(date '+%F %T') up=$(cut -d' ' -f1 /proc/uptime) load=$(cat /proc/loadavg)"
    line="T"
    for z in /sys/class/thermal/thermal_zone*; do line="$line $(rd $z/type)=$(rd $z/temp)"; done
    echo "$line"
    for p in 0 4; do
      d=/sys/devices/system/cpu/cpu$p/cpufreq
      echo "F cpu$p cur=$(rd $d/scaling_cur_freq) max=$(rd $d/scaling_max_freq) hw=$(rd $d/cpuinfo_max_freq)"
    done
    on=""; for c in /sys/devices/system/cpu/cpu[0-7]; do on="$on$(rd $c/online)"; done
    echo "ONLINE $on"
    echo "ISO isolated=$(rd /sys/devices/system/cpu/isolated) offline=$(rd /sys/devices/system/cpu/offline) cc4_need=$(rd /sys/devices/system/cpu/cpu4/core_ctl/need_cpus) cc4_active=$(rd /sys/devices/system/cpu/cpu4/core_ctl/active_cpus) cc4_min=$(rd /sys/devices/system/cpu/cpu4/core_ctl/min_cpus)"
    g=/sys/class/kgsl/kgsl-3d0
    echo "G cur=$(rd $g/devfreq/cur_freq) max=$(rd $g/devfreq/max_freq) clk=$(rd $g/gpuclk) pwrlvl=$(rd $g/thermal_pwrlevel) busy=$(rd $g/gpu_busy_percentage)"
    line="C"; for c in /sys/class/thermal/cooling_device*; do line="$line ${c##*cooling_device}:$(rd $c/cur_state)"; done
    echo "$line"
    u=/sys/class/power_supply/usb
    [ -d $u ] && echo "USB V=$(rd $u/voltage_now) I=$(rd $u/current_now) Ilim=$(rd $u/input_current_limited) Imax=$(rd $u/current_max) online=$(rd $u/online)"
    echo "NET wlan0=$(rd /sys/class/net/wlan0/operstate) wifi=$(tail -1 /proc/net/wireless 2>/dev/null | tr -s ' ') route=$(ip route get 8.8.8.8 2>/dev/null | head -1)"
    echo "NETB wlan0_rx=$(rd /sys/class/net/wlan0/statistics/rx_bytes) wlan0_tx=$(rd /sys/class/net/wlan0/statistics/tx_bytes) rmnet1_rx=$(rd /sys/class/net/rmnet_data1/statistics/rx_bytes) rmnet1_tx=$(rd /sys/class/net/rmnet_data1/statistics/tx_bytes)"
    for k in cpu memory io; do [ -r /proc/pressure/$k ] && echo "PSI $k $(head -1 /proc/pressure/$k)"; done
    top -b -n 1 -m 8 2>/dev/null | sed -n '4,13p'
  } >> "$OUT" 2>&1
  sleep $INT
done
