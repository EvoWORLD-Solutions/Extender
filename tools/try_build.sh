# try_build.sh <targets>: send src/compat10 and build only these targets on VPS, live. install nothing
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1 SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"; H=$BUILD_HOST
# PC sometimes can not look up server name for some seconds
for i in 1 2 3 4 5 6; do ssh -o BatchMode=yes -o ConnectTimeout=8 -p $BUILD_PORT $H true && break; sleep 3; done
S=$(cygpath -m "$(mktemp -d)"); tar --force-local -czf $S/compat10_src.tgz -C src compat10 && scp -q -P $BUILD_PORT $S/compat10_src.tgz vps/patch_keystore.py vps/reapply_keystore.sh $H: || exit 1
ssh -t -o BatchMode=yes -p $BUILD_PORT $H "df -h / | tail -1; bash install_src.sh >/dev/null; bash reapply_keystore.sh && bash ~/build.sh $* 2>&1 | tee ~/try.log"
