#!/system/bin/sh
# test_zygote.sh start|hello|stop|status: Android 10 zygote beside KitKat one
# it is in /data/compat10/data/compat10_boot (tree /data, app can not list it). /data/local/tmp has forwarder
L=/data/compat10/data/compat10_boot; BB=/system/xbin/busybox; F=$L/compat10_zygote.pid
alive() { [ -f $F ] && Z=$($BB cat $F) && [ -d /proc/$Z ] && $BB grep -q zygote /proc/$Z/cmdline; }
case "$1" in
start) alive && { echo "already running: $Z"; exit 1; }
  [ -f $L/keystore.sh ] && sh $L/keystore.sh start  # first, so every app find it
  [ -f $L/media.sh ] && sh $L/media.sh start
  # compat10: make patched property area again for raw reader (enter.sh bind it over /dev/__properties__)
  # world readable and same label as real one, so app (untrusted_app) can read it. made at each start
  # from KitKat live area + our compat10.prop. if fail, real area stay
  if [ -x $L/compat10_propgen ]; then
    if $L/compat10_propgen /dev/__properties__ /data/compat10/system/etc/compat10.prop $L/properties_patched 2>>$L/propgen.log; then
      $BB chmod 644 $L/properties_patched
      CTX=$($BB ls -Z /dev/__properties__ 2>/dev/null | $BB awk '{print $(NF-1)}')
      chcon "${CTX:-u:object_r:properties_device:s0}" $L/properties_patched 2>>$L/propgen.log; echo "PROPGEN_OK"
    else rm -f $L/properties_patched; echo "PROPGEN_FAILED (raw props left as KitKat)"; fi
  fi
  APPS=1 $BB nohup sh $L/enter.sh /system/bin/compat10_zygote serve >$L/compat10_zygote.out 2>&1 &
  echo $! > $F; i=0
  while [ $i -lt 60 ]; do sleep 1; i=$((i+1)); alive || [ $i -lt 5 ] || { echo "ZYGOTE_DIED after $i s"; $BB cat $L/compat10_zygote.out; exit 1; }
    logcat -d | $BB grep -q "Zygote *( *$Z): Accepting command socket" && { echo "ZYGOTE_READY after $i s"; break; }; done
  # ART count zygote start in this file, and delete all compiled apps after 10 "failed" ones. Android installd remove it when
  # start was ok, but we have none (found 2026-12-25: speed-profile code was gone after restart)
  alive && rm -f /data/compat10/data/dalvik-cache/arm/.booting
  [ -f $L/compile.sh ] && sh $L/compile.sh start;;
hello) alive || { echo "not running"; exit 1; }
  sh $L/enter.sh /system/bin/compat10_zygote spawn --runtime-args --setuid=10999 --setgid=10999 --runtime-flags=0 \
    --target-sdk-version=29 --nice-name=compat10.hello --seinfo=default com.android.internal.compat10.HelloProcess 20000
  sleep 3; $BB ps | $BB grep compat10.hello | $BB grep -v grep; logcat -d | $BB grep HELLO_PROCESS;;
stop) [ -f $L/compile.sh ] && sh $L/compile.sh stop; alive && kill $Z && sleep 1; alive && kill -9 $Z; rm -f $F; [ -f $L/keystore.sh ] && sh $L/keystore.sh stop; [ -f $L/media.sh ] && sh $L/media.sh stop; echo stopped;;
esac
alive && { echo "zygote $Z"; $BB grep -E 'VmRSS|VmSize|Threads' /proc/$Z/status; ls -l /proc/$Z/fd; }
$BB free | $BB head -2; echo "KitKat zygote: $($BB pidof zygote), system_server: $($BB pidof system_server), surfaceflinger: $($BB pidof surfaceflinger)"; echo TEST_ZYGOTE_END
