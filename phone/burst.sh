# burst.sh <n>: n raw screenshots, fast as possible. keep only row 250..850 (1080 wide, 4 bytes a pixel)
D=/data/local/tmp/burst; mkdir -p $D; rm -f $D/*; i=0
while [ $i -lt $1 ]; do screencap $D/f; busybox dd if=$D/f of=$D/$(busybox printf %02d $i).raw bs=4320 skip=250 count=600 2>/dev/null; echo $i $(cat /proc/uptime); i=$((i+1)); done; rm $D/f; chmod 755 $D; chmod 644 $D/*
