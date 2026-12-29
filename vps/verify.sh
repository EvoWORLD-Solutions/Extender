#!/bin/bash
# check built files: binder protocol constant, ARM attributes, missing NEEDED library
cd ~/aosp10; S=out/target/product/generic; B=$(ls -d prebuilts/clang/host/linux-x86/clang-r3*/bin | tail -1); G=prebuilts/gcc/linux-x86/arm/arm-linux-androideabi-4.9/bin/arm-linux-androideabi
echo "== ARM attributes"; for f in system/lib/libbinder.so system/bin/servicemanager system/apex/com.android.runtime.debug/lib/libart.so system/lib/libc.so; do echo "$f: $(file -b $S/$f | cut -c1-60)"; ${G}-readelf -A $S/$f | grep -E "CPU_name|CPU_arch:|FP_arch|SIMD|DIV_use|MPext" | tr -s '\n ' ' '; echo; done
echo "== libbinder: compare after BINDER_VERSION ioctl (0xc0046209)"
${G}-objdump -d --no-show-raw-insn $S/symbols/system/lib/libbinder.so > /tmp/compat10_lb.s; grep -n "25097\|49156" /tmp/compat10_lb.s | head; N=$(grep -n "25097" /tmp/compat10_lb.s | head -1 | cut -d: -f1); [ -n "$N" ] && sed -n "$((N-6)),$((N+30))p" /tmp/compat10_lb.s; rm -f /tmp/compat10_lb.s
echo "== servicemanager"
${G}-objdump -d --no-show-raw-insn $S/symbols/system/bin/servicemanager | grep -A22 "25097" | head -40
echo "== compile flags used"; grep -o 'BINDER_IPC_32BIT=1\|mcpu=[a-z0-9-]*' out/soong/build.ninja | sort | uniq -c
echo "== NEEDED not present"; ls $S/system/lib $S/system/lib/bootstrap $S/system/apex/*/lib $S/system/apex/*/lib/bionic > /tmp/compat10_libs; for f in $(find $S/system -type f \( -name '*.so' -o -perm -u+x \)); do ${G}-readelf -d $f 2>/dev/null | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p' | while read l; do grep -qx "$l" /tmp/compat10_libs || echo "$(basename $f) needs $l"; done; done | sort -u; rm -f /tmp/compat10_libs
echo "== tree"; find $S/system -maxdepth 3 | sed "s#$S/##" | sort | head -70; ls $S/system/apex/*/*
