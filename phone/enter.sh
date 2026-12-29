#!/system/bin/sh
# enter.sh <command...>: run command inside /data/compat10. mount is in private namespace, gone on exit
R=/data/compat10; BB=/system/xbin/busybox
if [ "$1" != "--in" ]; then exec busybox unshare -m /system/bin/sh $0 --in "$@"; fi
shift
busybox mount --make-rprivate / 2>/dev/null
for d in dev proc sys; do busybox mount -o rbind /$d $R/$d || { echo "mount $d failed"; exit 1; }; done
# /storage is part of root file system, can not bind it. so bind its mounts one by one
# APPS=1 (zygote): installed apps, app data and shared storage are same files on both sides
if [ "$APPS" = 1 ]; then
  umask 022; mkdir -p $R/data/app $R/data/app-lib $R/data/media $R/data/user $R/mnt $R/storage/sdcard0; [ -L $R/data/user/0 ] || ln -s /data/data $R/data/user/0
  [ -L $R/sdcard ] || ln -s /storage/sdcard0 $R/sdcard; [ -L $R/mnt/sdcard ] || ln -s /storage/sdcard0 $R/mnt/sdcard
  # KitKat certificates, user keep them up to date
  C=/system/etc/security/cacerts; mkdir -p $R$C && $BB mount -o bind $C $R$C || { echo "mount $C failed"; exit 1; }
  # KitKat system apps, read only. icon and name for chooser. Android 10 tree has nothing needed here
  # bind one by one, without root apps (SuperSU's Superuser.apk, Xposed). no Android 10 app need them (Config app, Root)
  for d in system/app system/priv-app system/vendor/operator/app; do
    [ -d /$d ] || continue
    mkdir -p $R/$d && $BB mount -t tmpfs -o mode=0755 none $R/$d || { echo "mount $d failed"; continue; }
    for f in /$d/*; do
      case "${f##*/}" in *[Ss]uper[Ss][Uu]*|*[Ss]uperuser*|*[Xx]posed*) continue;; esac
      if [ -d "$f" ]; then mkdir "$R$f"; else : > "$R$f"; fi
      $BB mount -o bind "$f" "$R$f" && $BB mount -o remount,bind,ro "$R$f"
    done
    $BB mount -o remount,ro $R/$d
  done
  # build.prop and default.prop for app that read the file: KitKat one, with every value changed by compat10.prop
  # (sdk 29, locked boot, adb secure...). so file is same as getprop. KitKat /default.prop (debuggable=1) is not in the tree
  P=$R/system/etc/compat10.prop
  $BB awk -F= 'FNR==NR { if ($0 !~ /^#/ && index($0, "=")) v[$1] = substr($0, length($1) + 2); next }
    /^#/ || !index($0, "=") { print; next } { k = $1; if (k in v) { print k "=" v[k]; seen[k] = 1 } else print }
    END { for (k in v) if (!(k in seen) && k ~ /^ro\.(build|product)\./) print k "=" v[k] }' $P /system/build.prop > $R/system/build.prop.new &&
    chmod 644 $R/system/build.prop.new && mv $R/system/build.prop.new $R/system/build.prop
  printf 'ro.secure=1\nro.allow.mock.location=0\nro.debuggable=0\nro.adb.secure=1\npersist.sys.usb.config=mtp\n' > $R/default.prop
  chmod 644 $R/default.prop
  # Config app, Root: SuperSU su, only for "su allowed" app. zygote mount this folder over /system/xbin, which is empty like stock phone
  # parent is 0700, no app can reach it. router write allowed uid to $R/data/system/compat10_su.txt
  mkdir -p $R/system/xbin $R/data/system $R/data/compat10_su/xbin; chmod 755 $R/system/xbin; chmod 700 $R/data/compat10_su
  $BB chown 1000:1000 $R/data/system
  [ -f /system/xbin/su ] && { cp /system/xbin/su $R/data/compat10_su/xbin/su; chmod 755 $R/data/compat10_su/xbin $R/data/compat10_su/xbin/su; }
  for d in data/app data/app-lib data/data data/media storage/sdcard0; do $BB mount -o rbind /$d $R/$d || { echo "mount $d failed"; exit 1; }; done
  # compat10: native code that read /dev/__properties__ direct see KitKat build identity (4.4.2, KOT49H,
  # ro.debuggable=1, ro.secure=0 ...). give it patched copy (compat10_propgen write it at zygote start)
  # our bionic read the LIVE area by $PROPLIVE, so dynamic value and compat10.prop override are still right
  # if no copy or bind fail: real area stay, bionic read it direct (COMPAT10_PROP_LIVE unset)
  # only zygote (root) open $PROPLIVE, child inherit the mapping. so 0700 boot folder is no problem
  PP=$R/data/compat10_boot/properties_patched; PROPLIVE=$R/data/compat10_boot/proplive
  if [ -s "$PP" ]; then
    [ -f "$PROPLIVE" ] || : > "$PROPLIVE"
    if $BB mount -o bind /dev/__properties__ "$PROPLIVE" && $BB mount -o bind "$PP" "$R/dev/__properties__"; then
      PROPENV=COMPAT10_PROP_LIVE=/data/compat10_boot/proplive
    else
      $BB umount "$PROPLIVE" 2>/dev/null
    fi
  fi
fi
# Android 10 has this link (rootdir/Android.mk). app read ICU version here, TikTok crash without it
[ -L $R/system/usr/icu ] || $BB ln -s /apex/com.android.runtime/etc/icu $R/system/usr/icu
# exact class path of the build. $EXTRA can add or replace variable
[ -f $R/system/etc/compat10.env ] || { echo "no compat10.env"; exit 1; }
BCP=$($BB tr '\n' ' ' < $R/system/etc/compat10.env)
exec $BB env -i PATH=/product/bin:/apex/com.android.runtime/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin:/vendor/xbin HOME=/data \
  ANDROID_ROOT=/system ANDROID_DATA=/data ANDROID_RUNTIME_ROOT=/apex/com.android.runtime \
  ANDROID_TZDATA_ROOT=/apex/com.android.runtime ANDROID_LOG_TAGS='*:i' ANDROID_ASSETS=/system/app ANDROID_STORAGE=/storage EXTERNAL_STORAGE=/storage/sdcard0 $BCP $EXTRA \
  $PROPENV $BB chroot $R "$@"
