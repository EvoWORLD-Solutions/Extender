#!/system/bin/sh
# router.sh on [package...] | off | status | xposed-off | xposed-on
# on/off: which app Xposed module send to Android 10. if list existed at last boot it work now, else after reboot
# xposed-off: Xposed (all modules) is skipped from next boot. TWRP can do same, see phone/UNDO.md
R=/data/compat10/route.txt; D=/data/data/de.robv.android.xposed.installer/conf/disabled; BB=/system/xbin/busybox
case "$1" in
on) shift; [ $# -gt 0 ] || set -- com.compat10.hello; umask 022; : > $R.new; for p in "$@"; do echo $p >> $R.new; done
  chmod 644 $R.new; $BB mv $R.new $R;;
off) rm -f $R;;
xposed-off) : > $D; chmod 644 $D;;
xposed-on) rm -f $D;;
esac
$BB sync
[ -f $R ] && { echo "route list:"; $BB cat $R; } || echo "router off (no list)"
[ -f $D ] && echo "Xposed: DISABLED from the next boot" || echo "Xposed: enabled"
$BB grep compat10 /data/data/de.robv.android.xposed.installer/conf/modules.list || echo "module not active in Xposed"
echo ROUTER_END
