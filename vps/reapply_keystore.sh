#!/bin/bash
# reset system/security/keystore, apply patch_keystore.py again, save the patch
cd ~/aosp10 && (cd system/security && git checkout -q -- keystore) && python3 ~/patch_keystore.py || exit 1
mkdir -p ~/patches; (cd system/security && git diff) > ~/patches/system_security-0001-software-keystore.patch; wc -l ~/patches/system_security*
