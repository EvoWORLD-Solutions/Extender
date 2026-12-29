#!/bin/bash
# write Java code of Android 10 binder interfaces to ~/kk/a10, for tools/kktables.py
cd ~/aosp10; A=out/soong/host/linux-x86/bin/aidl; rm -rf ~/kk/a10 ~/kk/a10.err; mkdir -p ~/kk/a10
INC=""; for d in core graphics location lowpan media drm opengl sax telecomm telephony wifi keystore rs; do INC="$INC -Iframeworks/base/$d/java"; done
for d in frameworks/av/media/libaudioclient/aidl frameworks/av/camera/aidl frameworks/native/aidl/{binder,gui} frameworks/native/cmds/dumpstate/binder frameworks/native/libs/incidentcompanion/binder system/netd/server/binder system/bt/binder system/security/keystore/binder system/update_engine/binder_bindings system/vold/binder system/gsid/aidl frameworks/native/libs/binder/aidl; do [ -d $d ] && INC="$INC -I$d"; done
for f in $(cd frameworks/base; grep -rlE "^\s*(oneway )?interface " --include=I*.aidl {core,location,media,telecomm,telephony,wifi,drm}/java); do echo frameworks/base/$f; done | xargs -P12 -n1 $A -b $INC -o$HOME/kk/a10 2>>~/kk/a10.err
echo "$(find ~/kk/a10 -name '*.java' | wc -l) interfaces"; grep -c . ~/kk/a10.err; head -5 ~/kk/a10.err
