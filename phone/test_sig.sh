# test_sig.sh (as root, KitKat side): check APK signature with new router code, without install. system is not changed
D=/data/local/tmp/sig; export CLASSPATH=$D/router.apk
B=/data/data/com.compat10.config/files/bundle
run() { app_process /system/bin com.compat10.router.ApkSignatureV2 "$@"; }
run $B/part0.apk > $D/o1 2>&1 &
run $B/part1.apk $B/part2.apk $B/part3.apk $B/part4.apk $B/part5.apk > $D/o2 2>&1 &
run $D/bad_content.apk $D/bad_signed.apk $D/bad_sig.apk > $D/o3 2>&1 &
wait; cat $D/o1 $D/o2 $D/o3; echo SIG_TEST_DONE
