#!/bin/bash
# run build.sh in tmux and show its log. Ctrl-C stop only the viewing
if tmux has-session -t build 2>/dev/null; then echo "a build is already running"
else [ -f ~/build.log ] && mv ~/build.log ~/build.prev.log; : > ~/build.log
  tmux new-session -d -s build "bash ~/build.sh $* 2>&1 | tee ~/build.log"; sleep 1; fi
tail -n 100 -F ~/build.log
