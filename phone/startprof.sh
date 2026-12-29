#!/system/bin/sh
# startprof.sh <package/activity> <s>: where cold start time goes (as root, read only, just start the app). sample main thread every
# ~50 ms from process start: R running, D wait storage, S sleep (with kernel function), and which cores are on
BB=/system/xbin/busybox; A=$1; P=${1%%/*}; D=/data/local/tmp/sp; rm -rf $D; mkdir $D
for t in $(dumpsys activity activities | $BB sed -n "s/.*\* .*TaskRecord{[0-9a-f]* #\([0-9]*\) A=[^ ]*$P .*/\1/p" | $BB sort -u); do service call activity 132 i32 $t i32 1 >/dev/null; done; sleep 2
for p in $(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done; sleep 1
left=$(dumpsys activity activities | grep -c "TaskRecord.* A=[^ ]*$P "); run=$(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1' | $BB wc -l)
echo "before the start: in recents $left, processes $run"; [ "$left" = 0 ] || { echo "STOPPED: still in recents"; exit 1; }

logcat -b events -c; logcat -c; logcat -v threadtime > $D/log & l=$!
am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $A >/dev/null 2>&1 &
p=; while [ -z "$p" ]; do p=$($BB pidof $P); done; p=${p%% *}; read u0 x < /proc/uptime; M=/proc/$p/task/$p
n=$(( $2 * 16 )); while [ $n -gt 0 ]; do read u x < /proc/uptime; read a b s x < $M/stat; read w < $M/wchan; read o < /sys/devices/system/cpu/online; read f < /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq
  g=0; [ -f /sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq ] && read g < /sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq; echo "$u $s $w $o $f $g"; $BB usleep 40000; n=$((n-1)); done > $D/s 2>/dev/null
kill $l; echo "main thread: run/waiting-for-a-core (ms): $($BB awk '{print int($1/1e6), int($2/1e6)}' $M/schedstat)"
$BB awk -v u=$u0 '{print int(($1-u)*2)/2, $2}' $D/s | $BB sort | $BB uniq -c | $BB sort -k2n | $BB awk '{a[$2]=a[$2] " " $3 "=" $1} END {for (t in a) print t " s:" a[t]}' | $BB sort -n
echo "-- waits"; $BB awk '$2!="R" {print $2, $3}' $D/s | $BB sort | $BB uniq -c | $BB sort -rn | $BB head -8
echo "-- cores"; $BB awk '{print $4, $5/1000, $6/1000}' $D/s | $BB uniq -c | $BB head -24
echo "-- threads, CPU ms"; for t in /proc/$p/task/*; do echo "$($BB awk '{print int($1/1e6)}' $t/schedstat) $(cat $t/comm)"; done 2>/dev/null | $BB sort -rn | $BB head -22
logcat -b events -d -v time | grep -E "am_(proc_start|create_act|activity_launch)" | grep $P | $BB cut -c7-19,20-160; echo "GC: $(grep -c "GC freed" $D/log)  pid $p"
