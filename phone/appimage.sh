#!/system/bin/sh
# appimage.sh build <package>: compile app from profile WITH startup snapshot (app image, .art) into <name>.img.*. nothing use it yet
# appimage.sh use <package> with|without: put these files in place, with or without snapshot. old one is kept as <name>.old.*
# appimage.sh undo <package>: old files again. appimage.sh list
R=/data/compat10; BB=/system/xbin/busybox; L=$R/data/compat10_boot; C=/data/dalvik-cache/arm
[ "$1" = list ] && { ls -l $R$C | $BB grep -E '\.(img|old)\.|\.art$'; exit; }
a=$(ls /data/app/$2-*.apk | $BB head -1); [ -f "$a" ] || { echo "no such app"; exit 1; }
n=$C/$(echo ${a#/} | $BB tr / @)@classes
case "$1" in
build) echo compat10_appimage > /sys/power/wake_lock; s=$(date +%s); rm -f $R$n.img.*
  cp $R/data/misc/profiles/cur/0/$2/primary.prof $R$n.img.prof
  lib=$(APPS=1 sh $L/enter.sh /system/bin/app_process32 /system/bin com.android.internal.compat10.KkSplash libs $2 2>&1 | $BB grep '^libs .*end$'); lib=${lib#libs }
  [ -n "$lib" ] || { echo "libraries not known"; echo compat10_appimage > /sys/power/wake_unlock; exit 1; }
  APPS=1 $BB nice -n 10 sh $L/enter.sh dex2oat --dex-file=$a --dex-location=$a --oat-file=$n.img.dex --oat-location=$n.dex --app-image-file=$n.img.art --image-format=lz4 \
    --profile-file=$n.img.prof --compiler-filter=speed-profile --instruction-set=arm --instruction-set-variant=cortex-a15 --instruction-set-features=default \
    --boot-image=/system/framework/boot.art "--class-loader-context=PCL[${lib% end}]" -j4 --runtime-arg -Xms64m --runtime-arg -Xmx512m > $L/appimage.out 2>&1
  rc=$?; echo compat10_appimage > /sys/power/wake_unlock; $BB tail -3 $L/appimage.out | $BB cut -c1-300; rm -f $L/appimage.out
  echo "$2 rc $rc, $(( $(date +%s) - s )) s"; ls -l $R$n.img.*; [ $rc = 0 ] && chmod 644 $R$n.img.dex $R$n.img.vdex $R$n.img.art;;
use) for x in dex vdex; do [ -s $R$n.img.$x ] || { echo "build first"; exit 1; }; done
  for x in dex vdex; do [ -f $R$n.old.$x ] || $BB mv $R$n.$x $R$n.old.$x; rm -f $R$n.$x; $BB ln $R$n.img.$x $R$n.$x; done
  rm -f $R$n.art; [ "$3" = with ] && $BB ln $R$n.img.art $R$n.art; echo "$2 $3";;
undo) for x in dex vdex; do [ -f $R$n.old.$x ] && { rm -f $R$n.$x; $BB mv $R$n.old.$x $R$n.$x; }; done; rm -f $R$n.art; echo "$2 as before";;
esac
