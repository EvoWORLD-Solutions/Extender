#!/bin/bash
# install current trim.xml, download only projects named as arguments, then start the check
export PATH="$HOME/bin:$PATH"
cd "$HOME/aosp10" || exit 1
cp "$HOME/trim.xml" .repo/local_manifests/trim.xml
repo sync -c -j2 --no-tags --no-clone-bundle "$@" || { echo "RESTORE_FAILED"; exit 1; }
for p in "$@"; do du -sh "$p"; done
exec bash "$HOME/start_check.sh"
