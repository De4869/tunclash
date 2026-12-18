#!/system/bin/sh
# Magisk/KernelSU module late-start hook. Mirror the App's boot script: wait for
# Android Netd to install a real default route, then retry a bounded number of times.
MODDIR="${0%/*}"
sleep 20
if [ -f /data/adb/mihomo_tproxy/auto_start ]; then
  n=0
  while [ $n -lt 30 ]; do
    if ip rule show 2>/dev/null | grep -Eq '^(31000|22000):.*lookup'; then break; fi
    sleep 3
    n=$((n+1))
  done
  n=0
  while [ $n -lt 3 ]; do
    sh /data/adb/mihomo_tproxy/ctl.sh start
    sleep 2
    if sh /data/adb/mihomo_tproxy/ctl.sh status 2>/dev/null | grep -q running; then exit 0; fi
    sleep $((5 * (n + 1)))
    n=$((n+1))
  done
  exit 1
fi
