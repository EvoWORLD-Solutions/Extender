# kiwi_gpu.sh serve | stop | flags [Chromium flags]: local test page server, and flags for next Kiwi start (none = off)
B=/system/xbin/busybox; D=/data/local/tmp; F=/data/compat10/data/local/chrome-command-line
case $1 in
  serve) $B httpd -p 127.0.0.1:8099 -h $D/www; $B pgrep -f "httpd -p 127.0.0.1:8099" > $D/httpd.pid; cat $D/httpd.pid;;
  stop) kill $(cat $D/httpd.pid); rm $D/httpd.pid;;
  flags) shift; if [ -n "$1" ]; then echo "_ $*" > $F; chmod 644 $F; cat $F; else rm -f $F; echo "no flags"; fi;;
esac
