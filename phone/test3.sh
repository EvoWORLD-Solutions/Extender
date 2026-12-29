#!/system/bin/sh
# dex2oat: boot image on phone, then Hello compiled ahead of time, JIT off
E=/data/local/tmp/enter.sh; H=/data/local/tmp/hello.dex; J=/apex/com.android.runtime/javalib; C=/data/dalvik-cache/arm
fail() { echo "TEST3_FAILED at: $1"; dmesg | grep -iE 'avc|segv|signal 11|lowmem' | tail -8; logcat -d | grep -a -iE 'F/|E/|dex2oat' | tail -30; exit 1; }
logcat -c; sh $E /system/bin/mkdir -p $C
D=""; for j in core-oj core-libart okhttp bouncycastle apache-xml; do D="$D --dex-file=$J/$j.jar --dex-location=$J/$j.jar"; done
echo "--- boot image"; s=$(date +%s)
sh $E dex2oat $D --oat-file=$C/boot.oat --oat-location=/data/dalvik-cache/boot.oat --image=$C/boot.art --base=0x70000000 \
  --instruction-set=arm --instruction-set-variant=cortex-a15 --compiler-filter=speed --generate-mini-debug-info --runtime-arg -Xms64m --runtime-arg -Xmx64m --android-root=/system 2>&1 || fail "boot image"
echo "seconds: $(( $(date +%s) - s ))"; ls -l /data/compat10$C
mkdir -p /data/compat10/data/local/tmp/oat/arm; echo "--- compile Hello"
sh $E dex2oat --dex-file=$H --dex-location=$H --oat-file=/data/local/tmp/oat/arm/hello.odex --boot-image=/data/dalvik-cache/boot.art \
  --instruction-set=arm --instruction-set-variant=cortex-a15 --compiler-filter=speed 2>&1 || fail "compile Hello"
ls -l /data/compat10/data/local/tmp/oat/arm
echo "--- run compiled, JIT off"
mkdir -p /data/compat10/data/local/tmp/oat/arm; s=$(date +%s); sh $E dalvikvm -Ximage:/data/dalvik-cache/boot.art -Xnoimage-dex2oat -Xusejit:false -verbose:oat -cp $H Hello 27 2>&1 || fail "run compiled"
logcat -d | grep -a -iE 'dalvikvm.*(oat|image)|dex2oat' | grep -a -v '^D/dalvikvm' | tail -15
echo "mounts left: $(grep -c compat10 /proc/mounts)"; busybox du -sh /data/compat10; df /data | tail -1
echo TEST3_OK
