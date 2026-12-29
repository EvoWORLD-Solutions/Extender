#!/bin/bash
# pack Android 10 graphics library, dependencies, KitKat adapters and test program as ~/gl.tgz
bash ~/addlibs.sh libEGL libGLESv1_CM libGLESv2 libhardware libsync libcrypto libvndksupport libnativewindow libstdc++ libgui
rm -rf ~/packgl && mkdir -p ~/packgl/system/bin ~/packgl/system/vendor/lib && cd ~/packgl && tar xzf ~/addlibs.tgz
P=~/aosp10/out/target/product/generic/system
cp $P/bin/compat10_gltest $P/bin/compat10_wintest system/bin/ && cp $P/lib/compat10drv/*.so system/vendor/lib/
tar czf ~/gl.tgz --owner=0 --group=0 * && ls -l ~/gl.tgz && find . -type f | sort && echo PACK_OK
