#!/bin/bash
# apply patch 0001 (once) and run "m nothing": parse whole tree, compile no Android code
P="$HOME/0001-generic-cortex-a15-and-32-bit-binder.patch"
cd "$HOME/aosp10/build/make" || exit 1
if git apply --reverse --check "$P" 2>/dev/null; then echo "patch already applied"
else git apply --check "$P" && git apply "$P" && echo "patch applied" || { echo "CHECK_FAILED: patch"; exit 1; }; fi
git diff
echo "CHECK_START $(date)"
bash "$HOME/b.sh" nothing; rc=$?
echo "CHECK_END $(date) exit=$rc"
cd "$HOME/aosp10"
echo "-- settings"; grep -E '"(Binder32bit|FlattenApex|DeviceCpuVariant|DeviceArchVariant|DeviceArch|Platform_version_name|Platform_security_patch)"' out/soong/soong.variables
echo "-- binder flag in ninja"; grep -c 'BINDER_IPC_32BIT=1' out/soong/build.ninja
du -sh out; df -h / | tail -1
[ $rc = 0 ] && echo CHECK_OK || echo CHECK_FAILED
