#!/system/bin/sh
# test_win.sh buffer|connect|window|vsync [uid]|client : one stage per run. "window" and "client" take two KitKat screenshots too
L=/data/local/tmp/test_win_$1$2.log; BB=/system/xbin/busybox
sf() { $BB pidof surfaceflinger; }
A=$(sf)
{ echo "=== $1 (surfaceflinger $A)"
  if [ "$1" = window -o "$1" = client ]; then rm -f /data/local/tmp/win1.png /data/local/tmp/win2.png
    ( sleep 3; /system/bin/screencap -p /data/local/tmp/win1.png; sleep 2; /system/bin/screencap -p /data/local/tmp/win2.png ) & fi
  $BB timeout 60 sh /data/local/tmp/enter.sh /system/bin/compat10_wintest $1 $2 2>&1; echo "rc=$?"
  [ "$1" = window -o "$1" = client ] && wait
  echo "--- kernel"; dmesg | $BB grep -iE 'pvr|rgx|avc|segv|signal 11|oops|binder' | tail -15
  B=$(sf); [ "$A" = "$B" ] && echo "surfaceflinger still $B" || echo "SURFACEFLINGER RESTARTED: $A -> $B"
  echo "mounts left: $($BB grep -c compat10 /proc/mounts)"; echo "TEST_WIN_END"; } 2>&1 | $BB tee $L
$BB sync
