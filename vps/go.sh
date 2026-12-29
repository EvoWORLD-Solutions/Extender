#!/bin/bash
# go.sh "<remote command>" [files to copy to VPS home first]. run login.sh once before
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
export SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"
H=$BUILD_HOST; O="-o BatchMode=yes -o ServerAliveInterval=30"
cmd="$1"; shift
if [ $# -gt 0 ]; then scp $O -P $BUILD_PORT "$@" "$H:" || exit 1; fi
exec ssh $O -t -p $BUILD_PORT "$H" "$cmd"
