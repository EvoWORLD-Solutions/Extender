#!/system/bin/sh
# startwait.sh <package/activity> <s> [dump at s,s]: state of ALL threads in cold start (as root): R running or wait core, D wait storage
# with dump time: ask ART for Java stack of all threads (SIGQUIT) at that moment
BB=/system/xbin/busybox; A=$1; P=${1%%/*}; D=/data/local/tmp/sw; rm -rf $D; mkdir $D; N=/data/compat10/data/anr
for t in $(dumpsys activity activities | $BB sed -n "s/.*\* .*TaskRecord{[0-9a-f]* #\([0-9]*\) A=[^ ]*$P .*/\1/p" | $BB sort -u); do service call activity 132 i32 $t i32 1 >/dev/null; done; sleep 2
for p in $(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done; sleep 1
left=$(dumpsys activity activities | grep -c "TaskRecord.* A=[^ ]*$P "); run=$(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1' | $BB wc -l)
echo "before the start: in recents $left, processes $run"; [ "$left" = 0 ] || { echo "STOPPED: still in recents"; exit 1; }
logcat -b events -c; logcat -c; ls $N > $D/old
r0=$($BB awk '$3=="mmcblk0" {print $4, $6, $7}' /proc/diskstats)
am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $A >/dev/null 2>&1 &
p=; while [ -z "$p" ]; do p=$($BB pidof $P); done; p=${p%% *}; read u0 x < /proc/uptime
for d in $(echo $3 | $BB tr , ' '); do ($BB usleep $($BB awk "BEGIN {print int($d*1000000)}"); kill -3 $p) & done
e=$(( ${u0%%.*} + $2 )); while read u x < /proc/uptime; [ ${u%%.*} -lt $e ]; do for t in /proc/$p/task/*; do read a b s x < $t/stat && case $s in R|D) read w < $t/wchan; read c < $t/comm; echo "$u ${t##*/} $s $w $c";; esac; done; echo "$u 0 X"; $BB usleep 20000; done > $D/s 2>/dev/null
echo "storage: reads, MB, ms spent: $r0 -> $($BB awk '$3=="mmcblk0" {print $4, $6, $7}' /proc/diskstats)" | $BB awk '{print $1,$2,$3,$4,$5,$6, $11-$7, int(($12-$8)/2048), $13-$9}'
echo "-- average threads running and waiting for storage, per 0.5 s"; $BB awk -v u=$u0 '{t=int(($1-u)*2)/2} $3=="X" {n[t]++} $3=="R" {r[t]++} $3=="D" {d[t]++} END {for (t in n) printf "%.1f s: R %.1f D %.1f\n", t, r[t]/n[t], d[t]/n[t]}' $D/s | $BB sort -n
echo "-- threads waiting for storage (samples)"; $BB awk '$3=="D" {$1="";$3=""; print}' $D/s | $BB sort | $BB uniq -c | $BB sort -rn | $BB head -14
echo "samples $($BB grep -c ' X' $D/s)"; logcat -b events -d -v time | grep -E "am_(proc_start|create_act|activity_launch)" | grep $P | $BB cut -c7-19,20-150
for f in $(ls $N); do grep -q "^$f$" $D/old || echo "dump $N/$f"; done; logcat -d | grep -iE "Wrote stack|stack trace|tombstoned" | $BB head -4
