#!/system/bin/sh
# compat10: start Android 10 zygote after boot, in background (/data/compat10/data/compat10_boot/boot.sh, phone/BOOT_PLAN.md)
# off: touch /data/compat10/noboot, or delete this file. SuperSU's install-recovery.sh run this, it must not wait for us
[ -f /data/compat10/noboot ] || /system/xbin/busybox setsid sh /data/compat10/data/compat10_boot/boot.sh </dev/null >/dev/null 2>&1 &
