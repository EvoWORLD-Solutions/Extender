#!/system/bin/sh
# touchrec.sh <s>: for <s> seconds write when core minimum change, with touch interrupt count (never position) -> /data/local/tmp/touchrec.txt
C=/sys/devices/system/cpu; read u x < /proc/uptime; e=$((${u%%.*}+$1)); o=; BB=/system/xbin/busybox
while read u x < /proc/uptime; [ ${u%%.*} -lt $e ]; do read h < /proc/hps/num_base_perf_serv; read m < $C/cpu0/cpufreq/scaling_min_freq; read c < $C/online
  [ "$m" = "$o" ] || echo "$u $h|$c|min $m|touch $($BB awk '/TOUCH|touch|tpd/ {for (i=2;i<=9;i++) n+=$i} END {print n+0}' /proc/interrupts)"; o=$m; $BB usleep 150000; done > /data/local/tmp/touchrec.txt 2>/dev/null; echo "end touch $($BB awk '/TOUCH|touch|tpd/ {for (i=2;i<=9;i++) n+=$i} END {print n+0}' /proc/interrupts)" >> /data/local/tmp/touchrec.txt
