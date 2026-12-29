# burst.sh <n> [x0 x1 y0 y1]: n fast screenshots, given part of each (default: clip timer) in one sheet
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1; S=$(cygpath -m "$(mktemp -d)")
adb push phone/burst.sh /data/local/tmp/ >/dev/null
adb shell "su -c 'sh /data/local/tmp/burst.sh $1'" | tr -d '\r' | awk '{print $1,$2}' | tr '\n' ';'; echo
rm -rf $S/burst; adb pull /data/local/tmp/burst $S/burst | tail -1; adb shell "su -c 'rm -r /data/local/tmp/burst'"
python - $S ${2:-20} ${3:-560} ${4:-0} ${5:-60} <<P
import glob,sys
from PIL import Image
S=sys.argv[1]; x0,x1,y0,y1=map(int,sys.argv[2:]); w,h=x1-x0,y1-y0
ims=[Image.frombytes('RGBA',(1080,len(b)//4320),b).convert('RGB').crop((x0,y0,x1,y1)) for b in (open(p,'rb').read() for p in sorted(glob.glob(S+'/burst/*.raw')))]
W=Image.new('RGB',(w*2,h*((len(ims)+1)//2)))
for i,im in enumerate(ims): W.paste(im,((i%2)*w,(i//2)*h))
W.save(S+'/burst.png')
P
