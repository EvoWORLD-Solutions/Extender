#!/system/bin/sh
# media.sh start|stop|status: Android 10 media.player and media.extractor (service compat10.media.*), beside KitKat media server
# test_zygote.sh start and stop it. "watch <process>" (internal) start one again when it die
L=/data/compat10/data/compat10_boot; BB=/system/xbin/busybox; ALL="mediaextractor mediaserver"
is() { P=$($BB cat $1 2>/dev/null); [ -n "$P" ] && [ -d /proc/$P ] && $BB tr '\0' ' ' < /proc/$P/cmdline | $BB grep -q "$2"; }
runs() { P=$($BB cat $L/$1.pid 2>/dev/null); [ -n "$P" ] && [ "$($BB readlink /proc/$P/exe)" = /data/compat10/system/bin/compat10_$1 ]; }
found() { service check compat10.media.player | $BB grep -q ': found' && service check compat10.media.extractor | $BB grep -q ': found'; }
case "$1" in
start) for n in $ALL; do
    [ -f /data/compat10/system/bin/compat10_$n ] || { echo "MEDIA_MISSING $n"; exit 1; }
    is $L/${n}_watch.pid media.sh && continue
    $BB nohup sh $L/media.sh watch $n >/dev/null 2>&1 & echo $! > $L/${n}_watch.pid
  done; i=0
  while [ $i -lt 20 ]; do found && { echo "MEDIA_READY"; exit 0; }; $BB usleep 250000; i=$((i+1)); done
  echo "MEDIA_NOT_READY"; $BB tail -5 $L/mediaserver.out $L/mediaextractor.out; exit 1;;
watch) n=$2; c=0
  while [ $c -lt 30 ]; do  # give up after 30 times. broken build must not loop forever
    sh $L/enter.sh /system/bin/compat10_$n > $L/$n.out 2>&1 &
    P=$!; echo $P > $L/$n.pid; wait $P; c=$((c+1)); echo "$($BB date '+%F %T') $n ended ($c)" >> $L/boot.log; sleep 2
  done;;
stop) for n in $ALL; do
    is $L/${n}_watch.pid media.sh && kill $P
    runs $n && kill $P
    rm -f "${L:?}/${n:?}_watch.pid" "${L:?}/${n:?}.pid"
  done; echo "media stopped";;
status) for n in $ALL; do runs $n && { echo "$n $P"; $BB grep -E 'Uid|Groups|VmRSS|Threads' /proc/$P/status; } || echo "$n not running"; done;;
esac
