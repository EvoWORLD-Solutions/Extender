#!/system/bin/sh
# install gcc in Debian chroot, build binderver.c there, run it from /data/local/tmp
# mounts are same as debian.sh. the ones added here are removed at end
export PATH=/data/local/bin:$PATH
R=/data/local/debian
T=/data/local/tmp
M=""
m(){ grep -q " $R/$1 " /proc/mounts && return; shift_t=$1; shift; echo "+ mount $* $R/$shift_t"; mount "$@" $R/$shift_t && M="$R/$shift_t $M"; }
m dev -o bind /dev
m dev/pts -t devpts devpts
m proc -t proc proc
m sys -t sysfs sysfs
IN="chroot $R /usr/bin/env -i HOME=/root TERM=xterm LC_ALL=C PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive"
set -x
$IN cat /etc/debian_version
$IN apt-get update
$IN apt-get install -y --no-install-recommends gcc libc6-dev
$IN gcc --version
cp $T/binderver.c $R/tmp/binderver.c
$IN gcc -static -O2 -Wall -o /tmp/binderver /tmp/binderver.c
cp $R/tmp/binderver $T/binderver
chmod 755 $T/binderver
rm $R/tmp/binderver $R/tmp/binderver.c
cd $T
./binderver
set +x
for x in $M; do echo "+ umount $x"; umount $x; done
echo "=== DONE ==="
