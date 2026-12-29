#!/bin/bash
# start sync.sh in detached tmux (once) and show its log. Ctrl-C stop only the viewing
if tmux has-session -t sync 2>/dev/null; then echo "sync already running"
else tmux new-session -d -s sync "bash ~/sync.sh 2>&1 | tee -a ~/sync.log"; sleep 1; fi
tail -n 40 -F ~/sync.log
