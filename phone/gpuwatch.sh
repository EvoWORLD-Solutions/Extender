# gpuwatch.sh <seconds>: wait until GPU stop, then save everything about it to /data/local/tmp/gpuhang_<time>
B=/system/xbin/busybox; P=/sys/kernel/debug/pvr; n=$1
while [ $n -gt 0 ]; do
  if ! $B grep -q "Firmware Status: OK" $P/status; then
    D=/data/local/tmp/gpuhang_$(date +%H%M%S); mkdir $D; cat $P/debug_dump > $D/debug_dump.txt; sync; cat $P/status > $D/status.txt
    dmesg > $D/dmesg.txt; logcat -d -v threadtime -t 4000 > $D/logcat.txt; cat $P/debug_dump > $D/debug_dump2.txt
    for p in $($B pidof com.compat10.hello) $($B pidof surfaceflinger); do cat /proc/$p/maps > $D/maps_$p.txt; done
    chmod 755 $D; chmod 644 $D/*; sync; echo "GPU_HANG saved in $D"; exit 1
  fi
  sleep 1; n=$((n-1))
done
echo GPU_OK
