#!/bin/bash
# build.sh <targets>: run ~/b.sh with disk check, time and final status line
f=$(df --output=avail -BG / | tail -1 | tr -dc 0-9)
echo "BUILD_START $(date) free=${f}G targets: $*"
[ "$f" -ge 40 ] || { echo "BUILD_FAILED: less than 40 GB free"; exit 1; }
bash "$HOME/b.sh" "$@"; rc=$?
echo "BUILD_END $(date) exit=$rc"
du -sh "$HOME/aosp10/out" "$HOME/.ccache"; df -h / | tail -1
[ $rc = 0 ] && echo BUILD_OK || echo BUILD_FAILED
