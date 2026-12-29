# applog.sh start <name> | stop: record whole phone log to /data/local/tmp/log_<name>.txt
B=/system/xbin/busybox; P=/data/local/tmp/applog.pid
[ -f $P ] && kill $(cat $P) 2>/dev/null; rm -f $P
if [ "$1" = start ]; then logcat -c; $B nohup logcat -v threadtime -f /data/local/tmp/log_$2.txt >/dev/null 2>&1 & echo $! > $P; echo "recording $2"; fi
