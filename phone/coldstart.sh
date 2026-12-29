#!/system/bin/sh
# coldstart.sh <package/activity> <runs> [s]: seconds from start to each screen (KitKat log)
# kill process as root, so app is not marked as stopped. do not use "am start -W": it hang, or say 0 when first screen only open next one
BB=/system/xbin/busybox; P=${1%%/*}; n=0; L=/data/local/tmp/coldstart.log
while [ $n -lt $2 ]; do
  input keyevent 3; sleep 1
  for p in $(ps | $BB awk -v p="$P" '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done
  sleep 1; logcat -c; am start -n $1 >/dev/null; sleep ${3:-8}; logcat -d -v time > $L
  $BB awk -v p="$P" 'function s(t,a){split(t,a,":"); return a[1]*3600+a[2]*60+a[3]}
    /START u0/ && index($0,p) && !b {b=s($2)} /compat10.*binding/ && index($0,"binding " p " ") {o=o sprintf("bound %.2f  ",s($2)-b)}
    /Displayed Displayed/ && index($0,p) {match($0,p "[^:]*"); o=o sprintf("%s %.2f  ",substr($0,RSTART+length(p)+1,RLENGTH),s($2)-b)}
    END {print p ": " o}' $L
  n=$((n+1))
done
rm -f $L; input keyevent 3
