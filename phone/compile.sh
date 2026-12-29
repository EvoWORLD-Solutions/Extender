#!/system/bin/sh
# compile.sh start|stop|status|now <package> [filter]: compile installed apps for Android 10 (dex2oat) into tree /data/dalvik-cache/arm
# "Optimize AOT" button of Config app: speed-profile for one app (asked(), check every 2 s)
# Android 10 app = KitKat has no compiled code for it, because router skip it. "watch" (internal, test_zygote.sh start it):
# new app, updated app or new framework: "quicken" now (WhatsApp first screen 7.0 -> 1.4 s)
# screen off and charging: "speed-profile", machine code for what user really used (ART write it in data/misc/profiles)
# <name>.key beside the code: what it was made from. if failed, no retry until something change
R=/data/compat10; BB=/system/xbin/busybox; L=$R/data/compat10_boot; C=/data/dalvik-cache/arm; Q=/data/misc/profiles/cur/0
S=$L/startread.d; W=$L/compile_watch.pid; LOG=$L/compile.log; HTTP=/system/framework/org.apache.http.legacy.jar
FAST=all  # apps helped by startread (src/compat10/startread). package names, or all = every Android 10 app. empty = none
TOUCH=touch  # small core push while screen is touched, and push for KitKat app start. empty = off. need FAST=all
say() { echo "$($BB date '+%F %T') $*" >> $LOG; }
is() { P=$($BB cat $1 2>/dev/null); [ -n "$P" ] && [ -d /proc/$P ] && $BB tr '\0' ' ' < /proc/$P/cmdline | $BB grep -q "$2"; }
name() { echo "$C/$(echo ${1#/} | $BB tr / @)@classes"; }
pkg() { p=${1##*/}; echo ${p%-*.apk}; }
ours() { [ ! -e "/data/dalvik-cache/$(echo ${1#/} | $BB tr / @)@classes.dex" ]; }
key() { $BB stat -c '%Y %s' $1 $R/system/framework/arm/boot.oat $R/system/framework/arm/boot-framework.oat 2>/dev/null | $BB tr '\n' ' '; }
profile() {  # ART write used code here. app itself write it
  d=$R$Q/$1; u=$($BB stat -c %u /data/data/$1 2>/dev/null) || return
  [ -f $d/primary.prof ] || { mkdir -p $d; : > $d/primary.prof; chmod 600 $d/primary.prof; chmod 700 $d; $BB chown -R $u:$u $d; }
  [ "$($BB stat -c %u $d/primary.prof)" = "$u" ] || $BB chown -R $u:$u $d  # reinstalled, uid is different now
}
compile() {  # <apk> <filter>
  a=$1; f=$2; q=$(pkg $a); n=$(name $a); k=$(key $a); pr=; ps=0; s=$(date +%s)
  if [ $f = speed-profile ]; then
    cp $R$Q/$q/primary.prof $R$n.prof 2>/dev/null; ps=$($BB stat -c %s $R$n.prof); pr="--profile-file=$n.prof --app-image-file=$n.new.art --image-format=lz4"  # .art = startup snapshot, class for start is prepared already (Instagram about 0.5 s faster)
  fi
  rm -f $R$n.new.*
  # must be same library list as ART see. if different, ART compare all class names, and drop compiled code when app
  # has a class that library has too (TikTok Lite: 13 s and 270 MB more memory at each start)
  lib=$(APPS=1 $BB timeout 60 $BB nice -n 15 sh $L/enter.sh /system/bin/app_process32 /system/bin com.android.internal.compat10.KkSplash libs $q 2>&1 | $BB grep '^libs .*end$')
  if [ -n "$lib" ]; then lib=${lib#libs }; lib="PCL[${lib% end}]"; else lib="PCL[]{PCL[$HTTP]}"; say "$q: libraries not known"; fi
  # second try, for very big app (TikTok Lite: 31 dex files, 270 MB). default compact dex has no more
  # address space (std::bad_alloc). without it file is bigger, result is same
  for big in "" "--compact-dex-level=none"; do
  [ -n "$big" ] && { [ $f = quicken ] || break; rm -f $R$n.new.*; say "$q $f: again without repacking"; }
  APPS=1 $BB nice -n 15 sh $L/enter.sh dex2oat $big --dex-file=$a --dex-location=$a --oat-file=$n.new.dex --oat-location=$n.dex $pr --compiler-filter=$f \
    --instruction-set=arm --instruction-set-variant=cortex-a15 --instruction-set-features=default --boot-image=/system/framework/boot.art \
    "--class-loader-context=$lib" -j4 --runtime-arg -Xms64m --runtime-arg -Xmx512m > $L/compile.out 2>&1
  rc=$?; [ $rc = 134 ] || break
  done
  rm -f $R$n.prof
  if [ $rc = 0 ] && [ -s $R$n.new.dex ] && [ "$k" = "$(key $a)" ]; then
    chmod 644 $R$n.new.*; rm -f $R$n.art; mv $R$n.new.vdex $R$n.vdex; mv $R$n.new.dex $R$n.dex; [ -s $R$n.new.art ] && mv $R$n.new.art $R$n.art; echo "$k" > $R$n.key; echo $ps > $R$n.used
    # files changed. startread must learn the start again
    [ -f $S/$q.list ] && rm $S/$q.list; [ -x $L/startread ] && $L/startread drop $R$n.dex $R$n.vdex $R$n.art
    say "$q $f $(( $(date +%s) - s )) s, $(( $($BB stat -c %s $R$n.dex) / 1024 )) KB"; return 0
  fi
  rm -f $R$n.new.*; say "$q $f FAILED ($rc): $($BB tail -2 $L/compile.out | $BB tr '\n' ' ' | $BB cut -c1-300)"
  [ $f = quicken ] && { rm -f $R$n.dex $R$n.vdex $R$n.art; echo "$k" > $R$n.key; }; return 1
}
splash() {  # draw splash now, so first start has one too (KkSplash, need router). app itself is not touched
  q=$(pkg $1); s=$(ls /data/app/$q.splits/*.apk 2>/dev/null)
  say "$q $(APPS=1 $BB timeout 60 $BB nice -n 15 sh $L/enter.sh /system/bin/app_process32 /system/bin com.android.internal.compat10.KkSplash $q $1 $s 2>&1 | $BB grep '^splash' | $BB tr '\n' ' ')"
}
look() {
  for a in /data/app/*.apk; do
    ours $a || continue
    q=$(pkg $a); [ -d /data/data/$q ] || continue; profile $q
    # after framework update: app that had speed-profile code get it again (profile is kept), others quicken
    if [ "$(cat $R$(name $a).key 2>/dev/null)" != "$(key $a)" ]; then
      if [ "$(cat $R$(name $a).used 2>/dev/null)" -gt 0 ] 2>/dev/null && [ -s $R$Q/$q/primary.prof ]; then compile $a speed-profile || compile $a quicken
      else compile $a quicken; fi
    fi
    # router keep the pictures here, and remove them at update
    [ -n "$(ls /data/system/compat10_splash/$q 2>/dev/null | $BB grep x)" ] || splash $a
  done
  states
  for x in $R$C/data@app@*.key; do  # app is gone, or KitKat app again
    [ -f "$x" ] || continue; b=${x##*/}; b=${b%@classes.key}; a=/data/app/${b#data@app@}
    [ -f $a ] && ours $a || { rm -f "${x%.key}".*; rm -f "$S/$(pkg $a).list"; say "removed ${b#data@app@}"; }
  done
}
states() {  # for Config app: files/aot/<package>.state = bytes of speed-profile code. no file = never optimized
  local D a q n s cu; D=/data/data/com.compat10.config/files/aot; [ -d /data/data/com.compat10.config ] || return; cu=$($BB stat -c %u /data/data/com.compat10.config)
  [ -d $D ] || { mkdir -p $D; $BB chown $cu:$cu $D; chmod 711 $D; }
  for a in /data/app/*.apk; do
    ours $a || continue; q=$(pkg $a); n=$R$(name $a); s=
    [ -f $n.dex ] && [ "$(cat $n.used 2>/dev/null)" -gt 0 ] 2>/dev/null && s=$($BB stat -c %s $n.dex)
    if [ -n "$s" ]; then
      [ "$(cat $D/$q.state 2>/dev/null)" = "$s" ] || { echo $s > $D/$q.state; $BB chown $cu:$cu $D/$q.state; chmod 644 $D/$q.state; }
    else rm -f $D/$q.state; fi
  done
}
asked() {  # "Optimize AOT" of Config app: files/aot/<package>.ask -> .busy -> .done or .failed
  D=/data/data/com.compat10.config/files/aot; [ -d $D ] || return; cu=$($BB stat -c %u /data/data/com.compat10.config)
  for f in $D/*.ask; do
    [ -f "$f" ] || continue; q=${f##*/}; q=${q%.ask}; $BB mv -f $f $D/$q.busy || { rm -f $f; continue; }; r=failed
    case "$q" in *[!A-Za-z0-9_.]*|.*) ;; *) a=$(ls /data/app/$q-*.apk 2>/dev/null | $BB head -1)
      if [ -f "$a" ] && ours $a && [ -d /data/data/$q ]; then profile $q; say "$q: asked for by the Config app"; compile $a speed-profile && r=done; fi;; esac
    states; : > $D/$q.$r; $BB chown $cu:$cu $D/$q.$r; chmod 644 $D/$q.$r; rm -f $D/$q.busy
  done
}
idle() { [ "$(cat /sys/class/leds/lcd-backlight/brightness)" = 0 ] && [ "$(cat /sys/class/power_supply/ac/online)$(cat /sys/class/power_supply/usb/online)" != 00 ]; }
better() {  # one app at a time, only when much more is known than last time
  for a in /data/app/*.apk; do
    ours $a || continue; q=$(pkg $a); n=$R$(name $a); [ -f $n.dex ] || continue
    z=$($BB stat -c %s $R$Q/$q/primary.prof 2>/dev/null); u=$(cat $n.used 2>/dev/null)
    [ ${z:-0} -gt 2000 ] && [ ${z:-0} -gt $(( ${u:-0} * 5 / 4 )) ] || continue
    idle || return; compile $a speed-profile || echo $z > $n.used; states
  done
}
case "$1" in
start) is $W compile.sh && exit 0; mkdir -p $R$C $R$Q; chmod 711 $R/data/dalvik-cache $R$C $R/data/misc $R/data/misc/profiles $R/data/misc/profiles/cur $R$Q
  w=20; [ $($BB cut -d. -f1 /proc/uptime) -lt 200 ] && w=120  # phone is busy after reboot
  $BB nohup sh $L/compile.sh watch $w >/dev/null 2>&1 & echo $! > $W; echo "COMPILE_READY"
  [ -x $L/startread ] && ! is $S/pid startread && { mkdir -p $S; chmod 700 $S; $BB nohup $L/startread serve $S $FAST $TOUCH > $S/log 2>&1 & echo $! > $S/pid; };;
watch) sleep $2; old=; i=0
  while true; do
    new=$(ls -l /data/app | $BB grep '\.apk'; ls /data/dalvik-cache | $BB grep '^data@app')
    if [ "$new" != "$old" ]; then sleep 10; look; old=$new; fi  # wait, install must finish first
    i=$((i+1)); [ $((i % 15)) = 0 ] && idle && better
    [ -f $LOG ] && [ $($BB stat -c %s $LOG) -gt 100000 ] && mv $LOG $LOG.old
    for j in 1 2 3 4 5 6 7 8 9 10; do asked; sleep 2; done
  done;;
stop) is $W compile.sh && kill $P; rm -f $W; is $S/pid startread && kill $P; rm -f $S/pid
  for p in $($BB pidof dex2oat); do [ "$($BB readlink /proc/$p/exe)" = $R/apex/com.android.runtime/bin/dex2oat ] && kill -9 $p; done; echo "compile stopped";;
now) a=$(ls /data/app/$2-*.apk | $BB head -1); [ -f "$a" ] && compile $a ${3:-quicken}; $BB tail -1 $LOG;;
status) is $W compile.sh && echo "running $P" || echo "not running"; $BB tail -${2:-25} $LOG; ls -l $R$C | $BB awk '/\.dex$/ {print $4, $NF}';;
esac
