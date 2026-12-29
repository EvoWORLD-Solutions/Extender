#!/system/bin/sh
# push.sh <package/activity> <rounds>: test, as root. cold start (ALL apps swiped out of recents, checked, files stay in memory) in turn: stock, push
# push = all 8 cores on, normal top clock (never above, HPS itself stay on) from tap for 4 s, then everything back. show how much of start main thread was on big core
BB=/system/xbin/busybox; A=$1; P=${1%%/*}; N=$2; H=/proc/hps/num_base_perf_serv; C=/sys/devices/system/cpu; h0=$(cat $H)
back() { echo "$h0" > $H; for c in 0 4; do [ -f $C/cpu$c/cpufreq/scaling_min_freq ] && echo 403000 > $C/cpu$c/cpufreq/scaling_min_freq; done; }
trap 'back; exit 1' INT TERM HUP
push() { echo "4 4" > $H; for i in 1 2 3 4 5 6 7 8 9 10; do [ -f $C/cpu4/cpufreq/scaling_min_freq ] && break; $BB usleep 20000; done
  for c in 0 4; do cat $C/cpu$c/cpufreq/cpuinfo_max_freq > $C/cpu$c/cpufreq/scaling_min_freq; done; }
# every app in recents, except home screen: "<task> <package>"
tasks() { dumpsys activity activities | $BB sed -n "s/.*TaskRecord{[0-9a-f]* #\([0-9]*\) A=\([^ ]*\) .*/\1 \2/p" | $BB sort -u | grep -vE " ($HOME_APP|com.android.systemui)\$"; }
clear_all() { for t in $(tasks | $BB cut -d' ' -f1); do service call activity 132 i32 $t i32 1 >/dev/null; done; sleep 2; }  # same as swipe each one
one() {
  clear_all; for p in $(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done; sleep 2
  n=$(tasks | $BB wc -l); [ "$n" = 0 ] || { echo "STOPPED: $n still in recents"; tasks; back; exit 1; }
  logcat -b events -c; read u x < /proc/uptime; [ $1 = push ] && push &
  am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $A >/dev/null 2>&1 &
  p=; while [ -z "$p" ]; do p=$($BB pidof $P); done; p=${p%% *}; i=0; : > /data/local/tmp/push.s
  while [ $i -lt 60 ]; do i=$((i+1)); read l < /proc/$p/stat; echo "$l $(cat $C/online) $(cat $C/cpu4/cpufreq/scaling_cur_freq 2>/dev/null)"; $BB usleep 30000; done >> /data/local/tmp/push.s 2>/dev/null
  sleep 2; [ $1 = push ] && back; sleep 1
  r=$(logcat -b events -d -v time | $BB awk -v P=$P 'function s(t,a){split(t,a,":"); return a[1]*3600+a[2]*60+a[3]} /am_create_activity/ && index($0,P) && !b {b=s($2)} /am_activity_launch_time/ && index($0,P) {e=s($2)} END {print int((e-b)*1000+.5)}')
  echo "$1: $r ms; $($BB awk '{sub(/.*\) /,""); n=split($0,a," "); if (a[1]=="R") {r++; if (a[37]>3) b++}; if (a[1]=="D") d++; on[a[51]]++} END {printf "main thread running in %d%% of samples (%d%% of those on big cores), waiting for storage %d%%", r*100/NR, r?b*100/r:0, d*100/NR}' /data/local/tmp/push.s); cores/big clock at samples 5 20 40: $($BB awk 'NR==5||NR==20||NR==40 {printf "%s/%s ", $(NF-1), $NF}' /data/local/tmp/push.s)"
}
HOME_APP=${3:-com.teslacoilsw.launcher}
echo "cleared before each start: $(tasks | $BB cut -d' ' -f2 | $BB tr '\n' ' ')"; clear_all; j=0
while [ $j -lt $N ]; do j=$((j+1)); one stock; one push; done; back; rm -f /data/local/tmp/push.s; echo "PUSH_END: HPS enabled $(cat /proc/hps/enabled), minimum cores $(cat $H), online $(cat $C/online)"
