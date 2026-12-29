# vid_test.sh <file> [seconds]: play www/<file> in Kiwi, show what codec, converter and page report
cd "$(dirname "${BASH_SOURCE[0]}")/.."; N=vid_${1%%.*}
bash tools/kiwi_open.sh $N "http://127.0.0.1:8099/video.html?$1" ${2:-18} >/dev/null
T=$(grep -a "Start proc com.kiwibrowser.browser for" results/log_$N.txt | tail -1 | cut -c7-18)
awk -v t="$T" '$2>=t' results/log_$N.txt | grep -aE "ACodec|KkOMX|kkguiext|cr_MediaCodec|MediaCodec:|VIDEO |libc .*Fatal|BOOM|mtk_cmdq|avc: |OMXNode|DpIsp|DpBlit|MDP" | grep -avE "profile query|^.{30,40}D MtkOmx" | cut -c7-240 | head -${3:-60}
