# kiwi_open.sh <name> <url> [seconds]: fresh start of Kiwi on a page. log + screenshot in results/<name>.*
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1; N=$1; T=${3:-25}
adb shell "su -c 'ps | grep -c [k]iwibrowser; am force-stop com.kiwibrowser.browser; sleep 1; sh /data/local/tmp/kiwi_tabs.sh; cd /data/local/tmp; sh applog.sh stop; sh applog.sh start $N; dumpsys power | grep -m1 mWakefulness; am start -a android.intent.action.VIEW -d \"$2\" -n com.kiwibrowser.browser/com.google.android.apps.chrome.Main'" | tr -d '\r'
sleep $T
adb shell "su -c 'screencap -p /data/local/tmp/s.png; chmod 644 /data/local/tmp/s.png; ps | grep kiwi; grep Firmware /sys/kernel/debug/pvr/status; dumpsys window | grep -A3 \"Window{.*SurfaceView\" | busybox head -8'" | tr -d '\r'
adb pull /data/local/tmp/s.png results/$N.png >/dev/null 2>&1
python tools/applog.py $N com.kiwibrowser.browser 600 > results/${N}_short.txt
grep -iE "FATAL|Caused|SurfaceView|has died|signal|abort|EGL|compat10: |chromium.*ERROR" results/${N}_short.txt | cut -c1-250 | head -40
