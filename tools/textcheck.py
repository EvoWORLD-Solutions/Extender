"""textcheck.py name[:flags] ...: open small text page with GPU drawing forced on and the flags, count dark pixels in text lines"""
import subprocess,sys,tempfile,os
from PIL import Image
sh=lambda c:subprocess.run(['adb','shell',f"su -c '{c}'"],capture_output=True,text=True).stdout
base='--ignore-gpu-blacklist --force-gpu-rasterization --enable-gpu-rasterization'
url='data:text/html,%3Cbody%20style=%22font:60px%20sans-serif;margin:0%22%3EHamburg%3Cbr%3Efonts%3Cbr%3E%3Cb%3Ebold%3C/b%3E'
for a in sys.argv[1:]:
    n,_,f=a.partition(':'); flags='' if n=='blockon' else base+' '+f
    sh(f'cd /data/local/tmp; sh webopen.sh t_{n} "{url}" 4 {flags}')
    t=os.path.join(tempfile.gettempdir(),'t.png'); subprocess.run(['adb','pull',f'/data/local/tmp/w_t_{n}.png',t],capture_output=True)
    im=Image.open(t).convert('L'); im=im.crop((0,480,1080,1900)); dark=sum(im.histogram()[:100])
    im.resize((270,355)).save(f'results/t_{n}.png')
    print(f'{n:28} dark pixels {dark:7}  {sh("grep Firmware /sys/kernel/debug/pvr/status").strip()}',flush=True)
