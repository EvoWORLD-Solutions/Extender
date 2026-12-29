#!/system/bin/sh
# uiprobe.sh <rounds> <expandNotifications> <expandSettings> <collapse>: how smooth is notification tray, and time to open Settings after 5 s idle, as root
# in turn: stock, push (startread push = all cores, top clock). no touch, it call status bar service. frames are from SurfaceFlinger. numbers here: 1 9 2
BB=/system/xbin/busybox; N=$1; S=/data/local/tmp/startread; j=0; C=/sys/devices/system/cpu
cpu() { $BB awk '{print $14+$15}' /proc/$($BB pidof com.android.systemui)/stat; }
# push = same as startread. a:b = minimum a small, b big cores for 1 s. a:b:c = also minimum clock c (kHz) for both
boost() { case $1 in stock) ;; push) $S push & ;; *) ( IFS=:; set -- $1; echo "$1 $2" > /proc/hps/num_base_perf_serv; if [ -n "$3" ]; then for c in 0 4; do n=0; while [ $n -lt 10 ] && ! [ -f $C/cpu$c/cpufreq/scaling_min_freq ]; do n=$((n+1)); $BB usleep 10000; done; echo $3 > $C/cpu$c/cpufreq/scaling_min_freq; done; fi
  sleep 1; for c in 0 4; do [ -f $C/cpu$c/cpufreq/scaling_min_freq ] && echo 403000 > $C/cpu$c/cpufreq/scaling_min_freq; done; echo "1 0" > /proc/hps/num_base_perf_serv ) & ;; esac; }
watch_ui() { i=0; while [ $i -lt 12 ]; do i=$((i+1)); g=-; [ -f $C/cpu4/cpufreq/scaling_cur_freq ] && read g < $C/cpu4/cpufreq/scaling_cur_freq; read l < $C/cpu0/cpufreq/scaling_cur_freq; read o < $C/online; echo -n "$o:$((l/1000))/$g "; $BB usleep 50000; done; }
frames() { dumpsys SurfaceFlinger --latency StatusBar | $BB awk 'NR>1 && $2>0 && $2<9e18 {if (p && $2>p) {d=($2-p)/1e6; if (d<200) {n++; t+=d; if (d>25) late++; if (d>m) m=d}} p=$2} END {printf "%d frames, average %.1f ms, %d late (over 25 ms), longest %d ms", n, n?t/n:0, late, m}'; }
step() { sleep 4; dumpsys SurfaceFlinger --latency-clear StatusBar >/dev/null; boost $1; service call statusbar $3 >/dev/null & w=$(watch_ui); sleep 1; echo "$1 $2: $(frames)"; [ $j = 1 ] && echo "   cores:small/big clock every 50 ms: $w"; }
input keyevent 3; sleep 1
settings() {  # open Settings like from icon. before that kill it and take out of recents
  for t in $(dumpsys activity activities | $BB sed -n "s/.*TaskRecord{[0-9a-f]* #\([0-9]*\) A=com.android.settings .*/\1/p" | $BB sort -u); do service call activity 132 i32 $t i32 1 >/dev/null; done; sleep 1
  for p in $($BB pidof com.android.settings); do kill -9 $p; done; sleep 4; logcat -b events -c; boost $1
  am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n com.android.settings/.Settings >/dev/null 2>&1 & w=$(watch_ui); sleep 3
  echo "$1 Settings from its icon: $(logcat -b events -d | grep am_activity_launch_time | grep settings | $BB sed 's/.*,\([0-9]*\),\([0-9]*\)\].*/\2 ms/' | $BB tail -1)"; [ $j = 1 ] && echo "   $w"; input keyevent 3; }
while [ $j -lt $N ]; do j=$((j+1)); for k in ${KINDS:-stock push}; do step $k "tray opens" $2; step $k "to quick settings" $3; service call statusbar $4 >/dev/null; sleep 1; settings $k; done; done; echo "UI_END HPS $(cat /proc/hps/enabled), $(cat /proc/hps/num_base_perf_serv)"
