#!/system/bin/sh
# Online core updater for standalone (WebUI / terminal) usage.
DIR=/data/adb/mihomo_tproxy
BIN=$DIR/bin/mihomo
PREV=$DIR/bin/mihomo.prev.gz
VERSION_PREV=$DIR/.version.prev
LOG=$DIR/logs/update.log
TMP=/data/local/tmp
RAW_API="https://api.github.com/repos/MetaCubeX/mihomo/releases/latest"
PROXY_API="https://gh-proxy.com/$RAW_API"

mkdir -p $DIR/logs $DIR/bin
: > $LOG
exec >> $LOG 2>&1

cleanup() {
  rm -f $TMP/core.gz $TMP/rel.json $BIN.new $BIN.restore
}
trap cleanup EXIT

rollback() {
  echo "new core failed to start; restoring backup"
  sh $DIR/ctl.sh stop >/dev/null 2>&1
  if [ ! -s "$PREV" ]; then
    echo "failed: no rollback backup"
    return 1
  fi
  rm -f $BIN.restore
  gzip -dc $PREV > $BIN.restore || return 1
  chmod 755 $BIN.restore
  mv -f $BIN.restore $BIN || return 1
  if [ -f "$VERSION_PREV" ]; then
    cp -f $VERSION_PREV $DIR/.version.restore && mv -f $DIR/.version.restore $DIR/.version || return 1
  fi
  sh $DIR/ctl.sh start || return 1
  sleep 2
  sh $DIR/ctl.sh status | grep -q running || return 1
  echo "rolled back to previous working core"
}

echo "checking latest release..."
USE_LOCAL_PROXY=0
if curl -fsS -m 20 -x http://127.0.0.1:7890 -o $TMP/rel.json "$RAW_API" && grep -q '"tag_name"' $TMP/rel.json; then
  USE_LOCAL_PROXY=1
elif curl -fsS -m 30 -o $TMP/rel.json "$PROXY_API" && grep -q '"tag_name"' $TMP/rel.json; then
  USE_LOCAL_PROXY=0
else
  echo "failed: api"
  exit 1
fi

TAG=$(sed -n 's/.*"tag_name": *"\([^"]*\)".*/\1/p' $TMP/rel.json | head -1)
URL=$(grep -o 'https://[^"]*mihomo-android-arm64-v8[^"]*\.gz' $TMP/rel.json | head -1)
if [ -z "$TAG" ] || [ -z "$URL" ]; then echo "failed: parse release"; exit 1; fi

CUR=$(cat $DIR/.version 2>/dev/null | tr -d '\r')
CUR=${CUR#v}
echo "latest: $TAG  installed: v$CUR"
if [ "${TAG#v}" = "$CUR" ]; then echo "already latest: $TAG"; exit 0; fi

echo "downloading $URL"
rm -f $TMP/core.gz
if [ "$USE_LOCAL_PROXY" = "1" ]; then
  curl -fL --max-time 900 -x http://127.0.0.1:7890 -o $TMP/core.gz "$URL" ||
    curl -fL --max-time 900 -o $TMP/core.gz "https://gh-proxy.com/$URL" || { echo "failed: download"; exit 1; }
else
  curl -fL --max-time 900 -o $TMP/core.gz "https://gh-proxy.com/$URL" || { echo "failed: download"; exit 1; }
fi

SIZE=$(wc -c < $TMP/core.gz 2>/dev/null)
echo "downloaded: $SIZE bytes"
if [ "${SIZE:-0}" -lt 5000000 ]; then echo "failed: file too small"; exit 1; fi

# Validate the complete candidate before touching the installed core.
rm -f $BIN.new
gzip -t $TMP/core.gz || { echo "failed: gzip"; exit 1; }
gzip -dc $TMP/core.gz > $BIN.new || { echo "failed: gunzip"; exit 1; }
chmod 755 $BIN.new
MAGIC=$(od -An -tx1 -N20 $BIN.new | tr -d ' \n')
case "$MAGIC" in
  7f454c46020101*) ;;
  *) echo "failed: not ELF64 little-endian"; exit 1 ;;
esac
# e_machine at bytes 18..19 must be EM_AARCH64 (b7 00).
case "$MAGIC" in
  *b700) ;;
  *) echo "failed: not arm64 ELF"; exit 1 ;;
esac
NEW_VERSION=$($BIN.new -v 2>/dev/null | sed -n 's/.*v\?\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\).*/\1/p' | head -1)
if [ -z "$NEW_VERSION" ]; then echo "failed: candidate version"; exit 1; fi
if [ "$NEW_VERSION" != "${TAG#v}" ]; then echo "failed: version mismatch ($NEW_VERSION != ${TAG#v})"; exit 1; fi

# One gzip rollback slot, matching the App's update transaction.
if [ -x "$BIN" ]; then
  rm -f $PREV.tmp
  gzip -c $BIN > $PREV.tmp && mv -f $PREV.tmp $PREV || { echo "failed: backup"; exit 1; }
  if [ -f "$DIR/.version" ]; then
    cp -f $DIR/.version $VERSION_PREV || { echo "failed: version backup"; exit 1; }
  fi
fi
mv -f $BIN.new $BIN || { rollback; exit 1; }
printf '%s' "$NEW_VERSION" > $DIR/.version.new && mv -f $DIR/.version.new $DIR/.version || { rollback; exit 1; }
sh $DIR/ctl.sh restart || { rollback; exit 1; }
sleep 2
if ! sh $DIR/ctl.sh status | grep -q running; then
  rollback
  exit 1
fi
$BIN -v | head -1
echo "updated to $TAG"
