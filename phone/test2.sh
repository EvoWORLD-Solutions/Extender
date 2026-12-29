#!/system/bin/sh
# ART: version, interpreter only, then JIT. no boot image yet (-Xnoimage-dex2oat)
E=/data/local/tmp/enter.sh; H=/data/local/tmp/hello.dex
[ -f /data/local/tmp/public.libraries.txt ] && mkdir -p /data/compat10/system/etc && cat /data/local/tmp/public.libraries.txt > /data/compat10/system/etc/public.libraries.txt
t() { n="$1"; shift; echo "--- $n"; logcat -c; busybox timeout 120 sh $E "$@" 2>&1; rc=$?; echo "rc=$rc"
  [ $rc = 0 ] || { echo "TEST2_FAILED at: $n"; dmesg | grep -iE 'avc|segv|signal 11' | tail -8; logcat -d | grep -a -iE 'F/|E/|linker|avc|dalvikvm' | grep -a -v 'D/dalvikvm' | tail -40; exit 1; }; }
t "interpreter" dalvikvm -Xnoimage-dex2oat -Xint -cp $H Hello 20
t "JIT" dalvikvm -Xnoimage-dex2oat -Xusejit:true -cp $H Hello 27
logcat -d | grep -a -iE '^[WEF]/' | grep -a -iE 'dalvikvm|art|jit|libc' | tail -15
dmesg | grep -i 'avc.*denied' | tail -5
echo "mounts left: $(grep -c compat10 /proc/mounts)"
echo TEST2_OK
