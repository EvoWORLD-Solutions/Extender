#!/bin/bash
# skiatest.sh [source]: build compat10_skiatest on VPS, put it on phone and run (Android Skia draw video picture)
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1 SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"; H=$BUILD_HOST; T=$(cygpath -u "$TEMP")
tar czf $T/compat10_src.tgz -C src compat10 && scp -q -P $BUILD_PORT "$T/compat10_src.tgz" $H: || exit 1
ssh -o BatchMode=yes -p $BUILD_PORT $H 'bash install_src.sh >/dev/null; bash build.sh compat10_skiatest > build.log 2>&1; grep -E "error:" -A3 build.log | head -40; tail -1 build.log; grep -q ^BUILD_OK build.log' || exit 1
scp -q -C -P $BUILD_PORT $H:aosp10/out/target/product/generic/system/bin/compat10_skiatest "$T/" && adb push "$(cygpath -w "$T/compat10_skiatest")" /data/local/tmp/ | tail -1
adb shell "su -c 'cat /data/local/tmp/compat10_skiatest > /data/compat10/system/bin/compat10_skiatest; chmod 755 /data/compat10/system/bin/compat10_skiatest; sh /data/local/tmp/enter.sh /system/bin/compat10_skiatest $1; echo rc=\$?'" | tr -d '\r'
