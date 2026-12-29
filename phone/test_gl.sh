#!/system/bin/sh
# test_gl.sh load|init|draw : one stage per run. save driver's kernel message too
L=/data/local/tmp/test_gl_$1.log; BB=/system/xbin/busybox
{ echo "=== $1"
  $BB timeout 60 sh /data/local/tmp/enter.sh /system/bin/compat10_gltest $1 2>&1; echo "rc=$?"
  echo "--- kernel"; dmesg | $BB grep -iE 'pvr|rgx|avc|segv|signal|oops|gltest' | tail -25
  echo "mounts left: $($BB grep -c compat10 /proc/mounts)"; echo "TEST_GL_END"; } 2>&1 | $BB tee $L
$BB sync
