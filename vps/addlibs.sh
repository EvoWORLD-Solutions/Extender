#!/bin/bash
# addlibs.sh <lib...>: build system library, pack it with missing dependencies as ~/addlibs.tgz
bash ~/b.sh "$@" 2>&1 | grep -E "FAILED|error|####" ; cd ~/aosp10/out/target/product/generic
R=~/aosp10/prebuilts/gcc/linux-x86/arm/arm-linux-androideabi-4.9/bin/arm-linux-androideabi-readelf
todo="$*"; : > /tmp/compat10_add
while [ -n "$todo" ]; do n=""; for l in $todo; do l=${l%.so}.so; grep -qx "system/lib/$l" /tmp/compat10_add && continue
  if [ ! -f system/lib/$l ]; then [ -e ~/pack/apex/com.android.runtime/lib/$l -o -e ~/pack/apex/com.android.runtime/lib/bionic/$l ] || echo "MISSING $l"; continue; fi
  echo "system/lib/$l" >> /tmp/compat10_add; n="$n $($R -d system/lib/$l | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p' | tr '\n' ' ')"; done; todo="$n"; done
cat /tmp/compat10_add; tar czf ~/addlibs.tgz --owner=0 --group=0 -T /tmp/compat10_add; rm /tmp/compat10_add; ls -l ~/addlibs.tgz; echo ADDLIBS_DONE
