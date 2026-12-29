#!/bin/bash
# pack whole compat10 tree (runtime, framework, graphics, fonts, tests) as ~/compat10_fw.tgz. KitKat files are added on phone
set -e
cd ~/aosp10; O=out/target/product/generic; W=~/packfw; rm -rf "$HOME/packfw"; mkdir -p $W/apex $W/data/{local/tmp,dalvik-cache,zygote} $W/{dev,proc,sys}
cp -a $O/system $W/system
for a in runtime conscrypt media; do
  s=$W/system/apex/com.android.$a; [ -d $s ] || s=$s.debug; mv $s $W/apex/com.android.$a; done
ls $W/system/apex; find $W -name '*_asan*' -delete
# module only library (APEX_MODULE_LIBS in build/make/core/main.mk). copy in /system/lib would be found first and break loading
for l in libandroidio libdexfile_external libicui18n libicuuc libnativebridge libnativehelper libnativeloader libandroidicu libpac; do
  rm -f "$W/system/lib/$l.so"; done
mkdir -p $W/system/vendor/lib && mv $W/system/lib/compat10drv/*.so $W/system/vendor/lib/ && rmdir $W/system/lib/compat10drv
# KkWebView.java look for WebView in /system/webview
[ -d $W/system/product/app/webview ] && rm -rf $W/system/webview && mv $W/system/product/app/webview $W/system/webview
# newer WebView from LineageOS (copy on PC: webview159/webview.apk) instead of the one in source tree
[ -f ~/webview159.apk ] && cp ~/webview159.apk $W/system/webview/webview.apk || echo "MISSING ~/webview159.apk"
ls $W/system/webview/*.apk || echo "MISSING webview"
# files copied by product rules. single target build does not do it
E=$W/system/etc; mkdir -p $E/selinux
cp frameworks/base/config/preloaded-classes system/core/rootdir/etc/public.libraries.android.txt $E/; mv $E/public.libraries.android.txt $E/public.libraries.txt
mkdir -p $E/compat10; cp ~/media_codecs.xml $E/compat10/; cp ~/media_profiles_V1_0.xml $E/; cp ~/compat10.prop $E/compat10.prop; cp ~/ld.config.txt $E/ld.config.txt; cp ~/seapp_contexts $E/selinux/plat_seapp_contexts
R=$(find $O -name init.environ.rc | head -1); echo "environ: $R"
sed -n 's/^ *export \(BOOTCLASSPATH\|DEX2OATBOOTCLASSPATH\) /\1=/p' $R > $E/compat10.env; cat $E/compat10.env
for j in $(sed -n 's/^BOOTCLASSPATH=//p' $E/compat10.env | tr : ' '); do [ -f $W$j ] && echo "ok $j" || echo "MISSING $j"; done
grep -v '^#' $E/public.libraries.txt | while read l x; do [ -n "$l" ] && [ ! -e $W/system/lib/$l ] && ! find $W/apex -name "$l" | grep -q . && echo "MISSING public $l"; done || true
grep -oE '>\s*[A-Za-z0-9_-]+\.(ttf|otf|ttc)|^\s*[A-Za-z0-9_-]+\.(ttf|otf|ttc)' $E/fonts.xml | tr -d '> ' | sort -u | while read f; do [ -f $W/system/fonts/$f ] || echo "MISSING font $f"; done
ls $W/system/framework/arm | head -40
chmod 755 $W/system/bin/*; du -sh $W $W/*/ $W/system/*/; find $W -xtype l | head
tar -C $W -czf ~/compat10_fw.tgz --owner=0 --group=0 .; ls -l ~/compat10_fw.tgz; sha1sum ~/compat10_fw.tgz; echo PACK_FW_OK
