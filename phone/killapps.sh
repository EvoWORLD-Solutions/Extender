#!/system/bin/sh
# killapps.sh: kill all Android 10 app (root /data/compat10, uid 10000+). after update, app must start again with new framework
# do not use force-stop here. KitKat remember it, then no push until user open the app
BB=busybox; n=0
for d in /proc/[0-9]*; do
  [ "$($BB readlink $d/root 2>/dev/null)" = /data/compat10 ] || continue
  u=$($BB stat -c %u $d 2>/dev/null); [ "${u:-0}" -ge 10000 ] || continue
  kill -9 ${d#/proc/} 2>/dev/null && n=$((n+1))
done
echo "ended $n app processes"
