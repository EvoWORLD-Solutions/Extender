# chromium_flags.sh: flags for Chromium browser inside the tree (read on any build type, one file for Chrome, Kiwi...)
# go direct to PowerVR driver, no ANGLE. ANGLE give only ES 2 here (no WebGL 2) and it was slower
# measured: results/kiwi_bench.txt. page drawing on GPU (--force-gpu-rasterization) was slower on WebGL page
D=/data/compat10/data/local
mkdir -p $D; chmod 755 $D
echo "_ --use-gl=egl --use-cmd-decoder=validating" > $D/chrome-command-line
chmod 644 $D/chrome-command-line; cat $D/chrome-command-line
