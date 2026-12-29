#!/system/bin/sh
# test_keys.sh: after "am start -n com.compat10.hello/.MainActivity -e keystore 1" (it make key "kept"): kill key service, check it
# come back, and only owner see the key. exist = call 5 (1 = there, 7 = not found, 6 = refused)
BB=/system/xbin/busybox; L=/data/compat10/data/compat10_boot
U=$($BB stat -c %u /data/data/com.compat10.hello); O=10999
am force-stop com.compat10.hello
P=$($BB cat $L/keystore.pid); kill -9 $P; $BB sleep 5
N=$($BB cat $L/keystore.pid); echo "service pid $P killed, now $N"; service check compat10.keystore
echo "owner $U asks:";            su $U -c "service call compat10.keystore 5 s16 USRPKEY_kept i32 -1"
echo "other app asks its own:";   su $O -c "service call compat10.keystore 5 s16 USRPKEY_kept i32 -1"
echo "other app asks for $U:";    su $O -c "service call compat10.keystore 5 s16 USRPKEY_kept i32 $U"
echo "other app tries to delete:"; su $O -c "service call compat10.keystore 4 s16 USRPKEY_kept i32 $U"
echo "other app tries clear_uid:"; su $O -c "service call compat10.keystore 16 i32 $U i32 0"
echo "owner again:";              su $U -c "service call compat10.keystore 5 s16 USRPKEY_kept i32 -1"
echo "files:"; ls -lR /data/compat10/data/misc/keystore
echo "KitKat's own (test = call 1):"; $BB pidof keystore; su 1000 -c "service call android.security.keystore 1"
