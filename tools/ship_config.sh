# ship_config.sh: build only Config app on VPS and install it (old APK goes to phone/apps/old)
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1 SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"; H=$BUILD_HOST
T=$(mktemp -d); W=$(cygpath -m "$T")
tar czf $T/compat10_src.tgz -C src compat10; scp -q -P $BUILD_PORT $W/compat10_src.tgz $H: || exit 1
ssh -t -o BatchMode=yes -p $BUILD_PORT $H 'df -h / | tail -1; bash install_src.sh >/dev/null; bash ~/build.sh Compat10Config 2>&1 | tee /tmp/cfg_build.log; grep -q BUILD_OK /tmp/cfg_build.log' || { echo SHIP_FAILED; exit 1; }
scp -q -P $BUILD_PORT $H:aosp10/out/target/product/generic/system/app/Compat10Config/Compat10Config.apk $W/new.apk || { echo SHIP_FAILED; exit 1; }
cp phone/apps/Compat10Config.apk phone/apps/old/Compat10Config_$(date +%m%d_%H%M).apk; cp $T/new.apk phone/apps/Compat10Config.apk
adb install -r phone/apps/Compat10Config.apk 2>&1 | tail -1; echo SHIP_DONE
