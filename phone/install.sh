#!/system/bin/sh
# unpack ART tree into /data/compat10. stop if something is still mounted there
R=/data/compat10
if grep -q " $R" /proc/mounts; then echo "INSTALL_FAILED: mounts active"; exit 1; fi
mkdir -p $R && cd $R && busybox tar -xzf /data/local/tmp/compat10.tgz || { echo INSTALL_FAILED; exit 1; }
chown -R 0:0 $R; chmod 755 $R; rm /data/local/tmp/compat10.tgz
ls -l $R; du -sh $R; df /data; echo INSTALL_OK
