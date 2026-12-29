#!/bin/bash
# update_fw.sh: send only changed files of Android 10 tree from VPS to phone. zygote must be stopped
. "$(dirname "${BASH_SOURCE[0]}")/../vps/server.conf" || exit 1  # BUILD_HOST and BUILD_PORT, see server.conf.example
export MSYS_NO_PATHCONV=1 SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"; V=$BUILD_HOST; T=$(cygpath -m "$(mktemp -d)")
# VPS name lookup fail sometimes for few seconds. repeat only when there was no connection (255)
ssh() { local i r; for i in 1 2 3 4 5 6; do command ssh "$@"; r=$?; [ $r = 255 ] || return $r; echo "no connection, trying again" >&2; sleep 5; done; return $r; }
scp() { local i r; for i in 1 2 3 4 5 6; do command scp "$@"; r=$?; [ $r = 0 ] && return 0; echo "copy failed, trying again" >&2; sleep 5; done; return $r; }
adb shell "su -c 'cd /data/compat10 && busybox find system apex -type f | busybox xargs busybox sha1sum'" | tr -d '\r' > $T/phone.sha1
[ $(wc -l < $T/phone.sha1) -gt 300 ] || { echo "no file list from the phone"; exit 1; }
scp -q -P $BUILD_PORT $T/phone.sha1 phone/compat10.prop phone/ld.config.txt phone/media_codecs.xml phone/media_profiles_V1_0.xml vps/pack_fw.sh vps/pack_delta.sh $V: && ssh -o BatchMode=yes -p $BUILD_PORT $V 'bash pack_delta.sh' | tee $T/delta.log
SUM=$(grep -oE "^[0-9a-f]{40}  .*delta.tgz" $T/delta.log | cut -c1-40); [ -n "$SUM" ] || exit 1
scp -q -P $BUILD_PORT $V:delta.tgz $T/ && adb push $T/delta.tgz /data/local/tmp/delta.tgz 2>&1 | tail -1
adb shell "su -c 'cd /data/compat10 && busybox sha1sum /data/local/tmp/delta.tgz | grep -q $SUM && busybox tar -xzf /data/local/tmp/delta.tgz && rm /data/local/tmp/delta.tgz && busybox find system apex -type d | busybox xargs chmod 755 && busybox find system/framework system/lib system/etc apex/*/javalib -type f | busybox xargs chmod 644 && busybox sync && echo UPDATE_OK'"
