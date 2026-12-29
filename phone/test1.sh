#!/system/bin/sh
# linker, C library, toybox, shell. stop at first failure
E=/data/local/tmp/enter.sh
t() { n="$1"; shift; echo "--- $n"; busybox timeout 30 sh $E "$@"; rc=$?; echo "rc=$rc"; [ $rc = 0 ] || { echo "TEST1_FAILED at: $n"; dmesg | grep -iE 'avc|segv|signal' | tail -8; logcat -d -t 300 | grep -iE ' F/|E/|linker|avc' | tail -15; exit 1; }; }
t "linker alone" /system/bin/linker --help
t "toybox uname" /system/bin/toybox uname -a
t "shell" /system/bin/sh -c 'echo shell ok; id; getprop ro.build.version.release; ls /apex'
echo "mounts left:"; grep -c compat10 /proc/mounts
echo TEST1_OK
