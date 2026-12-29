# scroll_fps.sh <window name part>: scroll front window by itself, read frame time from SurfaceFlinger
B=/system/xbin/busybox; W=$(dumpsys SurfaceFlinger --list | $B grep "$1" | $B tail -1); echo "window: $W"
P=$($B pidof com.compat10.hello); c() { $B awk '{print $14+$15}' /proc/$P/stat; }
for i in 1 2 3 4; do
  dumpsys SurfaceFlinger --latency-clear "$W" >/dev/null; a=$(c)
  if [ $((i%2)) = 1 ]; then input swipe 540 1400 540 400 1500; else input swipe 540 500 540 1500 1500; fi
  b=$(c); dumpsys SurfaceFlinger --latency "$W" | $B awk -v cpu=$((b-a)) 'NR==1{p=$1/1e6} NR>1&&$2>0&&$2<9e18{t=$2/1e6; if(l){d=t-l; n++; s+=d; if(d>m)m=d; if(d>25)j++} l=t} END{if(n)printf "frames %d, %.1f fps, longest %.1f ms, over 25 ms: %d, app CPU %d ticks (refresh %.2f ms)\n",n+1,1000*n/s,m,j,cpu,p; else print "no frames"}'
done
