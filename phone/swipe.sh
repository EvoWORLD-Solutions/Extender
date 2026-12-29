# swipe.sh <package>: take app out of recents like swipe, then kill what is left (from launch.sh)
BB=/system/xbin/busybox; P=$1
for t in $(dumpsys activity activities | $BB sed -n "s/.*\\* .*TaskRecord{[0-9a-f]* #\\([0-9]*\\) A=$P .*/\\1/p" | $BB sort -u); do service call activity 132 i32 $t i32 1 >/dev/null; done
sleep 1; for p in $(ps | $BB awk -v p=$P '$NF==p || index($NF, p ":")==1 {print $2}'); do kill -9 $p; done
echo "in recents: $(dumpsys activity activities | grep -c "TaskRecord.* A=$P ")"
