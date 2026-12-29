#!/bin/bash
# put our modules (src/compat10) into Android tree. compare content: changed file get time of now, so build never skip
# it (PC time can be older than last build output. file edited while build ran was skipped once, 2026-12-21)
T=$(mktemp -d); mkdir -p ~/aosp10/vendor/compat10 && tar xzf ~/compat10_src.tgz -C $T && rsync -rc --delete --out-format='changed %n' $T/compat10/ ~/aosp10/vendor/compat10/ && rm -r $T ~/compat10_src.tgz && find ~/aosp10/vendor/compat10 -type f
