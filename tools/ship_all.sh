# ship_all.sh: put start scripts (phone/) on phone, then build all and update phone (ship.sh)
cd "$(dirname "${BASH_SOURCE[0]}")/.."; export MSYS_NO_PATHCONV=1
adb shell "su -c 'for p in com.kiwibrowser.browser com.compat10.hello com.whatsapp com.facebook.lite com.instagram.android; do am force-stop \$p; done; sh /data/local/tmp/test_zygote.sh stop'" | head -3
adb shell mkdir -p /data/local/tmp/boot_new
for f in enter.sh test_zygote.sh boot.sh keystore.sh media.sh compile.sh install_boot.sh compat10_propgen; do adb push phone/$f /data/local/tmp/boot_new/ >/dev/null || exit 1; done
adb shell "su -c 'sh /data/local/tmp/boot_new/install_boot.sh /data/local/tmp/boot_new'" | tr -d '\r' | grep -q INSTALL_BOOT_OK && echo SCRIPTS_OK || { echo SCRIPTS_FAILED; exit 1; }
bash tools/ship.sh
