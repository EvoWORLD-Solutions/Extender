#!/bin/bash
# VPS setup, one time. print every command before run. download no Android source
set -euo pipefail
LV=/dev/ubuntu-vg/ubuntu-lv
echo "Type your sudo password when asked."
sudo -v
SIZE=$(sudo lvs --noheadings --nosuffix --units g -o lv_size $LV | tr -d ' ' | cut -d. -f1)
set -x
# 1. root partition 100 GB -> 220 GB (34 GB stay unassigned). skipped if done already
if [ "$SIZE" -lt 200 ]; then sudo lvextend -r -L 220G $LV; fi
# 2. Android 10 build packages
sudo apt-get update
sudo DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=l apt-get install -y --no-install-recommends \
  git gnupg flex bison build-essential zip unzip curl rsync bc zlib1g-dev gcc-multilib g++-multilib \
  libc6-dev-i386 lib32ncurses-dev lib32z1-dev libncurses5 libtinfo5 x11proto-core-dev libx11-dev \
  libgl1-mesa-dev libxml2-utils xsltproc fontconfig python2 ccache tmux
sudo apt-get clean
# 3. home directory only, no sudo
mkdir -p ~/bin ~/aosp10
ln -sfn /usr/bin/python2 ~/bin/python
curl -fsSL https://storage.googleapis.com/git-repo-downloads/repo -o ~/bin/repo
chmod +x ~/bin/repo ~/b.sh
ccache -M 20G
git config --global user.name >/dev/null || git config --global user.name builder
git config --global user.email >/dev/null || git config --global user.email builder@localhost
git config --global color.ui false
# 4. check
df -h /
~/bin/python --version
PATH=~/bin:$PATH repo --version | head -3 || true
ccache -s | head -12
set +x
echo SETUP_DONE
