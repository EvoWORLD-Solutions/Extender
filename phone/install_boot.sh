#!/system/bin/sh
# install_boot.sh <folder with files>: put zygote scripts in /data/compat10/data/compat10_boot, forwarder in /data/local/tmp
# /system is not changed. stop zygote first (test_zygote.sh stop), pid file move
S=$1; B=/data/compat10/data/compat10_boot
mkdir -p $B && chmod 700 $B
for f in enter.sh test_zygote.sh boot.sh keystore.sh media.sh compile.sh; do cp $S/$f $B/$f.new && mv $B/$f.new $B/$f; done
chmod 700 $B/*.sh
# compat10: property area patcher (static binary). test_zygote.sh run it at zygote start, see enter.sh
[ -f $S/compat10_propgen ] && { cp $S/compat10_propgen $B/compat10_propgen.new && mv $B/compat10_propgen.new $B/compat10_propgen && chmod 755 $B/compat10_propgen; }
for f in enter.sh test_zygote.sh; do printf '#!/system/bin/sh\nexec sh %s/%s "$@"\n' $B $f > /data/local/tmp/$f; chmod 755 /data/local/tmp/$f; done
ls -la $B; echo INSTALL_BOOT_OK
