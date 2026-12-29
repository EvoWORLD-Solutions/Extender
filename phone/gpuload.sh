# gpuload.sh <seconds>: read GPU load, block, idle (%) and speed (kHz) 5 times a second. change nothing
P=/sys/module/pvrsrvkm/parameters; n=$(($1*5))
while [ $n -gt 0 ]; do read a < $P/gpu_loading; read b < $P/gpu_block; read c < $P/gpu_idle; read f < $P/gpu_freq; echo "$a/$b/$c@$(($f/1000))"; /system/xbin/busybox usleep 200000; n=$((n-1)); done
