#!/system/bin/sh
# launchcold.sh <package/activity> <rounds>: same as launch.sh, but drop app's own files from memory before each start (other apps do this in time), as root. warm = not dropped
# record = write down what start read (startread.c). plain = nothing else. pieces = ask exactly those pieces when process start
cd /data/local/tmp; BB=/system/xbin/busybox; A=$1; P=${1%%/*}; N=$2; C=/data/compat10/data/dalvik-cache/arm; F=$C/data@app@$P-1.apk@classes
[ -f $F.dex ] || { echo "no code for $P"; exit 1; }
gone() {  # take app out of recents like swipe (KitKat removeTask, 1 = end its processes) and check it. then kill what is left
  for t in $(dumpsys activity activities | $BB sed -n "s/.*\\* .*TaskRecord{[0-9a-f]* #\\([0-9]*\\) A=$P .*/\\1/p" | $BB sort -u); do service call activity 132 i32 $t i32 1 >/dev/null; done
  sleep 2; for p in $(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done
  left=$(dumpsys activity activities | grep -c "TaskRecord.* A=$P ")
}
one() {
  gone
  sleep 2; $BB sync; case $1 in record) echo 1 > /proc/sys/vm/drop_caches;; plain|pieces) /data/local/tmp/startread forget /data/local/tmp/$P.list >/dev/null;; esac; sleep 1; ps >/dev/null; logcat -b events -c; r0=$($BB awk '$3=="mmcblk0" {print $6}' /proc/diskstats)
  if [ $1 = pieces ]; then /data/local/tmp/startread wait $P /data/local/tmp/$P.list > sr.log 2>&1 & w=$!; sleep 1; fi
  am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $A >/dev/null 2>&1; sleep 7
  r=$(logcat -b events -d -v time | $BB awk -v P=$P 'function s(t,a){split(t,a,":"); return a[1]*3600+a[2]*60+a[3]}
    /am_create_activity/ && index($0,P) && !b {b=s($2)} /am_activity_launch_time/ && index($0,P) {e=s($2); split($0,c,","); n=split(c[3],a,/[.\/]/); o=o " " a[n] "=" int((e-b)*1000+.5)} END {printf "total %d (%s )", (e-b)*1000+.5, o}')
  echo "$1 $r read $(( ($($BB awk '$3=="mmcblk0" {print $6}' /proc/diskstats) - r0) / 2048 )) MB, in recents before: $left"
  if [ $1 = record ]; then p=$($BB pidof $P); /data/local/tmp/startread record ${p%% *} $P /data/local/tmp/$P.list; fi
  if [ $1 = pieces ]; then kill $w; $BB sed 's/^/   /' sr.log; fi
}
K=${3:-"plain pieces warm"}  # third argument: which kind
one record; i=0; while [ $i -lt $N ]; do i=$((i+1)); for k in $K; do one $k; done; done; echo COLD_END
