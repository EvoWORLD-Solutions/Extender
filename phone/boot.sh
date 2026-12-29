#!/system/bin/sh
# boot.sh: start Android 10 zygote while KitKat boot, as soon as storage is mounted (phone/BOOT_PLAN.md)
# started by /system/etc/install-recovery-2.sh, SuperSU's install-recovery.sh run it every boot. --now = no wait (test by hand)
# off switch: /data/compat10/noboot (TWRP is ok too). if 3 boots in a row did not stay up 2 minutes, it stay off by itself
B=/data/compat10/data/compat10_boot; BB=/system/xbin/busybox; L=$B/boot.log; C=$B/boot_tries
log() { echo "$($BB date '+%F %T') $*" >> $L; }
[ $($BB stat -c %s $L 2>/dev/null || echo 0) -lt 50000 ] || $BB mv -f $L $L.old
# wait only for what enter.sh need: shared storage (KitKat sdcard daemon, about 9 s after power on)
# our zygote preload while KitKat boot, so it is ready before KitKat activity manager start any Android 10 app (boot receiver too)
if [ "$1" != --now ]; then
  i=0; until $BB grep -q ' /storage/sdcard0 fuse ' /proc/mounts; do $BB usleep 250000; i=$((i+1)); [ $i -lt 480 ] || { log "no storage after 2 min"; exit 1; }; done
  rm -f $B/*.pid  # old pid from before restart. now it can be another script of ours, then that service is skipped (media, 2026-12-29)
fi
[ -f /data/compat10/noboot ] && { log "off (/data/compat10/noboot)"; exit 0; }
N=$($BB cat $C 2>/dev/null); N=${N:-0}
[ "$N" -lt 3 ] 2>/dev/null || { log "off after 3 boots that failed; delete $C to try again"; exit 1; }
echo $((N+1)) > $C; $BB sync
log "start, try $((N+1)), up $($BB cut -d' ' -f1 /proc/uptime) s, free $($BB free -m | $BB awk 'NR==2{print $4}') MB"
# memory fix (src/compat10/filecache). must be before Android program open files
# write mark first, remove it when phone stay up 2 minutes. so ONE bad boot keep it off
# off by hand: delete filecache.ko. try again: delete filecache_tried
K=$B/filecache.ko; T=$B/filecache_tried
if [ ! -f $K ]; then :
elif grep -q '^compat10_filecache ' /proc/modules; then log "memory fix already loaded"
elif [ -f $T ]; then log "memory fix off: the last boot with it did not stay up"
else : > $T; $BB sync; if insmod $K; then log "memory fix loaded, up $($BB cut -d' ' -f1 /proc/uptime) s"; else log "memory fix refused"; rm -f $T; fi
fi
sh $B/test_zygote.sh start 2>&1 | $BB grep -E 'READY|DIED|already|KEYSTORE|MEDIA' >> $L
# it wait for Android and SIM PIN by itself. failed boot count above is for this too, same as zygote
[ -f $B/volte.sh ] && $BB setsid sh $B/volte.sh boot < /dev/null >> $L 2>&1 &
sleep 120
Z=$($BB cat $B/compat10_zygote.pid 2>/dev/null)
if [ -n "$Z" ] && [ -d /proc/$Z ] && [ -n "$($BB pidof system_server)" ]; then rm -f $C; grep -q '^compat10_filecache ' /proc/modules && rm -f $T; log "fine, zygote $Z"; else log "zygote gone after 2 minutes"; fi
