# add_ca.sh <hash.0>: put root certificate (PEM, file name = old subject hash) in system store. KitKat and Android 10 share it
# add_ca.sh remove <hash.0>: take it out. only file listed in /data/local/tmp/added_ca.txt can be removed
B=/system/xbin/busybox; D=/system/etc/security/cacerts; L=/data/local/tmp/added_ca.txt
if [ "$1" = remove ]; then F=${2##*/}; $B grep -qx "$F" $L || { echo "$F was not added by this script"; exit 1; }
else F=${1##*/}; [ -s "$1" ] || { echo "no file $1"; exit 1; }; [ -e $D/$F ] && { echo "$F is there already"; exit 1; }; fi
mount -o remount,rw /system || { echo "remount failed"; exit 1; }
if [ "$1" = remove ]; then $B rm "$D/$F" && $B sed -i "/^$F\$/d" $L
else $B cp "$1" "$D/$F" && chown root.root "$D/$F" && chmod 644 "$D/$F" && chcon u:object_r:system_file:s0 "$D/$F" && echo "$F" >> $L; fi
R=$?; sync; mount -o remount,ro /system || echo "still writable"
mount | grep " /system " | $B cut -d, -f1; [ $R = 0 ] && echo ADD_CA_OK || echo ADD_CA_FAILED
