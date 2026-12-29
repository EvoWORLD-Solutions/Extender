# shot.sh <name> [command to run on phone as root first]: screenshot to results/
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1
adb shell "su -c '${2:+$2; }screencap -p /data/local/tmp/s.png; chmod 644 /data/local/tmp/s.png'" | tr -d '\r'
adb pull /data/local/tmp/s.png results/$1.png >/dev/null 2>&1
