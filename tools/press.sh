# press.sh <name> <x> <y> [seconds] [log filter] [lines]: press button of page open in Kiwi, screenshot + log lines
# never tap when Kiwi is not in front
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1
adb shell "dumpsys window" | grep mCurrentFocus | grep -q "${APP:-com.kiwibrowser.browser}" || { echo "STOP: $(adb shell dumpsys window | grep mCurrentFocus) - not tapping"; exit 1; }
adb shell "su -c 'logcat -c'"; bash tools/shot.sh $1 "input tap $2 $3; sleep ${4:-2}"
adb shell "su -c 'logcat -d -v time'" | tr -d '\r' > results/$1.txt
grep -aiE "${5:-compat10|FATAL|Exception|chromium.*ERROR}" results/$1.txt | grep -avE "AudioMTKPolicy|ADB_SERV|listAudioPorts|updateAudioPort" | cut -c1-220 | tail -${6:-25}
