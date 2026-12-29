#!/bin/bash
# fw_run.sh <info|layout|show> [push]: run phone/test_fw.sh, show its output and log of its process. push = install phone/tests.tgz first
export MSYS_NO_PATHCONV=1
[ "$2" = push ] && { adb push phone/tests.tgz /data/local/tmp/ 2>&1 | tail -1; adb shell "su -c 'cd /data/compat10 && busybox tar -xzf /data/local/tmp/tests.tgz && rm /data/local/tmp/tests.tgz && busybox find system/framework -name compat10-tests* | busybox xargs chmod 644'"; }
adb shell "su -c 'logcat -c; sh /data/local/tmp/test_fw.sh $1'" | tr -d '\r' | grep -vE 'comm="(logcat|app_process)"|Binder' | cut -c1-500 | tee results/fw_$1.txt
adb shell "su -c 'logcat -d -v threadtime'" | tr -d '\r' > /tmp/fw.txt
P=$(grep -a "START com.android.internal.os.RuntimeInit uid" /tmp/fw.txt | awk '{print $3}')
grep -aE "^[^ ]+ [^ ]+ +$P |DEBUG  |SurfaceFlinger" /tmp/fw.txt | cut -c1-230 | head -${LINES_MAX:-60} | tee -a results/fw_$1.txt
