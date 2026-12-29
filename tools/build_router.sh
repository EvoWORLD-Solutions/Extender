# build_router.sh: build router module on VPS -> phone/apps/new/Compat10Router.apk (not installed, that need reboot)
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1 SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"; H=$BUILD_HOST
T=$(mktemp -d); W=$(cygpath -m "$T"); mkdir -p phone/apps/new
tar czf $T/compat10_src.tgz -C src compat10; scp -q -P $BUILD_PORT $W/compat10_src.tgz $H: || exit 1
ssh -t -o BatchMode=yes -p $BUILD_PORT $H 'df -h / | tail -1; bash install_src.sh >/dev/null; bash ~/build.sh Compat10Router 2>&1 | tee /tmp/router_build.log; grep -q BUILD_OK /tmp/router_build.log' || { echo ROUTER_FAILED; exit 1; }
scp -q -P $BUILD_PORT $H:aosp10/out/target/product/generic/system/app/Compat10Router/Compat10Router.apk phone/apps/new/ && echo ROUTER_BUILT
