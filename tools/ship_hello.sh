# ship_hello.sh: build only our test app on VPS and install it
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1 SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"; H=$BUILD_HOST
tar czf /tmp/compat10_src.tgz -C src compat10; scp -q -P $BUILD_PORT /tmp/compat10_src.tgz $H: || exit 1
ssh -o BatchMode=yes -p $BUILD_PORT $H 'bash install_src.sh >/dev/null; bash ~/build.sh Compat10Hello 2>&1 | grep -E "error|BUILD_" | head -20'
scp -q -P $BUILD_PORT $H:aosp10/out/target/product/generic/system/app/Compat10Hello/Compat10Hello.apk phone/apps/ && adb install -r phone/apps/Compat10Hello.apk 2>&1 | tail -1
