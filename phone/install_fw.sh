#!/system/bin/sh
# replace Android 10 files in /data/compat10 with full framework. driver copy from install_gl.sh stay
T=/data/compat10; P=/data/local/tmp/compat10_fw.tgz; BB=/system/xbin/busybox
[ "$($BB sha1sum $P | $BB cut -d' ' -f1)" = "$1" ] || { echo "UPLOAD_DAMAGED"; exit 1; }
[ "$($BB grep -c $T /proc/mounts)" = 0 ] || { echo "SOMETHING_MOUNTED"; exit 1; }
for d in dev proc sys; do [ -z "$(ls $T/$d)" ] || { echo "$T/$d is not empty"; exit 1; }; done
cd $T && $BB tar -xzf $P && rm $P || { echo EXTRACT_FAILED; exit 1; }
umask 022; mkdir -p $T/storage $T/mnt $T/acct $T/data/data $T/data/anr; chmod 771 $T/data $T/data/data
# app is not root. every folder it read must be open
chmod 755 $T/storage $T/mnt $T/acct; chmod 775 $T/data/anr; $BB find $T/system $T/apex -type d | $BB xargs $BB chmod 755
$BB find $T/system/vendor $T/system/etc $T/system/framework $T/system/fonts $T/system/lib $T/system/usr -type f | $BB xargs $BB chmod 644
ls $T/system/vendor/lib $T/system/vendor/lib/egl; $BB du -sh $T; $BB df -h /data; $BB sync; echo INSTALL_FW_OK
