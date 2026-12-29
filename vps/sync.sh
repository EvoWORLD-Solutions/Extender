#!/bin/bash
# Android 10 source sync, trimmed by trim.xml. start_sync.sh run it in tmux. safe to run again, it resume
export PATH="$HOME/bin:$PATH"
cd "$HOME/aosp10" || exit 1
free_gb() { df --output=avail -BG / | tail -1 | tr -dc 0-9; }
echo "START $(date) free=$(free_gb)G"
[ "$(free_gb)" -ge 100 ] || { echo "SYNC_FAILED: less than 100 GB free"; exit 1; }
set -x
repo init -u https://android.googlesource.com/platform/manifest -b android-10.0.0_r47 --depth=1 \
  -g default,-darwin --no-clone-bundle </dev/null || { echo "SYNC_FAILED: init"; exit 1; }
mkdir -p .repo/local_manifests && cp "$HOME/trim.xml" .repo/local_manifests/trim.xml
set +x
echo "projects: $(repo list | wc -l) (expected 684)"
ok=0
for try in 1 2 3; do
  echo "== sync try $try $(date)"
  repo sync -c -j8 --no-tags --no-clone-bundle && { ok=1; break; }
  sleep 60
done
echo "END $(date) free=$(free_gb)G"
du -sh "$HOME/aosp10" "$HOME/aosp10/.repo"
df -h /
[ $ok = 1 ] && echo SYNC_DONE || echo SYNC_FAILED
