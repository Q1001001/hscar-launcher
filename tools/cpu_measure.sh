#!/bin/bash
# Процессорное время процессов за N секунд (% одного ядра). Только чтение.
# Запуск: bash tools/cpu_measure.sh [секунд]
T=${1:-20}
adb shell "
P='surfaceflinger system_server ru.tbox.lite ru.yandex.yandexnavi com.vk.vkvideo com.google.android.inputmethod.latin media.codec'
snap() { for n in \$P; do for p in \$(pidof \$n); do set -- \$(cut -d' ' -f14,15 /proc/\$p/stat); echo \"\$n \$((\$1+\$2))\"; done; done; head -1 /proc/stat; }
snap > /data/local/tmp/cpu_a; dumpsys gfxinfo ru.tbox.lite reset >/dev/null; sleep $T; snap > /data/local/tmp/cpu_b
dumpsys gfxinfo ru.tbox.lite | grep -m1 'Total frames' 
awk -v T=$T 'NR==FNR{a[\$1]+=\$2; next} {b[\$1]+=\$2} END{for(k in b) if(k!=\"cpu\") printf \"%-40s %6.1f%%\n\", k, (b[k]-a[k])/T}' /data/local/tmp/cpu_a /data/local/tmp/cpu_b | sort -k2 -rn
awk 'NR==FNR{if(\$1==\"cpu\"){i1=\$5;t1=0;for(j=2;j<=NF;j++)t1+=\$j} next} \$1==\"cpu\"{i2=\$5;t2=0;for(j=2;j<=NF;j++)t2+=\$j; printf \"CPU всего занято: %.0f%% из 800%%\n\", 800*(1-(i2-i1)/(t2-t1))}' /data/local/tmp/cpu_a /data/local/tmp/cpu_b
"
