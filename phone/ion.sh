# ion.sh: graphics memory of every process (KitKat ion debug files)
B=busybox; for f in /sys/kernel/debug/ion/heaps/* /sys/kernel/debug/ion/ion_mm_heap; do [ -f $f ] && { echo "== $f"; $B grep -iE "total|mediaserver|kiwi" $f | $B head -12; }; done
