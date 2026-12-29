#!/bin/bash
# install new sources if uploaded, rebuild our modules and liblog, pack ~/gl.tgz again
rm -f ~/gl.tgz
[ -f ~/compat10_src.tgz ] && bash ~/install_src.sh
bash ~/b.sh liblog compat10_gltest compat10_kk_lib{cutils,utils,ui,gui,gui_ext,ged,corkscrew} > ~/rebuild_gl.log 2>&1
grep -aE " error: |####" ~/rebuild_gl.log
grep -aq "build completed successfully" ~/rebuild_gl.log || { echo REBUILD_FAILED; exit 1; }
bash ~/pack_gl.sh | tail -2
