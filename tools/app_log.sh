#!/bin/bash
# app_log.sh <package>: interesting lines of results/app_<package>.txt
F=results/app_$1.txt
PIDS=$(grep -aoE "Start proc $1[^ ]* .*pid=[0-9]+" $F | grep -oE "pid=[0-9]+" | cut -c5- | sort -u | tr '\n' '|')
grep -avE "ADB_SERVICES|avc: " $F | grep -aE "compat10|AndroidRuntime|DEBUG  |Zygote|^[^ ]+ [^ ]+ +(${PIDS}xx) " | tr -d '\r' | cut -c1-240
