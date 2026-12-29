# webopen.sh <name> <url> <seconds> [flags]: open page in test app. log and screenshot in /data/local/tmp/w_<name>.*
B=/system/xbin/busybox; N=$1; U=$2; S=$3; shift 3; CL=/data/compat10/data/local/tmp/webview-command-line; L=/data/local/tmp/w_$N.txt
if [ -n "$*" ]; then echo "webview $*" > $CL; chmod 644 $CL; else rm -f $CL; fi
am force-stop com.compat10.hello; sleep 1; logcat -c; rm -f $L; logcat -v threadtime -f $L >/dev/null 2>&1 & J=$!
am start -n com.compat10.hello/.WebActivity -d "$U" >/dev/null; sleep $S
screencap -p /data/local/tmp/w_$N.png; chmod 644 /data/local/tmp/w_$N.png $L; kill $J
echo "== $N $*"; $B grep -E "web text:|console: gpu|web: error|web: finished|signal [0-9]|has died" $L | $B cut -c34-400
