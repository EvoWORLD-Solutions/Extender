# How to undo the router module
From soft to strong. Nothing here flash or erase anything.

1. **Phone is ok, only app is bad:** `adb shell "su -c 'sh /data/local/tmp/router.sh off'"`. Work at once, no restart
2. **Remove it for good:** untick "Compat10 router" in Xposed Installer, uninstall it, restart
3. **Boot loop, but adb over USB answer:** `adb wait-for-device shell "su -c 'sh /data/local/tmp/router.sh xposed-off'"`, then restart
4. **Boot loop, no adb:** start TWRP, Mount > tick Data, Advanced > Terminal, then type:
   - `rm /data/compat10/route.txt` (module does nothing then). Restart and see if this is enough
   - if not: `touch /data/data/de.robv.android.xposed.installer/conf/disabled` (Xposed is skipped completely), restart

Only our start at boot is bad: `touch /data/compat10/noboot` (TWRP is ok too), restart.

Xposed on again: `adb shell "su -c 'sh /data/local/tmp/router.sh xposed-on'"`, then restart.
