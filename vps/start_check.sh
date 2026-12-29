#!/bin/bash
# run check.sh in tmux and show its log. Ctrl-C stop only the viewing
tmux has-session -t check 2>/dev/null || { : > ~/check.log; tmux new-session -d -s check "bash ~/check.sh 2>&1 | tee ~/check.log"; sleep 1; }
tail -n 100 -F ~/check.log
