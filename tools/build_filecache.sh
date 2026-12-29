#!/bin/bash
# build_filecache.sh: build src/compat10/filecache on VPS -> phone/filecache.ko (real) and phone/filecache_dry.ko (only compare)
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
cd "$(dirname "$0")/.." || exit 1
export SSH_AUTH_SOCK=~/.ssh/compat10-agent.sock
ssh -o BatchMode=yes -p $BUILD_PORT $BUILD_HOST 'set -e; mkdir -p ~/filecache; cd ~/filecache; cat > filecache.c
G="python3 $(ls ~/aosp10/prebuilts/gcc/linux-x86/arm/arm-linux-androideabi-4.9/bin/arm-linux-androideabi-gcc)"
F="-std=gnu11 -O2 -Wall -Wextra -Wno-unused-parameter -marm -march=armv7-a -mabi=aapcs-linux -msoft-float -mlong-calls -ffreestanding -fno-pic -fno-pie -fno-common -fno-strict-aliasing -fno-stack-protector -fno-unwind-tables -fno-asynchronous-unwind-tables -fno-exceptions"
$G $F -c filecache.c -o filecache.ko; $G $F -DDRY -c filecache.c -o filecache_dry.ko; tar c filecache.ko filecache_dry.ko' < src/compat10/filecache/filecache.c | tar x -C phone && ls -l phone/filecache*.ko && echo FILECACHE_BUILT
