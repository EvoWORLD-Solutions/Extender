#!/bin/bash
# get.sh <remote path from home> <local dest>: download one file from VPS. run login.sh once before
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
export SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"
H=$BUILD_HOST; O="-o BatchMode=yes -o ServerAliveInterval=30"
exec scp $O -P $BUILD_PORT "$H:$1" "$2"
