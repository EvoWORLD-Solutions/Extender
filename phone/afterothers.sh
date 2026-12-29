#!/system/bin/sh
# afterothers.sh <package/activity> <rounds>: real cold start after other apps were used (as root)
# each round: swipe ALL apps out of recents (checked), read 500 MB file of other apps, then start the app. print time to last first screen and how much read from storage
BB=/system/xbin/busybox; A=$1; P=${1%%/*}; N=$2; i=0
tasks() { dumpsys activity activities | $BB sed -n "s/.*TaskRecord{[0-9a-f]* #\([0-9]*\) A=\([^ ]*\) .*/\1 \2/p" | $BB sort -u | grep -vE " (com.teslacoilsw.launcher|com.android.systemui)\$"; }
while [ $i -lt $N ]; do i=$((i+1))
  for t in $(tasks | $BB cut -d' ' -f1); do service call activity 132 i32 $t i32 1 >/dev/null; done; sleep 2
  for p in $(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done; sleep 1
  [ -z "$(tasks)" ] || { echo "STOPPED, still in recents: $(tasks)"; exit 1; }
  n=0; for f in /data/app/*.apk; do case $f in *$P*) continue;; esac; cat $f > /dev/null; n=$((n + $($BB stat -c %s $f) / 1048576)); [ $n -gt 500 ] && break; done
  free=$($BB awk '/^HighFree/ {print int($2/1024)}' /proc/meminfo); c=$($BB awk '/^Cached/ {print int($2/1024)}' /proc/meminfo)
  logcat -b events -c; r0=$($BB awk '$3=="mmcblk0" {print $6}' /proc/diskstats)
  am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n "$A" >/dev/null 2>&1; sleep 8
  r=$(logcat -b events -d -v time | $BB awk -v P=$P 'function s(t,a){split(t,a,":"); return a[1]*3600+a[2]*60+a[3]}
    /am_create_activity/ && index($0,P) && !b {b=s($2)} /am_activity_launch_time/ && index($0,P) {e=s($2)} END {print int((e-b)*1000+.5)}')
  echo "$P: $r ms, read $(( ($($BB awk '$3=="mmcblk0" {print $6}' /proc/diskstats) - r0) / 2048 )) MB; before: recents empty, cached $c MB, high memory free $free MB"
done
