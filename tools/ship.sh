# ship.sh [build]: apply patches, full build, update phone, restart zygote
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1 SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"
# VPS name lookup fail sometimes for few seconds. repeat only when there was no connection (255)
ssh() { local i r; for i in 1 2 3 4 5 6; do command ssh "$@"; r=$?; [ $r = 255 ] || return $r; echo "no connection, trying again" >&2; sleep 5; done; return $r; }
scp() { local i r; for i in 1 2 3 4 5 6; do command scp "$@"; r=$?; [ $r = 0 ] && return 0; echo "copy failed, trying again" >&2; sleep 5; done; return $r; }
H=$BUILD_HOST; S=$(cygpath -m "$(mktemp -d)")
tar --force-local -czf $S/base_src.tgz -C src/frameworks_base core native; tar --force-local -czf $S/native_src.tgz -C src/frameworks_native libs; tar --force-local -czf $S/av_src.tgz -C src/frameworks_av camera media drm; tar --force-local -czf $S/compat10_src.tgz -C src compat10
scp -q -P $BUILD_PORT $S/base_src.tgz $S/native_src.tgz $S/av_src.tgz $S/compat10_src.tgz tools/kktables.py vps/patch_*.py vps/reapply_*.sh vps/translators.sh vps/targets_zygote.txt phone/media_codecs.xml vps/SurfaceView_kitkat.java $H: || exit 1
ssh -t -o BatchMode=yes -p $BUILD_PORT $H 'bash install_src.sh >/dev/null; mv kktables.py kk/; bash translators.sh > tr.log 2>&1; grep -q TRANSLATORS_OK tr.log || { tail -30 tr.log; exit 1; }
: > ~/build.log; tmux new-session -d -s build "bash ~/build.sh $(cat ~/targets_zygote.txt ~/targets_art.txt ~/targets_framework.txt ~/fonts.txt | tr "\n" " ") webview Compat10Hello Compat10Router Compat10Config compat10-tests $(echo compat10_kk_lib{cutils,utils,ui,gui,gui_ext,ged,corkscrew,vcodecdrv,vcodec_utility}) 2>&1 | tee ~/build.log"
tail -n +1 -F ~/build.log & T=$!; while ! grep -qE "BUILD_(OK|FAILED)" ~/build.log; do sleep 2; done; sleep 1; kill $T; grep -nE "error:|FAILED" ~/build.log | cut -c1-260 | head -20; tail -1 ~/build.log; grep -q BUILD_OK ~/build.log' || exit 1
[ "$1" = build ] && { echo SHIP_BUILT; exit 0; }  # nothing change on phone
scp -q -P $BUILD_PORT $H:aosp10/out/target/product/generic/system/app/Compat10Hello/Compat10Hello.apk $S/new.apk || exit 1
# app live longer than zygote and would keep old code. kill process, no force-stop: KitKat remember force stop
# even after reboot, then its Google service give no push until user open the app
adb push phone/killapps.sh /data/local/tmp/killapps.sh >/dev/null && adb shell "su -c 'sh /data/local/tmp/killapps.sh'"
adb shell "su -c 'sh /data/local/tmp/test_zygote.sh stop'" | head -1
bash tools/update_fw.sh | tail -3
cmp -s $S/new.apk phone/apps/Compat10Hello.apk || { cp $S/new.apk phone/apps/Compat10Hello.apk; adb install -r phone/apps/Compat10Hello.apk 2>&1 | tail -1; }
adb shell "su -c 'sh /data/local/tmp/test_zygote.sh start'" | grep -E "READY|DIED"
echo SHIP_END
