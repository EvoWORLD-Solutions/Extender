#!/system/bin/sh
# keystore.sh start|stop|status|log [lines]: Android 10 keystore (compat10_keystore, user keystore), service "compat10.keystore". log = what apps asked and got
# keys are in /data/compat10/data/misc/keystore. test_zygote.sh start and stop it. "watch" (internal) start it again when it die
L=/data/compat10/data/compat10_boot; BB=/system/xbin/busybox; F=$L/keystore.pid; W=$L/keystore_watch.pid; D=/data/compat10/data/misc/keystore
is() { P=$($BB cat $1 2>/dev/null); [ -n "$P" ] && [ -d /proc/$P ] && $BB tr '\0' ' ' < /proc/$P/cmdline | $BB grep -q "$2"; }
case "$1" in
start) [ -f /data/compat10/system/bin/compat10_keystore ] || { echo "KEYSTORE_MISSING"; exit 1; }
  is $W keystore.sh && { echo "keystore already running"; exit 0; }
  $BB mkdir -p $D; $BB chown 1017:1017 $D; $BB chmod 700 $D
  $BB nohup sh $L/keystore.sh watch >/dev/null 2>&1 &
  echo $! > $W; i=0
  while [ $i -lt 20 ]; do service check compat10.keystore | $BB grep -q ': found' && is $F compat10_keystore && { echo "KEYSTORE_READY"; exit 0; }; $BB usleep 250000; i=$((i+1)); done
  echo "KEYSTORE_NOT_READY"; $BB tail -5 $L/keystore.out; exit 1;;
watch) n=0
  while [ $n -lt 10 ]; do  # give up after 10 times. broken build must not loop forever
    sh $L/enter.sh /system/bin/compat10_keystore /data/misc/keystore > $L/keystore.out 2>&1 &
    P=$!; echo $P > $F; wait $P; n=$((n+1)); echo "$($BB date '+%F %T') keystore ended ($n)" >> $L/boot.log; sleep 2
  done;;
stop) is $W keystore.sh && kill $P; is $F compat10_keystore && kill $P; rm -f $W $F; echo "keystore stopped";;
log) $BB cat $D/compat10_log.old.txt $D/compat10_log.txt 2>/dev/null | $BB tail -${2:-60};;
status) is $F compat10_keystore && { echo "keystore $P"; $BB grep -E 'Uid|VmRSS|Threads' /proc/$P/status; } || echo "keystore not running";;
esac
