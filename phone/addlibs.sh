#!/system/bin/sh
# add extra Android 10 library to /data/compat10
cd /data/compat10 && busybox tar -xzf /data/local/tmp/addlibs.tgz && rm /data/local/tmp/addlibs.tgz && ls /data/compat10/system/lib && echo ADD_OK
