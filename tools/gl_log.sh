#!/bin/bash
# gl_log.sh <stage> [test_gl|test_win] [lines]: show log of the stage, and only log lines of test process
export MSYS_NO_PATHCONV=1
adb shell "su -c 'cat /data/local/tmp/${2:-test_gl}_$1.log; echo ==LOGCAT; logcat -d -v threadtime; echo ==UP; uptime'" | tr -d '\r' > /tmp/gl.txt
sed -n '1,/==LOGCAT/p' /tmp/gl.txt | grep -v 'comm="logcat"' | cut -c1-900
pids=$(grep -aoE '[0-9]+:compat10_(gl|win)test' /tmp/gl.txt | cut -d: -f1 | sort -u | paste -sd'|')
sed '1,/==LOGCAT/d' /tmp/gl.txt | awk -v p="^(${pids:-none})$" '$3 ~ p || /libEGL|kkshim|vndksupport|DEBUG  |==UP|up time/' | tail -${3:-50} | cut -c1-300
