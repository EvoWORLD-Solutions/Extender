#!/system/bin/sh
# compat10: test compat10_propgen on a COPY of the live property area
# system is not changed: copy /dev/__properties__, patch the copy, scan both
# build the tool static in phone's Debian chroot. run as root: su -c 'sh /data/local/tmp/propgen_test.sh'
R=/data/local/debian; T=/data/local/tmp; BB=/system/xbin/busybox
export PATH=/data/local/bin:$PATH
M=""
m(){ $BB grep -q " $R/$1 " /proc/mounts && return; t=$1; shift; mount "$@" $R/$t && M="$R/$t $M"; }
m dev -o bind /dev
m proc -t proc proc
IN="chroot $R /usr/bin/env -i HOME=/root LC_ALL=C PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

$IN sh -c 'command -v gcc >/dev/null 2>&1' || { echo "installing gcc in chroot"; $IN apt-get update >/dev/null; $IN apt-get install -y --no-install-recommends gcc libc6-dev; }
cp $T/compat10_propgen.c $R/tmp/compat10_propgen.c
$IN gcc -static -O2 -Wall -o /tmp/compat10_propgen /tmp/compat10_propgen.c && echo BUILD_OK || { echo BUILD_FAIL; exit 1; }
cp $R/tmp/compat10_propgen $T/compat10_propgen; chmod 755 $T/compat10_propgen

cp /dev/__properties__ $T/props.orig
echo "--- run ---"
$T/compat10_propgen $T/props.orig $T/compat10.prop $T/props.patched

echo "--- KitKat signatures (orig -> patched; patched MUST be 0) ---"
for s in 4.4.2 KOT49H KTU84 "L901:4.4.2"; do
  o=$($BB tr '\000' '\n' < $T/props.orig    | $BB grep -c -F "$s")
  p=$($BB tr '\000' '\n' < $T/props.patched | $BB grep -c -F "$s")
  echo "$s : $o -> $p"
done
echo "--- Android 10 identity now in patched ---"
for s in "QP1A.190711.020" "L901:10"; do
  printf '%s : ' "$s"; $BB tr '\000' '\n' < $T/props.patched | $BB grep -c "$s"
done
echo "--- sizes (must be identical) ---"; $BB ls -l $T/props.orig $T/props.patched

rm -f $T/props.orig $T/props.patched $R/tmp/compat10_propgen.c $R/tmp/compat10_propgen
for x in $M; do umount $x 2>/dev/null; done
echo "(kept $T/compat10_propgen for deploy)"
echo PROPGEN_TEST_END
