#!/bin/bash
# build helper: ~/b.sh <targets>
export PATH="$HOME/bin:$PATH" USE_CCACHE=1 CCACHE_EXEC=/usr/bin/ccache CCACHE_DIR="$HOME/.ccache"
cd "$HOME/aosp10" || exit 1
source build/envsetup.sh
lunch aosp_arm-eng || exit 1
m "$@"
