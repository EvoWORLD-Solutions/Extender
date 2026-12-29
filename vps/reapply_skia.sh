#!/bin/bash
# reset and apply again our changes to Skia and hwui program cache (after reapply_zygote.sh)
cd ~/aosp10 && git -C external/skia checkout -q -- src && git -C frameworks/base checkout -q -- libs/hwui/renderthread/RenderThread.cpp libs/hwui/utils/GLUtils.cpp && python3 ~/patch_skia.py || exit 1
git -C external/skia diff > ~/0001-skia-framebuffer-fetch-name.patch; git -C frameworks/base diff -- libs/hwui/renderthread libs/hwui/utils > ~/0002-hwui-new-program-cache.patch
