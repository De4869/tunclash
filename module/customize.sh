#!/system/bin/sh
SKIPUNZIP=0
MOD_VER=$(sed -n 's/^version=//p' "$MODPATH/module.prop" 2>/dev/null | head -n 1 | tr -d '\r')
[ -z "$MOD_VER" ] && MOD_VER="v1.6.0"

ui_print "****************************************"
ui_print "  TunClash 内核 $MOD_VER"
ui_print "  mihomo 透明代理 · TUN 全局接管"
ui_print "****************************************"

DIR=/data/adb/mihomo_tproxy
# written by scripts/fetch-deps.sh, so the module never carries a stale number
CORE_VER=$(cat "$MODPATH/core.version" 2>/dev/null | tr -d '\r')
[ -z "$CORE_VER" ] && CORE_VER="1.19.32"

mkdir -p $DIR/bin $DIR/geo $DIR/config $DIR/logs $DIR/run $DIR/data
if [ -x $DIR/bin/mihomo ] && [ -f $DIR/.version ]; then
  ui_print "- 保留已安装内核 $(cat $DIR/.version)"
else
  ui_print "- 安装内核 $CORE_VER"
  cp -f $MODPATH/bin/mihomo $DIR/bin/mihomo
  chmod 755 $DIR/bin/mihomo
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
