# kiwi_bench.sh <label> [Chromium flags]: frame rate and GPU load of Kiwi on three pages, fresh start each
B=/system/xbin/busybox; D=/data/local/tmp; L=$1; shift
sh $D/kiwi_gpu.sh flags "$@" >/dev/null
one() { # name url scroll
  am force-stop com.kiwibrowser.browser; sleep 1
  am start -a android.intent.action.VIEW -d "$2" -n com.kiwibrowser.browser/com.google.android.apps.chrome.Main >/dev/null 2>&1
  sleep 16; W=$(dumpsys SurfaceFlinger --list | $B grep SurfaceView | $B tail -1)
  sh $D/gpuload.sh 6 > $D/load.txt & 
  for i in 1 2 3; do
    dumpsys SurfaceFlinger --latency-clear "$W" >/dev/null
    if [ -n "$3" ]; then if [ $i = 2 ]; then input swipe 540 600 540 1600 1500; else input swipe 540 1500 540 500 1500; fi; else sleep 2; fi
    dumpsys SurfaceFlinger --latency "$W" | $B awk 'NR>1&&$2>0&&$2<9e18{t=$2/1e6;if(l){n++;d=t-l;s+=d;if(d>m)m=d}l=t}END{if(n)printf "%.0f fps (max %.0f ms)  ",1000*n/s,m;else printf "no frames  "}'
  done > $D/fps.txt
  wait; echo "$L | $1 | $($B cat $D/fps.txt)| GPU $($B awk -F'[/@]' '{a+=$1;f+=$4}END{printf "%.0f%% at %.0f MHz",a/NR,f/NR}' $D/load.txt) | $($B grep Firmware /sys/kernel/debug/pvr/status)"
}
one wasm https://wasm.joway.io/
one webgl http://127.0.0.1:8099/gputest.html
one wiki https://en.m.wikipedia.org/wiki/KitKat scroll
