# webview.sh install <apk> <sha1> | 74 | status: which WebView Android 10 side use. version 74 stay in /data/compat10/webview74
B=/system/xbin/busybox; D=/data/compat10/system/webview; K=/data/compat10/webview74
case $1 in
install) $B sha1sum $2 | grep -q $3 || { echo "WRONG FILE"; exit 1; }
 sh /data/local/tmp/test_zygote.sh stop | head -1; [ -f $K/webview.apk ] || { mkdir -p $K; cp $D/webview.apk $K/webview.apk; }
 cp $2 $D/webview.apk.new && mv $D/webview.apk.new $D/webview.apk && chmod 644 $D/webview.apk && rm $2; $B sync; echo INSTALL_OK;;
74) sh /data/local/tmp/test_zygote.sh stop | head -1; cp $K/webview.apk $D/webview.apk; chmod 644 $D/webview.apk; echo BACK_TO_74;;
esac
$B sha1sum $D/webview.apk $K/webview.apk
