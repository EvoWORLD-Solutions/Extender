# ship_with_router.sh: try keystore alone (find mistake early), then update phone, then build router (not installed)
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "${BASH_SOURCE[0]}")/.."
bash tools/try_build.sh keystore; ssh -o BatchMode=yes -o IdentityAgent="$HOME/.ssh/compat10-agent.sock" -p $BUILD_PORT $BUILD_HOST 'grep -q BUILD_OK try.log' || { echo ALL_FAILED; exit 1; }
bash tools/ship_all.sh && bash tools/build_router.sh && echo ALL_DONE || echo ALL_FAILED
