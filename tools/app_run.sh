#!/bin/bash
# app_run.sh <component> [seconds]: open app on phone, record log live, take screenshot (results/app.png)
export MSYS_NO_PATHCONV=1; P=${1%%/*}; N=${2:-8}; L=/data/local/tmp/app.log
timeout $((N+40)) adb shell "su -c 'am force-stop $P; logcat -c; logcat -v threadtime -f $L >/dev/null 2>&1 & J=\$!; sleep 1; am start -n $1; sleep $N; screencap -p /data/local/tmp/app.png; kill \$J; ps | grep $P; chmod 644 $L /data/local/tmp/app.png'" | tr -d '\r'
adb pull /data/local/tmp/app.png results/app.png 2>&1 | tail -1; adb pull $L results/app_$P.txt 2>&1 | tail -1; adb shell "su -c 'rm $L'"
bash tools/app_log.sh $P | head -${LINES_MAX:-150}
