#!/system/bin/sh
# filecache.sh dry | on | off | status: src/compat10/filecache, cached file can use high memory. memory only, restart remove it
D=/data/local/tmp; M=compat10_filecache
case "$1" in
dry) insmod $D/filecache_dry.ko; echo "(an error above is right: the test version never stays loaded)";;
on) grep -q "^$M " /proc/modules || insmod $D/filecache.ko;;
off) rmmod $M;;
esac
grep "^$M " /proc/modules || echo "not loaded"; dmesg | grep -a "compat10 filecache" | /system/xbin/busybox tail -3
