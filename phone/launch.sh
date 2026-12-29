#!/system/bin/sh
# launch.sh <package/activity> <rounds> <variant> [variant...]: real cold start of ONE app as root, variants of appimage.sh (with, without) in turn
# each time take app out of recents like swipe (if left there, KitKat continue with last screen), then start like from icon
# "total" = ms from start to last screen within 5 s, from KitKat event log. art=1: startup snapshot is loaded
cd /data/local/tmp; BB=/system/xbin/busybox; A=$1; P=${1%%/*}; N=$2; shift 2
gone() {  # take app out of recents like swipe (KitKat removeTask, 1 = end its processes) and check it. then kill what is left
  for t in $(dumpsys activity activities | $BB sed -n "s/.*\\* .*TaskRecord{[0-9a-f]* #\\([0-9]*\\) A=$P .*/\\1/p" | $BB sort -u); do service call activity 132 i32 $t i32 1 >/dev/null; done
  sleep 2; for p in $(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done
  left=$(dumpsys activity activities | grep -c "TaskRecord.* A=$P ")
}
one() {
  gone
  sh appimage.sh use $P $1 >/dev/null; sleep 2; logcat -b events -c
  am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $A >/dev/null 2>&1; sleep 5
  p=$(ps | $BB awk -v p=$P '$NF==p {print $2}')
  r=$(logcat -b events -d -v time | $BB awk -v P=$P 'function s(t,a){split(t,a,":"); return a[1]*3600+a[2]*60+a[3]}
    /am_create_activity/ && index($0,P) && !b {b=s($2)} /am_activity_launch_time/ && index($0,P) {e=s($2); split($0,c,","); n=split(c[3],a,/[.\/]/); o=o " " a[n] "=" int((e-b)*1000+.5)}
    END {printf "total %d (%s )", (e-b)*1000+.5, o}')
  echo "$2$1 $r art=$($BB grep -c '@classes.art' /proc/$p/maps) in recents before: $left"
}
one $1 "not counted: "; i=0
while [ $i -lt $N ]; do i=$((i+1)); for v in "$@"; do one $v; done; done; echo LAUNCH_END
