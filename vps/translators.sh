#!/bin/bash
# make call number tables, apply all translator patches to both projects
K=~/kk; D=~/base_unpacked; rm -rf $D; mkdir $D && tar xzf ~/base_src.tgz -C $D || exit 1
python3 $K/kktables.py $K/transactions_mtk_kk.tsv --java clipboard=android.content.IClipboard power=android.os.IPowerManager:-reboot,shutdown,crash alarm=android.app.IAlarmManager vibrator=android.os.IVibratorService audio=android.media.IAudioService content=android.content.IContentService user=android.os.IUserManager appops=com.android.internal.app.IAppOpsService connectivity=android.net.IConnectivityManager:-getAllNetworkState,establishVpn,getVpnConfig,startLegacyVpn,getLegacyVpnInfo bluetooth_manager=android.bluetooth.IBluetoothManager bt=android.bluetooth.IBluetooth bt_headset=android.bluetooth.IBluetoothHeadset bt_a2dp=android.bluetooth.IBluetoothA2dp nfc=android.nfc.INfcAdapter nfc_tag=android.nfc.INfcTag nfc_ce=android.nfc.INfcCardEmulation wifi=android.net.wifi.IWifiManager:-addOrUpdateNetwork,getWifiApConfiguration,getWifiServiceMessenger > $D/core/java/com/android/internal/compat10/KkTables.java || exit 1
tar czf ~/base_src.tgz -C $D core native
bash ~/reapply_native.sh || exit 1
bash ~/reapply_zygote.sh || exit 1
bash ~/reapply_keystore.sh || exit 1
bash ~/reapply_skia.sh || exit 1
bash ~/reapply_art.sh || exit 1
echo TRANSLATORS_OK
