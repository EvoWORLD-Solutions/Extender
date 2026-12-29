# vidload.sh <s>: CPU (percent of one core) and memory of Kiwi and KitKat media server over <s> seconds
B=busybox; P="$(ps | $B grep -E 'kiwibrowser|/system/bin/mediaserver|surfaceflinger' | $B awk '{print $2}')"
t() { $B awk '{print $14+$15}' /proc/$1/stat 2>/dev/null; }
for p in $P; do eval a$p=$(t $p); done; $B sleep $1
for p in $P; do eval a=\$a$p; b=$(t $p); [ -n "$b" ] || continue
 echo "$(cat /proc/$p/cmdline | $B tr '\000' ' ' | $B cut -c1-50) pid $p cpu $(( (b-a)/$1 ))% rss $($B awk '/VmRSS/{print int($2/1024)}' /proc/$p/status) MB fds $(ls /proc/$p/fd | $B wc -l) threads $(ls /proc/$p/task | $B wc -l)"; done
$B awk '/MemFree|^Cached/{printf "%s %d MB  ",$1,$2/1024}' /proc/meminfo; echo; cat /proc/gpufreq/gpufreq_var_dump 2>/dev/null | $B head -2
