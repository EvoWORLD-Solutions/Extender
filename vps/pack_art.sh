#!/bin/bash
# build libstdc++ and hello.dex, pack ART tree as ~/compat10.tgz
set -e
bash ~/b.sh libstdc++ 2>&1 | tail -3
cd ~/aosp10; O=out/target/product/generic; W=~/pack; rm -rf $W; mkdir -p $W/apex $W/data/local/tmp $W/data/dalvik-cache $W/dev $W/proc $W/sys $W/hello
cp -a $O/system $W/system; mv $W/system/apex/com.android.runtime.debug $W/apex/com.android.runtime; rmdir $W/system/apex
find $W -name '*_asan*' -delete; ls -l $O/system/lib/libstdc++.so
prebuilts/jdk/jdk9/linux-x86/bin/javac --release 8 -d $W/hello ~/Hello.java
prebuilts/jdk/jdk9/linux-x86/bin/java -cp prebuilts/r8/r8-master.jar com.android.tools.r8.D8 --min-api 29 --output $W/hello $W/hello/*.class 2>/dev/null || out/host/linux-x86/bin/d8 --min-api 29 --output $W/hello $W/hello/*.class
mv $W/hello/classes.dex $W/data/local/tmp/hello.dex; rm -rf $W/hello
find $W -xtype l | head; du -sh $W; tar -C $W -czf ~/compat10.tgz --owner=0 --group=0 .; ls -l ~/compat10.tgz $W/data/local/tmp; sha1sum ~/compat10.tgz; echo PACK_DONE
