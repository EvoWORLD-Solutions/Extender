#!/bin/bash
# build only Java test programs, pack jar (and compiled form) as ~/tests.tgz
bash ~/install_src.sh >/dev/null; bash ~/build.sh compat10-tests > ~/build.log 2>&1; grep -E "error:|FAILED" -A5 ~/build.log | head -40; tail -1 ~/build.log
grep -q ^BUILD_OK ~/build.log || exit 1
cd ~/aosp10/out/target/product/generic && find system/framework -name 'compat10-tests*' | tee /dev/stderr | tar czf ~/tests.tgz --owner=0 --group=0 -T -
