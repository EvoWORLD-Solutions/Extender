# threads.sh <package> <samples>: CPU time of each thread, which core, what it wait for in kernel. read only
B=/system/xbin/busybox; P=$($B pidof $1 | $B cut -d' ' -f1); D=/data/local/tmp/thr; rm -rf $D; mkdir $D
snap() { for t in /proc/$P/task/*; do $B sed 's/.*(\(.*\)) /\1|/' $t/stat | $B tr ' ' '_' | $B awk -F'[|]' -v t=${t##*/} '{split($2,a,"_"); print t, $1, a[12]+a[13], a[37]}' ; done 2>/dev/null; }
snap > $D/a; $B date +%s.%N > $D/ta; T=$($B awk '{print $1":"$2}' $D/a | $B grep -E "RenderThread|InProcGp|Compositor|compat10|InProcRe" | $B cut -d: -f1); T="$P $T"
n=$2; while [ $n -gt 0 ]; do for t in $T; do read s < /proc/$P/task/$t/wchan; read x < /proc/$P/task/$t/stat; echo "$t $s $(echo "$x" | $B awk '{print $(NF-13)}')"; done >> $D/w; cat /sys/devices/system/cpu/cpu[0-7]/cpufreq/scaling_cur_freq 2>/dev/null | $B tr '\n' ' ' >> $D/f; cat /sys/devices/system/cpu/online >> $D/f; $B usleep 60000; n=$((n-1)); done
snap > $D/b
$B awk 'NR==FNR{a[$1]=$3;next} {d=$3-a[$1]; if(d>3) print d*10" ms CPU", $1, $2}' $D/a $D/b | $B sort -rn | $B head -14
echo "-- waits (samples)"; for t in $($B echo $T | $B tr ' ' '\n' | $B sort -u); do echo "$t $($B cat /proc/$P/task/$t/comm): $($B awk -v t=$t '$1==t{print $2}' $D/w | $B sort | $B uniq -c | $B sort -rn | $B head -5 | $B tr '\n' ' ')"; done
echo "-- core speeds"; $B sort $D/f | $B uniq -c | $B sort -rn | $B head -5
