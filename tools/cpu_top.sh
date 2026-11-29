#!/bin/bash
# Топ процессов по CPU за N секунд (% одного ядра) + PSI. Только чтение.
# Лёгкий: один cat всех /proc/*/stat на снимок (прежняя версия с циклом сама грузила CPU и завышала цифры).
# Запуск: bash tools/cpu_top.sh [секунд] [строк]
T=${1:-20}; N=${2:-20}
adb shell "
cat /proc/[0-9]*/stat 2>/dev/null > /data/local/tmp/ct_a; head -1 /proc/stat >> /data/local/tmp/ct_a
sleep $T
cat /proc/[0-9]*/stat 2>/dev/null > /data/local/tmp/ct_b; head -1 /proc/stat >> /data/local/tmp/ct_b
awk -v T=$T '
  function parse(line,  i,j,name,rest,f){ i=index(line,\"(\"); j=0; for(k=length(line);k>0;k--) if(substr(line,k,1)==\")\"){j=k;break}
    name=substr(line,i+1,j-i-1); rest=substr(line,j+2); split(rest,f,\" \"); PID=substr(line,1,i-2); NAME=name; TICKS=f[12]+f[13] }
  NR==FNR { if(\$1==\"cpu\"){i1=\$5+\$6;t1=0;for(j=2;j<=NF;j++)t1+=\$j; next} parse(\$0); a[PID]=TICKS; next }
  \$1==\"cpu\" {i2=\$5+\$6;t2=0;for(j=2;j<=NF;j++)t2+=\$j; next}
  { parse(\$0); if(PID in a){d=TICKS-a[PID]; if(d>0) printf \"%6.1f%%  %s\n\", d/T, NAME} }
  END { printf \"ИТОГО занято: %.0f%% из 800%%\n\", 800*(1-(i2-i1)/(t2-t1)) > \"/dev/stderr\" }' /data/local/tmp/ct_a /data/local/tmp/ct_b 2>/data/local/tmp/ct_tot | sort -rn | head -$N
cat /data/local/tmp/ct_tot; echo -n 'PSI cpu: '; head -1 /proc/pressure/cpu
"
