#!/system/bin/sh
# cores.sh <package/activity> [samples]: cold start and record cores (read only). columns: ms since tap, online cores
# (0-3 small, 4-7 big), clock of small and big core in MHz, minimum asked (small big), CPU temperature
BB=/system/xbin/busybox; A=$1; P=${1%%/*}; N=${2:-30}
input keyevent 3; for p in $($BB ps | $BB awk -v p="$P" '$0 ~ p && !/cores.sh/ && !/awk/ {print $1}'); do [ "$($BB tr '\0' ' ' < /proc/$p/cmdline | $BB cut -d' ' -f1)" = "$P" ] && kill -9 $p; done
sleep 4; logcat -c; read s x < /proc/uptime
am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $A >/dev/null 2>&1 &
i=0; O=
while [ $i -lt $N ]; do i=$((i+1)); read t x < /proc/uptime; read on < /sys/devices/system/cpu/online; read b < /proc/hps/num_base_perf_serv; read T < /sys/class/thermal/thermal_zone1/temp
  l=; read l < /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq; g=0; [ -f /sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq ] && read g < /sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq
  O="$O$s $t|$on|$((l/1000))|$((g/1000))|$b|$T
"; $BB usleep 60000; done 2>/dev/null
echo "$O" | $BB awk -F'|' 'NF>4 {split($1,a," "); printf "%5d ms  %-8s %5s %5s  [%s]  %s\n", (a[2]-a[1])*1000, $2, $3, $4, $5, $6}'
sleep 3; logcat -d -v time | $BB grep -E "Displayed|libPerfService|PerfService" | $BB cut -c7-150 | $BB head -14
