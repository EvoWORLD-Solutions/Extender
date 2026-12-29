# kiwi_scroll.sh <label> [flags]: scroll Wikipedia in Kiwi 6 times. pause over 200 ms = no movement, not counted as frame
B=/system/xbin/busybox; D=/data/local/tmp; L=$1; shift; sh $D/kiwi_gpu.sh flags "$@" >/dev/null
am force-stop com.kiwibrowser.browser; sleep 1
am start -a android.intent.action.VIEW -d https://en.m.wikipedia.org/wiki/KitKat -n com.kiwibrowser.browser/com.google.android.apps.chrome.Main >/dev/null 2>&1
sleep 18; W=$(dumpsys SurfaceFlinger --list | $B grep SurfaceView | $B tail -1)
for i in 1 2 3 4 5 6; do
  dumpsys SurfaceFlinger --latency-clear "$W" >/dev/null; input swipe 540 1500 540 700 1200
  dumpsys SurfaceFlinger --latency "$W" | $B awk 'NR>1&&$2>0&&$2<9e18{t=$2/1e6;if(l&&t-l<200)print t-l;l=t}'
done | $B awk -v l="$L" '{n++;s+=$1;if($1>25)j++;if($1>m)m=$1}END{printf "%s | wiki scroll | %d frames, %.1f fps, %d late (> 25 ms), longest %.0f ms\n",l,n,1000*n/s,j,m}'
