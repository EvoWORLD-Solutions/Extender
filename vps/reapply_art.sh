#!/bin/bash
# reset class_linker.cc of art, apply patch_art.py again, save the patch
cd ~/aosp10 && (cd art && git checkout -q -- runtime/class_linker.cc) && python3 ~/patch_art.py || exit 1
mkdir -p ~/patches; (cd art && git diff) > ~/patches/art-0001-app-images.patch; wc -l ~/patches/art-0001*
