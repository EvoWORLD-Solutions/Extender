# appload.sh <package> <seconds>: every second: frames on screen, CPU of busiest app threads and main system process (% of one core)
B=/system/xbin/busybox; D=/data/local/tmp/appload; rm -rf $D; mkdir $D; E=$(($(date +%s)+$2))
flips() { service call SurfaceFlinger 1013 | $B sed 's/.*(\(........\) .*/\1/;s/.*(//' | $B cut -c1-8; }
snap() { cat /proc/uptime | $B cut -d' ' -f1
  for p in $($B pidof $1) $($B pidof mediaserver surfaceflinger system_server compat10_mediaserver); do for t in /proc/$p/task/*/stat; do $B cat $t; done; done 2>/dev/null | $B sed 's/^\([0-9]*\) (\(.*\)) /\1 \2|/;s/ /_/g' | $B awk -F'|' '{n=split($2,a,"_"); print $1, a[12]+a[13]}'; }
F0=$((0x$(flips))); snap $1 > $D/a
while [ $(date +%s) -lt $E ]; do sleep 1
  F1=$((0x$(flips))); snap $1 > $D/b
  echo "$(date +%T) $($B awk -v f=$((F1-F0)) 'NR==FNR{if(FNR==1)t0=$1;else a[$1]=$2;next} FNR==1{dt=$1-t0;printf "fps=%.0f ",f/dt;next} {d=$2-a[$1]; tot+=d; if(d/dt>8) printf "%s=%d ",$1,d/dt} END{printf "sum=%d",tot/dt}' $D/a $D/b) cores=$(cat /sys/devices/system/cpu/online) mhz=$(($(cat /sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq 2>/dev/null || echo 0)/1000))"
  F0=$F1; $B mv $D/b $D/a
done
rm -r $D; echo APPLOAD_END
