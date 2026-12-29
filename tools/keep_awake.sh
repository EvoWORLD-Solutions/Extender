#!/bin/bash
# keep_awake.sh <seconds> [file]: keep phone screen on during test. power key once if it is off, then Shift every 8 s
# stop early when <file> on PC has IMS_LOGIN_END. no setting is changed, screen goes off by itself after
export MSYS_NO_PATHCONV=1; END=$(( $(date +%s) + $1 ))
timeout 15 adb shell "su -c 'dumpsys power | grep -q mScreenOn=false && input keyevent 26; dumpsys power | grep mScreenOn='" | tr -d '\r'
while [ $(date +%s) -lt $END ]; do
  [ -n "$2" ] && grep -qa IMS_LOGIN_END "$2" && break
  timeout 15 adb shell "input keyevent 59"; sleep 8
done
