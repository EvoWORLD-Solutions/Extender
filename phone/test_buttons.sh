#!/system/bin/sh
# test_buttons.sh: updated notification must keep two buttons (root). ask KitKat view server (port 4939, local, stopped after) for panel views
# count only the test's words, nothing else is kept or shown. uiautomator is no good: it crash on emoji of other notification
P=com.compat10.hello; BB=/system/xbin/busybox
am start -S -n $P/.MainActivity -e notify 1 >/dev/null; sleep 5
input keyevent 3; service call window 1 i32 4939 >/dev/null; service call statusbar 1 >/dev/null; sleep 1
h=$( (echo LIST; sleep 1) | $BB nc 127.0.0.1 4939 | grep " StatusBar" | $BB cut -d' ' -f1 | $BB head -1)
(echo "DUMP $h"; sleep 6) | $BB nc 127.0.0.1 4939 | $BB grep -oE "BTNTEST [0-9]|BTNONE|BTNTWO" | $BB sort | $BB uniq -c
service call window 2 >/dev/null; service call statusbar 2 >/dev/null; am force-stop $P; echo BUTTONS_END
