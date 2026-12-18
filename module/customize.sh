#!/system/bin/sh
SKIPUNZIP=0
MOD_VER=$(sed -n 's/^version=//p' "$MODPATH/module.prop" 2>/dev/null | head -n 1 | tr -d '\r')
[ -z "$MOD_VER" ] && MOD_VER="v1.6.8"

ui_print "****************************************"
ui_print "  TunClash 内核 $MOD_VER"
ui_print "  mihomo 透明代理 · TUN 全局接管"
ui_print "****************************************"

DIR=/data/adb/mihomo_tproxy
# written by scripts/fetch-deps.sh, so the module never carries a stale number
CORE_VER=$(cat "$MODPATH/core.version" 2>/dev/null | tr -d '\r')
[ -z "$CORE_VER" ] && CORE_VER="1.19.35"

ver_lt() {
  # Returns 0 if semver $1 < $2 (handles optional leading 'v')
  a=$(printf '%s' "$1" | sed 's/^v//; s/[^0-9.].*//')
  b=$(printf '%s' "$2" | sed 's/^v//; s/[^0-9.].*//')
  [ -z "$a" ] && return 0
  [ -z "$b" ] && return 1
  a1=$(printf '%s' "$a" | cut -d. -f1); a2=$(printf '%s' "$a" | cut -d. -f2); a3=$(printf '%s' "$a" | cut -d. -f3)
  b1=$(printf '%s' "$b" | cut -d. -f1); b2=$(printf '%s' "$b" | cut -d. -f2); b3=$(printf '%s' "$b" | cut -d. -f3)
  a1=${a1:-0}; a2=${a2:-0}; a3=${a3:-0}; b1=${b1:-0}; b2=${b2:-0}; b3=${b3:-0}
  [ "$a1" -lt "$b1" ] && return 0; [ "$a1" -gt "$b1" ] && return 1
  [ "$a2" -lt "$b2" ] && return 0; [ "$a2" -gt "$b2" ] && return 1
  [ "$a3" -lt "$b3" ] && return 0
  return 1
}

mkdir -p $DIR/bin $DIR/geo $DIR/config $DIR/logs $DIR/run $DIR/data
INSTALLED_VER=$(cat $DIR/.version 2>/dev/null | tr -d '\r\n ')
if [ -x $DIR/bin/mihomo ] && [ -n "$INSTALLED_VER" ] && ! ver_lt "$INSTALLED_VER" "$CORE_VER"; then
  ui_print "- 保留已安装内核 $INSTALLED_VER"
else
  if [ -n "$INSTALLED_VER" ]; then
    ui_print "- 升级内置内核 $INSTALLED_VER -> $CORE_VER"
  else
    ui_print "- 安装内核 $CORE_VER"
  fi
  cp -f $MODPATH/bin/mihomo $DIR/bin/mihomo.new
  chmod 755 $DIR/bin/mihomo.new
  mv -f $DIR/bin/mihomo.new $DIR/bin/mihomo
  echo "$CORE_VER" > $DIR/.version
fi
ui_print "- 安装 geo 数据库"
cp -f $MODPATH/geo/geoip.metadb $DIR/data/geoip.metadb 2>/dev/null
cp -f $MODPATH/geo/geosite.dat $DIR/data/geosite.dat 2>/dev/null
ui_print "- 安装 WebUI 运行时"
cp -f $MODPATH/gen.sh $DIR/gen.sh
chmod 755 $DIR/gen.sh
[ -f $DIR/subs.list ] || : > $DIR/subs.list
cp -f $MODPATH/update_core.sh $DIR/update_core.sh
chmod 755 $DIR/update_core.sh
ui_print "- 安装控制脚本与切网守护"
cp -f $MODPATH/ctl.sh $DIR/ctl.sh
chmod 755 $DIR/ctl.sh
if [ ! -f $DIR/.version ]; then echo "$CORE_VER" > $DIR/.version; fi
ui_print "- 完成，重启后生效（支持 WebUI 或 TunClash App 控制）"
