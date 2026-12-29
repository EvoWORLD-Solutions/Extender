#!/system/bin/sh
# test_fw.sh info|layout|show: load Android 10 framework in one process. "show" draw widgets for about 6 seconds
# test_fw.sh calls|window: test KitKat translators. "window" show a window to touch for 30 seconds
N=$1; L=/data/local/tmp/test_fw_$1.log; BB=/system/xbin/busybox
sf() { $BB pidof surfaceflinger; }; A=$(sf)
case $1 in calls|window) C=compat10.AppTest;; enc) C=compat10.EncTest; shift;; *) C=compat10.DrawTest;; esac
{ echo "=== $1 (surfaceflinger $A)"; $BB free | $BB head -2
  [ "$1" = show -o "$1" = window ] && { rm -f /data/local/tmp/fw1.png /data/local/tmp/fw2.png
    ( for i in 1 2; do sleep 2; /system/bin/screencap -p /data/local/tmp/fw$i.png; done ) & }
  EXTRA=CLASSPATH=/system/framework/compat10-tests.jar $BB timeout 90 sh /data/local/tmp/enter.sh /system/bin/app_process32 /system/bin $C "$@" 2>&1; echo "rc=$?"
  [ "$1" = show -o "$1" = window ] && { wait; chmod 644 /data/local/tmp/fw1.png /data/local/tmp/fw2.png; }
  echo "--- kernel"; dmesg | $BB grep -iE 'pvr|rgx|avc|segv|signal 11|oops|binder|lowmem' | $BB tail -15
  B=$(sf); [ "$A" = "$B" ] && echo "surfaceflinger still $B" || echo "SURFACEFLINGER RESTARTED: $A -> $B"
  echo "mounts left: $($BB grep -c compat10 /proc/mounts)"; echo TEST_FW_END; } 2>&1 | $BB tee $L
$BB sync
