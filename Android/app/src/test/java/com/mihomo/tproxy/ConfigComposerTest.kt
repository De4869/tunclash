package com.mihomo.tproxy

import com.mihomo.tproxy.core.ConfigComposer
import com.mihomo.tproxy.core.ShareLinks
import com.mihomo.tproxy.model.ProxySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class ConfigComposerTest {

    private val settings = ProxySettings(secret = "testsecret123")

    private val clashSub = """
proxies:
  - name: "HK 香港 01"
    type: ss
    server: hk1.example.com
    port: 443
    cipher: aes-256-gcm
    password: "pass1"
    udp: true
  - name: "JP 日本 01"
    type: vmess
    server: jp1.example.com
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    alterId: 0
    cipher: auto
    tls: true
    network: ws
    ws-opts:
      path: "/ws"
      headers:
        Host: jp1.example.com
proxy-groups:
  - name: "PROXY"
    type: select
    proxies:
      - "HK 香港 01"
      - "JP 日本 01"
rules:
  - GEOIP,CN,DIRECT
  - MATCH,PROXY
""".trimIndent()

    private fun vmessLink(name: String, host: String, port: Int): String {
        val json = """{"v":"2","ps":"$name","add":"$host","port":"$port","id":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee","aid":"0","scy":"auto","net":"ws","type":"none","host":"$host","path":"/ray","tls":"tls","sni":"$host"}"""
        return "vmess://" + Base64.getEncoder().encodeToString(json.toByteArray())
    }

    private val links = listOf(
        vmessLink("🇸🇬 新加坡 01", "sg1.example.com", 443),
        "vless://aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee@us1.example.com:443?encryption=none&security=reality&sni=www.microsoft.com&fp=chrome&pbk=abc123&sid=01&type=tcp&flow=xtls-rprx-vision#%F0%9F%87%BA%F0%9F%87%B8%20%E7%BE%8E%E5%9B%BD%2001",
        "trojan://mypassword@hk2.example.com:443?sni=hk2.example.com&type=ws&path=%2Ftrojan#HK2",
        "ss://" + Base64.getEncoder().encodeToString("aes-128-gcm:sspass".toByteArray()) + "@jp2.example.com:8388#JP2",
        "hysteria2://hypass@hy.example.com:443?sni=hy.example.com&insecure=1#HY2"
    ).joinToString("\n")

    @Test
    fun clashConfigKeepsProviderRulesAndOverridesRuntime() {
        val out = ConfigComposer.compose(clashSub, settings)
        assertTrue(out.contains("tun:"))
        assertTrue(out.contains("external-controller: 127.0.0.1:9090"))
        assertTrue(out.contains("listen: 127.0.0.1:1053"))
        assertFalse(out.contains("listen: 0.0.0.0:1053"))
        assertTrue(out.contains("GEOIP,CN,DIRECT"))
        assertTrue(out.contains("MATCH,PROXY"))
        assertEquals(1, Regex("(?m)^rules:").findAll(out).count())
        assertEquals(2, ConfigComposer.nodeCount(clashSub))
        dump("01-clash.yaml", out)
    }

    @Test
    fun shareLinksProduceUsableConfig() {
        val out = ConfigComposer.compose(links, settings)
        assertTrue(out.contains("proxy-groups:"))
        assertTrue(out.contains("新加坡"))
        assertTrue(out.contains("美国"))
        assertTrue(out.contains("keep-alive-idle: 15"))
        assertTrue(out.contains("keep-alive-interval: 15"))
        assertTrue(out.contains("direct-nameserver:"))
        assertTrue(out.contains("timeout: 2000"))
        assertTrue(out.contains("max-failed-times: 3"))
        assertTrue(out.contains("MATCH," + ConfigComposer.TARGET))
        assertEquals(5, ConfigComposer.nodeCount(links))
        dump("02-links.yaml", out)
    }

    @Test
    fun mergeDeduplicatesAndGroupsByRegion() {
        val merged = ConfigComposer.merge(listOf(clashSub, links), settings)
        assertEquals(7, ConfigComposer.nodeCount(merged))
        val again = ConfigComposer.merge(listOf(clashSub, links, links), settings)
        assertEquals(7, ConfigComposer.nodeCount(again))
        assertTrue(again.contains("🇸🇬 新加坡") || again.contains("新加坡"))
        dump("03-merge.yaml", merged)
    }

    @Test
    fun perAppBlacklistUsesExcludeUid() {
        // per-app is enforced by the tun device (uid lists), never by rewriting rules
        val s = settings.copy(perAppEnabled = true, perAppWhitelist = false, perAppUids = setOf(10086, 10087))
        val out = ConfigComposer.compose(clashSub, s)
        assertTrue(out.contains("exclude-uid:"))
        assertTrue(out.contains("    - 10086"))
        assertTrue(out.contains("    - 10087"))
        assertFalse(out.contains("PROCESS-NAME"))
        assertTrue(out.contains("MATCH,PROXY"))
        dump("04-perapp.yaml", out)
    }

    @Test
    fun perAppWhitelistUsesIncludeUidAndKeepsProviderRules() {
        val s = settings.copy(
            perAppEnabled = true,
            perAppWhitelist = true,
            perAppPackages = setOf("org.telegram.messenger", "com.android.chrome"),
            perAppUids = setOf(10086, 10087)
        )
        val out = ConfigComposer.compose(clashSub, s)
        assertTrue(out.contains("include-uid:"))
        assertTrue(out.contains("    - 10086"))
        assertTrue(out.contains("    - 10087"))
        assertFalse(out.contains("MATCH,DIRECT"))
        assertTrue(out.contains("GEOIP,CN,DIRECT"))
        assertTrue(out.contains("MATCH,PROXY"))
        dump("05-whitelist.yaml", out)
    }

    @Test
    fun inlineRulesAndDirectHeaderAreHandledCleanly() {
        val inline = """
proxies:
  - name: "HK 01"
    type: ss
    server: hk1.example.com
    port: 443
    cipher: aes-256-gcm
    password: "pass1"
proxy-groups:
  - name: "PROXY"
    type: select
    proxies:
      - "HK 01"
rules: []
""".trimIndent()
        val out = ConfigComposer.compose(inline, settings.copy(mode = "direct", adBlock = true))
        assertEquals(1, Regex("(?m)^rules:").findAll(out).count())
        assertTrue(out.contains("mode: direct"))
        assertTrue(out.contains("GEOSITE,category-ads-all,REJECT"))
    }

    @Test
    fun adBlockRule() {
        val out = ConfigComposer.compose(clashSub, settings.copy(adBlock = true))
        assertTrue(out.contains("GEOSITE,category-ads-all,REJECT"))
        dump("06-adblock.yaml", out)
    }

    @Test
    fun expandBase64Subscription() {
        val raw = Base64.getEncoder().encodeToString(links.toByteArray())
        val expanded = ShareLinks.expand(raw)
        assertEquals(5, ConfigComposer.nodeCount(expanded))
    }

    @Test
    fun flowStyleSubscription() {
        val flow = """
proxies:
    - { name: '🇭🇰香港 01 | 高级专线', type: vless, server: hk1.example.com, port: 443, uuid: 1111, udp: true, tls: true, servername: update.microsoft.com }
    - { name: '🇯🇵日本 01 | 高级专线', type: trojan, server: jp1.example.com, port: 443, password: pwd, sni: jp1.example.com }
    - { name: '🇸🇬新加坡 01', type: ss, server: sg1.example.com, port: 8388, cipher: aes-128-gcm, password: p2 }
proxy-groups:
    - { name: '🚀 节点选择', type: select, proxies: ['🇭🇰香港 01 | 高级专线', '🇯🇵日本 01 | 高级专线', '🇸🇬新加坡 01'] }
rules:
    - MATCH,🚀 节点选择
""".trimIndent()
        assertEquals(3, ConfigComposer.nodeCount(flow))
        val out = ConfigComposer.compose(flow, settings)
        assertTrue(out.contains("hk1.example.com"))
        assertTrue(out.contains("name: '🚀 节点选择'"))
        assertTrue(out.contains("MATCH,🚀 节点选择"))
        dump("07-flow.yaml", out)
    }

    @Test
    fun brokenEscapeNamesAreNormalized() {
        val cfg = """
proxies:
    - { name: "US\\_节点 01", type: ss, server: a.example.com, port: 443, cipher: aes-128-gcm, password: p }
    - { name: "US\\_节点 02", type: ss, server: b.example.com, port: 443, cipher: aes-128-gcm, password: p }
rules:
    - MATCH,DIRECT
""".trimIndent()
        assertEquals(2, ConfigComposer.nodeCount(cfg))
        val out = ConfigComposer.merge(listOf(cfg), settings)
        assertTrue(!out.contains("\\_"))
        assertTrue(out.contains("US_节点 01"))
        dump("08-escape.yaml", out)
    }

    @Test
    fun debugEachLink() {
        links.lines().forEachIndexed { i, l ->
            val n = com.mihomo.tproxy.core.ShareLinks.toBlocks(l).size
            println("LINK" + i + " -> " + n + " : " + l.take(48))
        }
    }

    private fun topLevelKeys(yaml: String): List<String> =
        Regex("""(?m)^([A-Za-z0-9_-]+):""").findAll(yaml).map { it.groupValues[1] }.toList()

    private fun assertNoDuplicateTopLevelKeys(yaml: String) {
        val dupes = topLevelKeys(yaml).groupingBy { it }.eachCount().filterValues { it > 1 }
        assertTrue("duplicate top level keys: $dupes", dupes.isEmpty())
    }

    @Test
    fun everyHeaderKeyIsManaged() {
        // A header key missing from MANAGED_KEYS is kept from the subscription
        // as well, and mihomo then refuses the config ("already defined").
        val content = setOf("proxies", "proxy-groups", "rules", "rule-providers")
        val header = topLevelKeys(ConfigComposer.defaultConfig(settings)).filterNot { it in content }
        val unmanaged = header.filterNot { it in com.mihomo.tproxy.core.Yaml.MANAGED_KEYS }
        assertTrue("header keys not stripped from subscriptions: $unmanaged", unmanaged.isEmpty())
    }

    @Test
    fun subscriptionRuntimeKeysDoNotDuplicateHeader() {
        val runtime = """
mixed-port: 7891
allow-lan: true
mode: rule
log-level: info
ipv6: false
unified-delay: false
tcp-concurrent: false
keep-alive-idle: 30
keep-alive-interval: 30
find-process-mode: off
external-controller: 0.0.0.0:9090
external-controller-tls: 0.0.0.0:9443
secret: "abc"
authentication:
  - "user:pass"
iptables:
  enable: true
geodata-mode: true
geo-auto-update: true
profile:
  store-selected: false
sniffer:
  enable: true
  sniff:
    TLS:
      ports: [443]
tun:
  enable: false
dns:
  enable: true
  ipv6: false
""".trimIndent()
        val withNodes = runtime + "\n" + clashSub
        val out = ConfigComposer.compose(withNodes, settings)
        assertNoDuplicateTopLevelKeys(out)
        assertEquals(1, Regex("(?m)^sniffer:").findAll(out).count())
        assertFalse(out.contains("authentication:"))
        assertFalse(out.contains("iptables:"))
        assertFalse(out.contains("external-controller-tls"))
        assertTrue(out.contains("MATCH,PROXY"))

        val providerOnly = runtime + """

proxy-providers:
  sub:
    type: http
    url: "https://example.com/sub"
    path: ./sub.yaml
proxy-groups:
  - name: "PROXY"
    type: select
    use:
      - sub
rules:
  - MATCH,PROXY
""".trimIndent()
        val out2 = ConfigComposer.compose(providerOnly, settings)
        assertNoDuplicateTopLevelKeys(out2)
        assertTrue(out2.contains("proxy-providers:"))
        dump("09-runtime-keys.yaml", out)
    }

    @Test
    fun validationErrorIsReadable() {
        val logfmt = "time=\"2026-12-06T07:56:05Z\" level=fatal msg=\"Parse config error: yaml: unmarshal errors:\\n  line 83: mapping key \\\"sniffer\\\" already defined at line 20\""
        assertEquals(
            "Parse config error: yaml: unmarshal errors: line 83: mapping key \"sniffer\" already defined at line 20",
            com.mihomo.tproxy.core.CoreManager.readableValidationError(logfmt)
        )
        val plain = "configuration file x test failed\nyaml: unmarshal errors:\n  line 9: mapping key \"dns\" already defined at line 2\n"
        assertEquals(
            "yaml: unmarshal errors: line 9: mapping key \"dns\" already defined at line 2",
            com.mihomo.tproxy.core.CoreManager.readableValidationError(plain)
        )
    }

    @Test
    fun bomDocumentMarkersAndCommentedProxiesHeaderAreHandled() {
        val tricky = "\uFEFF---\nsniffer:\n  enable: true\nmixed-port: 7899\nproxies: # airport nodes\n" +
            "  - name: \"HK 01\"\n    type: ss\n    server: hk.example.com\n    port: 443\n    cipher: aes-256-gcm\n    password: \"p\"\n" +
            "proxy-groups:\n  - name: \"PROXY\"\n    type: select\n    proxies:\n      - \"HK 01\"\n" +
            "rules:\n  - MATCH,PROXY\n...\n"
        assertEquals(1, ConfigComposer.nodeCount(tricky))
        val out = ConfigComposer.compose(tricky, settings)
        assertNoDuplicateTopLevelKeys(out)
        assertFalse(out.contains("\uFEFF"))
        assertFalse(out.lines().any { it.trim() == "---" || it.trim() == "..." })
        assertTrue(out.contains("hk.example.com"))
        assertTrue(out.contains("MATCH,PROXY"))
    }

    @Test
    fun validationOutputSanitizerRedactsUrlsAndCredentials() {
        val raw = "level=fatal msg=\"fetch https://sub.example.com/api?token=abc123 failed secret: myTopSecret password=p123\""
        val clean = com.mihomo.tproxy.core.CoreManager.sanitizeValidationOutput(raw)
        assertFalse(clean.contains("sub.example.com"))
        assertFalse(clean.contains("abc123"))
        assertFalse(clean.contains("myTopSecret"))
        assertFalse(clean.contains("p123"))
        assertTrue(clean.contains("<url>"))
        assertTrue(clean.contains("secret=<redacted>"))
        assertTrue(clean.contains("password=<redacted>"))
    }

    @Test
    fun anytlsShareLinkProducesValidConfigAndAlwaysFindProcess() {
        val raw = listOf(
            "anytls://my%40pass@hk.example.com:8443/?sni=cdn.example.com&fp=chrome&insecure=1&alpn=h2,http/1.1&idle-session-timeout=30#%F0%9F%87%AD%F0%9F%87%B0%20AnyTLS%2001",
            "anytls://p2@[2001:db8::1]:443?sni=v6.example.com#IPv6Node"
        ).joinToString("\n")
        assertTrue(ShareLinks.looksLikeLinks(raw))
        assertEquals(2, ConfigComposer.nodeCount(raw))
        val out = ConfigComposer.compose(raw, settings)
        assertTrue(out.contains("find-process-mode: always"))
        assertTrue(out.contains("type: anytls"))
        assertTrue(out.contains("password: \"my@pass\""))
        assertTrue(out.contains("sni: \"cdn.example.com\""))
        assertTrue(out.contains("client-fingerprint: \"chrome\""))
        assertTrue(out.contains("skip-cert-verify: true"))
        assertTrue(out.contains("alpn: [\"h2\", \"http/1.1\"]"))
        assertTrue(out.contains("idle-session-timeout: 30"))
        assertTrue(out.contains("server: \"2001:db8::1\""))
        dump("10-anytls.yaml", out)
    }

    @Test
    fun foreignDomainsUseFakeIpAndOverseasDnsDoesNotRaceDomesticDns() {
        val outGoogle = ConfigComposer.compose(clashSub, settings.copy(dnsPreset = "google"))
        val filterSection = outGoogle.substringAfter("fake-ip-filter:").substringBefore("default-nameserver:")
        assertTrue(filterSection.contains("geosite:cn"))
        assertTrue(filterSection.contains("geosite:private"))
        assertTrue(filterSection.contains("connect.rom.miui.com"))
        assertFalse(filterSection.contains("geosite:geolocation-!cn"))
        assertFalse(filterSection.contains("connectivitycheck.gstatic.com"))

        val fallbackSection = outGoogle.substringAfter("  fallback:\n").substringBefore("  fallback-filter:")
        assertTrue(fallbackSection.contains("https://dns.google/dns-query"))
        assertFalse(fallbackSection.contains("tls://8.8.8.8:853"))
        assertFalse(fallbackSection.contains("\"8.8.8.8\""))

        val policySection = outGoogle.substringAfter("  nameserver-policy:\n").substringBefore("\n\n")
        assertTrue(policySection.contains("\"geosite:cn,private\":"))
        assertTrue(policySection.contains("#DIRECT&disable-ipv6=true"))
        assertFalse(policySection.contains("geolocation-!cn"))
        assertTrue(outGoogle.contains("auto-detect-interface: false"))
        assertTrue(outGoogle.contains("routing-mark: 16777216"))
        assertTrue(outGoogle.contains("default-nameserver:\n    - \"223.5.5.5#disable-ipv6=true\""))
        assertTrue(outGoogle.contains("proxy-server-nameserver:\n    - \"223.5.5.5#disable-ipv6=true\""))
        assertTrue(outGoogle.contains("direct-nameserver:\n    - \"223.5.5.5#disable-ipv6=true\""))
        val nameserverSection = outGoogle.substringAfter("  nameserver:\n").substringBefore("  fallback:")
        assertTrue(nameserverSection.contains("https://dns.alidns.com/dns-query#DIRECT&disable-ipv6=true"))
        assertTrue(nameserverSection.contains("223.5.5.5#DIRECT&disable-ipv6=true"))

        val outIpv6On = ConfigComposer.compose(clashSub, settings.copy(ipv6 = true))
        assertTrue(outIpv6On.contains("default-nameserver:\n    - \"223.5.5.5\""))
        assertTrue(outIpv6On.contains("proxy-server-nameserver:\n    - \"223.5.5.5\""))
        assertTrue(outIpv6On.contains("direct-nameserver:\n    - \"223.5.5.5\""))
        assertTrue(outIpv6On.contains("https://dns.alidns.com/dns-query#DIRECT"))
        assertFalse(outIpv6On.contains("disable-ipv6=true"))

        val outCf = ConfigComposer.compose(clashSub, settings.copy(dnsPreset = "cf"))
        val cfFallback = outCf.substringAfter("  fallback:\n").substringBefore("  fallback-filter:")
        assertTrue(cfFallback.contains("https://cloudflare-dns.com/dns-query"))
        assertFalse(cfFallback.contains("tls://1.1.1.1:853"))
        assertFalse(outCf.substringAfter("  nameserver-policy:\n").substringBefore("\n\n").contains("geolocation-!cn"))
    }

    @Test
    fun ipv6OffEmitsRejectRuleAcrossAllComposePaths() {
        val providerOnly = """
proxy-providers:
  sub:
    type: http
    url: "https://example.com/sub"
    path: ./sub.yaml
proxy-groups:
  - name: "PROXY"
    type: select
    use:
      - sub
rules:
  - MATCH,PROXY
""".trimIndent()
        val off = settings.copy(ipv6 = false)
        assertTrue(ConfigComposer.compose(clashSub, off).contains("IP-CIDR6,::/0,REJECT"))
        assertTrue(ConfigComposer.compose(providerOnly, off).contains("IP-CIDR6,::/0,REJECT"))
        assertTrue(ConfigComposer.compose(links, off).contains("IP-CIDR6,::/0,REJECT"))
        assertTrue(ConfigComposer.defaultConfig(off).contains("IP-CIDR6,::/0,REJECT"))

        val on = settings.copy(ipv6 = true)
        assertFalse(ConfigComposer.compose(clashSub, on).contains("IP-CIDR6,::/0,REJECT"))
        assertFalse(ConfigComposer.compose(providerOnly, on).contains("IP-CIDR6,::/0,REJECT"))
        assertFalse(ConfigComposer.compose(links, on).contains("IP-CIDR6,::/0,REJECT"))
    }

    @Test
    fun serviceGeoIpRulesUseNoResolveAfterGeositeAndHttpsHealthCheck() {
        val out = ConfigComposer.compose(links, settings)
        assertTrue(out.contains("url: https://www.gstatic.com/generate_204"))
        assertFalse(out.contains("url: http://www.gstatic.com/generate_204"))
        assertTrue(out.contains("GEOIP,openai,${ConfigComposer.AI},no-resolve"))
        assertTrue(out.contains("GEOIP,netflix,${ConfigComposer.STREAM},no-resolve"))
        assertTrue(out.contains("GEOIP,disney,${ConfigComposer.STREAM},no-resolve"))
        assertTrue(out.contains("GEOIP,telegram,${ConfigComposer.TELEGRAM},no-resolve"))
        assertTrue(out.indexOf("GEOSITE,cn,DIRECT") < out.indexOf("GEOIP,openai,${ConfigComposer.AI},no-resolve"))
        assertTrue(out.indexOf("GEOIP,telegram,${ConfigComposer.TELEGRAM},no-resolve") < out.indexOf("GEOIP,CN,DIRECT"))
    }

    @Test
    fun perAppWhitelistIncludesTetherDnsUidOnlyInProxyMode() {
        val base = settings.copy(
            perAppEnabled = true,
            perAppWhitelist = true,
            perAppUids = setOf(10086)
        )
        val proxyOut = ConfigComposer.compose(clashSub, base.copy(tetherMode = "proxy"))
        assertTrue(proxyOut.contains("include-uid:"))
        assertTrue(proxyOut.contains("    - 1052"))
        assertTrue(proxyOut.contains("    - 10086"))

        val bypassOut = ConfigComposer.compose(clashSub, base.copy(tetherMode = "bypass"))
        assertFalse(bypassOut.contains("    - 1052"))
        assertTrue(bypassOut.contains("    - 10086"))

        val offOut = ConfigComposer.compose(clashSub, base.copy(tetherMode = "off"))
        assertFalse(offOut.contains("    - 1052"))
    }

    @Test
    fun thirdPartySubscriptionAlwaysInjectsPrivateLanDirectRules() {
        val out = ConfigComposer.compose(clashSub, settings)
        assertTrue(out.contains("DOMAIN-SUFFIX,lan,DIRECT"))
        assertTrue(out.contains("DOMAIN-SUFFIX,local,DIRECT"))
        assertTrue(out.contains("IP-CIDR,192.168.0.0/16,DIRECT,no-resolve"))
        assertTrue(out.contains("IP-CIDR,10.0.0.0/8,DIRECT,no-resolve"))
        assertTrue(out.contains("IP-CIDR,172.16.0.0/12,DIRECT,no-resolve"))
        assertTrue(out.contains("IP-CIDR,100.64.0.0/10,DIRECT,no-resolve"))
        assertTrue(out.indexOf("IP-CIDR,192.168.0.0/16,DIRECT,no-resolve") < out.indexOf("MATCH,PROXY"))
    }

    private fun dump(name: String, content: String) {
        val dir = File("build/test-configs").apply { mkdirs() }
        File(dir, name).writeText(content)
    }
}