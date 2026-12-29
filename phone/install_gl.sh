#!/system/bin/sh
# add Android 10 graphics library and copy of phone's PowerVR files to /data/compat10. only read /system, never write
T=/data/compat10; V=$T/system/vendor/lib; BB=/system/xbin/busybox
cd $T && $BB tar -xzf /data/local/tmp/gl.tgz && rm /data/local/tmp/gl.tgz || exit 1
[ -e $T/vendor ] || $BB ln -s /system/vendor $T/vendor
umask 022; mkdir -p $V/egl $V/hw $T/system/etc
c() { $BB cp "$1" "$2" && $BB cmp "$1" "$2" || { echo "COPY_FAILED $1"; exit 1; }; }
for l in srv_um usc IMGegl glslcompiler pvrANDROID_WSEGL srv_init; do c /system/vendor/lib/lib$l.so $V/lib$l.so; done
for l in EGL GLESv1_CM GLESv2; do c /system/vendor/lib/egl/lib${l}_mtk.so $V/egl/lib${l}_mtk.so; done
# patched copy (tools/patch_gles.py). without it web page hang
[ -f /data/local/tmp/gles2fix.so ] && { c /data/local/tmp/gles2fix.so $V/egl/libGLESv2_mtk.so; } || echo 'WARNING: unpatched libGLESv2_mtk.so'
g=/system/vendor/lib/hw/gralloc.mt6595.so; [ -f $g ] || g=/system/lib/hw/gralloc.mt6595.so; c $g $V/hw/gralloc.mt6595.so
c /system/lib/libion.so $V/libion.so
# picture converter for decoded video (src/compat10/kkshim/guiext.cpp)
for l in libdpframework libm4u libpq_prot libstlport; do c /system/lib/$l.so $V/$l.so; done
c /data/local/tmp/ld.config.txt $T/system/etc/ld.config.txt
$BB chmod 755 $T/system/bin/compat10_*; chmod 755 $V $V/egl $V/hw; $BB find $V -type f | $BB xargs $BB chmod 644
$BB find $V $T/vendor | $BB sort; $BB du -sh $T; echo INSTALL_GL_OK
