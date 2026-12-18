#!/system/bin/sh
# Standalone config generator for the module (no app required).
# Reads $DIR/subs.list (name|url per line) and $DIR/data/subN.yaml provider files.
for _d in /data/adb/ksu/bin /data/adb/ap/bin /data/adb/magisk; do
  [ -d "$_d" ] && PATH="$_d:$PATH"
done
export PATH
DIR=/data/adb/mihomo_tproxy
DATA=$DIR/data
LIST=$DIR/subs.list
SECRETFILE=$DIR/secret
CFG=$DATA/config.yaml
TMP=$DATA/.config.tmp

mkdir -p $DATA

# The App writes a managed config (分流规则/自定义规则/Wi-Fi 策略). Regenerating here
# would silently drop them, so keep a copy and let the WebUI show a notice.
if [ -f "$CFG" ] && grep -q '^# managed-by: tunclash-app' "$CFG" 2>/dev/null; then
  cp -f "$CFG" "$CFG.app.bak" 2>/dev/null
  mkdir -p $DIR/run 2>/dev/null
  touch $DIR/run/app-managed 2>/dev/null
else
  rm -f $DIR/run/app-managed 2>/dev/null
fi

SECRET=$(cat $SECRETFILE 2>/dev/null)
if [ -z "$SECRET" ]; then
  SECRET=$(cat /proc/sys/kernel/random/uuid | tr -d '-' | head -c 16)
  echo "$SECRET" > $SECRETFILE
  chmod 600 $SECRETFILE
fi

USED=""
USECSV=""
i=0
if [ -f "$LIST" ]; then
  while IFS='|' read -r name url; do
    [ -z "$name" ] && continue
    f="sub${i}.yaml"
    if [ -f "$DATA/p$i.yaml" ] && grep -q "name:" "$DATA/p$i.yaml"; then
      USED="$USED sub$i"
    elif [ -f "$DATA/$f" ] && grep -q "proxies:" "$DATA/$f"; then
      # a subscription is a full Clash config; a provider must contain only the proxies list
      awk 'BEGIN{p=0} /^proxies:/{p=1; print; next} p && /^[A-Za-z0-9_-]+:/{exit} p{print}' "$DATA/$f" > "$DATA/p$i.yaml"
      if [ "$(grep -c 'name:' "$DATA/p$i.yaml" 2>/dev/null)" -gt 0 ]; then
        USED="$USED sub$i"
      fi
    fi
    i=$((i+1))
  done < "$LIST"
fi

# ---- merge every provider into one list, de-duplicated by name ----
MERGE="$DATA/all.yaml"
cat > "$DATA/dedupe.awk" <<'AWKEOF'
BEGIN { Q = sprintf("%c", 39) }
function qv(line, key,   i, s, j) {
  i = index(line, key ": ")
  if (!i) return ""
  s = substr(line, i + length(key) + 2)
  if (substr(s, 1, 1) == Q) { s = substr(s, 2); j = index(s, Q); if (j) s = substr(s, 1, j - 1) }
  else { j = index(s, ","); if (j) s = substr(s, 1, j - 1) }
  return s
}
/^[ \t]*- \{/ {
  line = $0; sub(/^[ \t]+/, "", line)
  n = qv(line, "name")
  if (n ~ /剩余流量|距离下次|套餐|到期|过期|已用流量|重置|官网|网址|建议每日|更新订阅|有超时|订阅|客服|试用|失联|公告|教程/) next
  # mihomo requires unique proxy names inside one provider, so de-duplicate by name
  k = n
  if (k in seen) next
  seen[k] = 1
  print line
}
AWKEOF

{
  echo "proxies:"
  for u in $USED; do
    idx=${u#sub}
    [ -f "$DATA/p$idx.yaml" ] && cat "$DATA/p$idx.yaml"
  done | awk -f "$DATA/dedupe.awk"
} > "$MERGE"
MERGED=$(grep -c 'name:' "$MERGE" 2>/dev/null)

USECSV=$(echo $USED | tr ' ' ',')
{
  echo "mixed-port: 7890"
  echo "allow-lan: false"
  echo "bind-address: 127.0.0.1"
  echo "mode: rule"
  echo "log-level: info"
  echo "ipv6: true"
  echo "routing-mark: 16777216"
  echo "unified-delay: true"
  echo "tcp-concurrent: true"
  echo "keep-alive-idle: 15"
  echo "keep-alive-interval: 15"
  echo "find-process-mode: always"
  echo "external-controller: 127.0.0.1:9090"
  echo "secret: \"$SECRET\""
  echo "geodata-mode: false"
  echo "geo-auto-update: false"
  echo "profile:"
  echo "  store-selected: true"
  echo "  store-fake-ip: true"
  echo "sniffer:"
  echo "  enable: true"
  echo "  force-dns-mapping: true"
  echo "  parse-pure-ip: true"
  echo "  override-destination: true"
  echo "  sniff:"
  echo "    TLS:"
  echo "      ports: [443, 8443]"
  echo "    HTTP:"
  echo "      ports: [80, 8080-8880]"
  echo "    QUIC:"
  echo "      ports: [443, 8443]"
  echo "tun:"
  echo "  enable: true"
  echo "  stack: mixed"
  echo "  device: mihomo0"
  echo "  ipv6: true"
  echo "  auto-route: true"
  echo "  auto-detect-interface: false"
  echo "  dns-hijack:"
  echo "    - any:53"
  echo "  mtu: 9000"
  echo "dns:"
  echo "  enable: true"
  echo "  listen: 127.0.0.1:1053"
  echo "  ipv6: false"
  echo "  enhanced-mode: fake-ip"
  echo "  fake-ip-range: 198.18.0.1/16"
  echo "  respect-rules: true"
  echo "  direct-nameserver-follow-policy: false"
  echo "  fake-ip-filter:"
  echo "    - \"geosite:private\""
  echo "    - \"geosite:cn\""
  echo "    - \"*.lan\""
  echo "    - \"*.local\""
  echo "    - \"*.localdomain\""
  echo "    - \"localhost.ptlogin2.qq.com\""
  echo "    - \"localhost.sec.qq.com\""
  echo "    - \"+.msftconnecttest.com\""
  echo "    - \"+.msftncsi.com\""
  echo "    - \"connect.rom.miui.com\""
  echo "    - \"captive.apple.com\""
  echo "    - \"wifi.vivo.com.cn\""
  echo "    - \"connectivitycheck.platform.hicloud.com\""
  echo "    - \"+.heytapdl.com\""
  echo "    - \"+.heytapmobile.com\""
  echo "    - \"time.*.com\""
  echo "    - \"ntp.*.com\""
  echo "    - \"+.pool.ntp.org\""
  echo "    - \"+.stun.*\""
  echo "    - \"+.stun.*.*\""
  echo "    - \"+.stun.*.*.*\""
  echo "  default-nameserver:"
  echo "    - \"223.5.5.5#disable-ipv6=true\""
  echo "    - \"119.29.29.29#disable-ipv6=true\""
  echo "  direct-nameserver:"
  echo "    - \"223.5.5.5#disable-ipv6=true\""
  echo "    - \"119.29.29.29#disable-ipv6=true\""
  echo "    - \"https://dns.alidns.com/dns-query#disable-ipv6=true\""
  echo "  proxy-server-nameserver:"
  echo "    - \"223.5.5.5#disable-ipv6=true\""
  echo "    - \"119.29.29.29#disable-ipv6=true\""
  echo "    - \"https://dns.alidns.com/dns-query#disable-ipv6=true\""
  echo "  nameserver:"
  echo "    - \"https://dns.alidns.com/dns-query#DIRECT&disable-ipv6=true\""
  echo "    - \"https://doh.pub/dns-query#DIRECT&disable-ipv6=true\""
  echo "    - \"223.5.5.5#DIRECT&disable-ipv6=true\""
  echo "  fallback:"
  echo "    - \"https://dns.google/dns-query\""
  echo "    - \"https://cloudflare-dns.com/dns-query\""
  echo "  fallback-filter:"
  echo "    geoip: true"
  echo "    geoip-code: CN"
  echo "    ipcidr:"
  echo "      - 240.0.0.0/4"
  echo "      - 0.0.0.0/32"
  echo "      - 127.0.0.1/32"
  echo "  nameserver-policy:"
  echo "    \"geosite:cn,private\": [\"https://dns.alidns.com/dns-query#DIRECT&disable-ipv6=true\", \"223.5.5.5#DIRECT&disable-ipv6=true\", \"119.29.29.29#DIRECT&disable-ipv6=true\"]"
  echo ""
  if [ -n "$USED" ]; then
    echo "proxy-providers:"
    echo "  all:"
    echo "    type: file"
    echo "    path: ./all.yaml"
    echo "    health-check:"
    echo "      enable: true"
    echo "      url: https://www.gstatic.com/generate_204"
    echo "      interval: 120"
    echo "      timeout: 2000"
    echo "proxy-groups:"
    echo "  - name: 🚀 节点选择"
    echo "    type: select"
    echo "    proxies: [♻️ 自动选择, 🔯 故障转移, DIRECT]"
    echo "    use: [all]"
    echo "  - name: ♻️ 自动选择"
    echo "    type: url-test"
    echo "    url: https://www.gstatic.com/generate_204"
    echo "    interval: 120"
    echo "    timeout: 2000"
    echo "    tolerance: 50"
    echo "    max-failed-times: 3"
    echo "    lazy: false"
    echo "    use: [all]"
    echo "  - name: 🔯 故障转移"
    echo "    type: fallback"
    echo "    url: https://www.gstatic.com/generate_204"
    echo "    interval: 120"
    echo "    timeout: 2000"
    echo "    max-failed-times: 3"
    echo "    lazy: false"
    echo "    use: [all]"
    for r in "🇭🇰 香港:香港|港·|HK|Hong Kong" "🇯🇵 日本:日本|日·|JP|Japan|东京|大阪" "🇸🇬 新加坡:新加坡|新·|SG|Singapore|狮城" "🇺🇸 美国:美国|美·|US|United States|洛杉矶|圣何塞|盐湖城|凤凰城" "🇹🇼 台湾:台湾|台·|TW|Taiwan|台北" "🇰🇷 韩国:韩国|韩·|KR|Korea|首尔" "🇬🇧 英国:英国|英·|UK|London|伦敦" "🇩🇪 德国:德国|德·|DE|Germany|法兰克福" "🇫🇷 法国:法国|法·|FR|France|巴黎" "🇳🇱 荷兰:荷兰|NL|Amsterdam|阿姆斯特丹"; do
      n=${r%%:*}
      f=${r#*:}
      echo "  - name: $n"
      echo "    type: url-test"
      echo "    url: https://www.gstatic.com/generate_204"
      echo "    interval: 120"
      echo "    timeout: 2000"
      echo "    tolerance: 50"
      echo "    max-failed-times: 3"
      echo "    lazy: false"
      echo "    use: [all]"
      echo "    filter: \"$f\""
    done
    for g in "🤖 AI" "📺 流媒体" "✈️ Telegram"; do
      echo "  - name: $g"
      echo "    type: select"
      echo "    proxies: [🚀 节点选择, ♻️ 自动选择, 🔯 故障转移]"
      echo "    use: [all]"
    done
    for g in "🎮 游戏" "🍎 Apple" "Ⓜ️ Microsoft"; do
      echo "  - name: $g"
      echo "    type: select"
      echo "    proxies: [DIRECT, 🚀 节点选择, ♻️ 自动选择, 🔯 故障转移]"
      echo "    use: [all]"
    done
    echo "rules:"
    echo "  - IP-CIDR6,::/0,REJECT"
    echo "  - DOMAIN-SUFFIX,lan,DIRECT"
    echo "  - DOMAIN-SUFFIX,local,DIRECT"
    echo "  - IP-CIDR,127.0.0.0/8,DIRECT,no-resolve"
    echo "  - IP-CIDR,10.0.0.0/8,DIRECT,no-resolve"
    echo "  - IP-CIDR,172.16.0.0/12,DIRECT,no-resolve"
    echo "  - IP-CIDR,192.168.0.0/16,DIRECT,no-resolve"
    echo "  - IP-CIDR,100.64.0.0/10,DIRECT,no-resolve"
    echo "  - IP-CIDR,169.254.0.0/16,DIRECT,no-resolve"
    echo "  - IP-CIDR,224.0.0.0/4,DIRECT,no-resolve"
    echo "  - DOMAIN-SUFFIX,xn--ngstr-lra8j.com,🚀 节点选择"
    echo "  - DOMAIN-SUFFIX,gvt1.com,🚀 节点选择"
    echo "  - DOMAIN-SUFFIX,gvt2.com,🚀 节点选择"
    echo "  - DOMAIN,dl.google.com,🚀 节点选择"
    echo "  - DOMAIN-SUFFIX,clientservices.googleapis.com,🚀 节点选择"
    echo "  - DOMAIN-SUFFIX,services.googleapis.cn,🚀 节点选择"
    echo "  - DOMAIN-SUFFIX,googleusercontent.com,🚀 节点选择"
    echo "  - GEOSITE,openai,🤖 AI"
    echo "  - GEOSITE,anthropic,🤖 AI"
    echo "  - DOMAIN-SUFFIX,claude.ai,🤖 AI"
    echo "  - DOMAIN-SUFFIX,gemini.google.com,🤖 AI"
    echo "  - DOMAIN-SUFFIX,bard.google.com,🤖 AI"
    echo "  - DOMAIN-SUFFIX,aistudio.google.com,🤖 AI"
    echo "  - DOMAIN-SUFFIX,generativelanguage.googleapis.com,🤖 AI"
    echo "  - GEOSITE,netflix,📺 流媒体"
    echo "  - GEOSITE,disney,📺 流媒体"
    echo "  - GEOSITE,youtube,📺 流媒体"
    echo "  - GEOSITE,spotify,📺 流媒体"
    echo "  - DOMAIN-SUFFIX,primevideo.com,📺 流媒体"
    echo "  - DOMAIN-SUFFIX,amazonvideo.com,📺 流媒体"
    echo "  - GEOSITE,telegram,✈️ Telegram"
    echo "  - GEOSITE,steam,🎮 游戏"
    echo "  - GEOSITE,epicgames,🎮 游戏"
    echo "  - GEOSITE,apple,🍎 Apple"
    echo "  - GEOSITE,microsoft,Ⓜ️ Microsoft"
    echo "  - GEOSITE,geolocation-!cn,🚀 节点选择"
    echo "  - GEOSITE,cn,DIRECT"
    echo "  - GEOIP,openai,🤖 AI,no-resolve"
    echo "  - GEOIP,netflix,📺 流媒体,no-resolve"
    echo "  - GEOIP,disney,📺 流媒体,no-resolve"
    echo "  - GEOIP,telegram,✈️ Telegram,no-resolve"
    echo "  - GEOIP,CN,DIRECT"
    echo "  - MATCH,🚀 节点选择"
  else
    echo "proxies: []"
    echo "proxy-groups: []"
    echo "rules:"
    echo "  - IP-CIDR6,::/0,REJECT"
    echo "  - MATCH,DIRECT"
  fi
} > "$TMP"

# Validate generated config with mihomo before replacing the live file so a
# broken subscription can never leave the module unable to start.
if [ -x "$DIR/bin/mihomo" ]; then
  mkdir -p "$DIR/logs" 2>/dev/null
  VOUT=$("$DIR/bin/mihomo" -t -d "$DATA" -f "$TMP" 2>&1)
  VRC=$?
  if [ "$VRC" -ne 0 ] || ! printf '%s\n' "$VOUT" | grep -q "test is successful"; then
    VCLEAN=$(printf '%s\n' "$VOUT" | sed -E 's#https?://[^[:space:]"'\'']+#<url>#g')
    VSUM=$(printf '%s\n' "$VCLEAN" | grep -iE 'fatal|error' | head -n 1 | tr '\r\n' ' ')
    [ -z "$VSUM" ] && VSUM="config validation failed (rc=$VRC)"
    printf '[%s] %s\n%s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)" "$VSUM" "$VCLEAN" > "$DIR/logs/validate.log" 2>/dev/null
    rm -f "$TMP"
    echo "error: config validation failed; kept existing $CFG" >&2
    exit 1
  fi
  rm -f "$DIR/logs/validate.log" 2>/dev/null
fi

mv -f "$TMP" "$CFG"
chmod 644 "$CFG"
echo "config written: $CFG (providers:$USED merged:$MERGED nodes)"
