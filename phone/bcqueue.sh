# bcqueue.sh <samples>: front of KitKat background broadcast queue, every 2-3 s (as root, read only)
T=/data/local/tmp/bcqueue.txt; B=busybox; i=0
while [ $i -lt ${1:-20} ]; do
  i=$((i+1)); dumpsys activity broadcasts > $T
  N=$(grep -c "Active Ordered Broadcast background" $T)
  L=$($B awk '/Active Ordered Broadcast background #0:/{p=1;next} /Historical|Active Broadcast/{p=0} p' $T | grep -E "Intent |receiverTime=|state=|curApp=" | $B head -4 | $B sed 's/^ *//' | $B tr '\n' ' ' | $B cut -c1-330)
  echo "$(date +%T) waiting=$N $L"; sleep 2
done
rm $T; echo BCQUEUE_END
