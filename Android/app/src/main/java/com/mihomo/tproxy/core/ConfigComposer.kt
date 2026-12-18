package com.mihomo.tproxy.core

import com.mihomo.tproxy.model.ProxySettings

/**
 * Turns whatever the user imported (Clash YAML, share links, several
 * subscriptions) into a single mihomo config with our runtime overrides.
 */
object ConfigComposer {

    const val TARGET = "🚀 节点选择"
    const val AUTO = "♻️ 自动选择"
    const val FALLBACK = "🔯 故障转移"
    const val BALANCE = "⚖️ 负载均衡"
    const val AI = "🤖 AI"
    const val STREAM = "📺 流媒体"
    const val TELEGRAM = "✈️ Telegram"
    const val GAME = "🎮 游戏"
    const val APPLE = "🍎 Apple"
    const val MICROSOFT = "Ⓜ️ Microsoft"

    data class Node(val block: String, val name: String, val type: String, val server: String, val port: String) {
        val key: String get() = type + "|" + server + "|" + port + "|" + Yaml.field(block, "uuid") + Yaml.field(block, "password")
    }

    private data class Region(val label: String, val flag: String)

    private fun regionOf(name: String): Region? {
        val n = name.lowercase()
        fun has(vararg ks: String) = ks.any { n.contains(it) }
        return when {
            has("香港", "hong kong", "hk", "深港", "沪港") -> Region("香港", "🇭🇰")
            has("台湾", "台北", "taiwan", "tw", "新北") -> Region("台湾", "🇹🇼")
            has("日本", "东京", "大阪", "japan", "jp", "tokyo", "osaka") -> Region("日本", "🇯🇵")
            has("新加坡", "狮城", "singapore", "sg") -> Region("新加坡", "🇸🇬")
            has("美国", "洛杉矶", "圣何塞", "西雅图", "纽约", "united states", "usa", "us ", "los angeles") -> Region("美国", "🇺🇸")
            has("韩国", "首尔", "korea", "kr", "seoul") -> Region("韩国", "🇰🇷")
            has("英国", "伦敦", "united kingdom", "uk", "london") -> Region("英国", "🇬🇧")
            has("德国", "法兰克福", "germany", "de ") -> Region("德国", "🇩🇪")
            has("法国", "巴黎", "france", "fr ") -> Region("法国", "🇫🇷")
            has("荷兰", "阿姆斯特丹", "netherlands", "nl") -> Region("荷兰", "🇳🇱")
            has("加拿大", "canada", "ca ") -> Region("加拿大", "🇨🇦")
            has("澳大利亚", "悉尼", "australia", "au ") -> Region("澳大利亚", "🇦🇺")
            has("俄罗斯", "russia", "ru ") -> Region("俄罗斯", "🇷🇺")
            has("土耳其", "turkey", "tr ") -> Region("土耳其", "🇹🇷")
            has("印度", "india", "in ") -> Region("印度", "🇮🇳")
            has("马来西亚", "malaysia", "my ") -> Region("马来西亚", "🇲🇾")
            has("泰国", "thailand", "th ") -> Region("泰国", "🇹🇭")
            has("越南", "vietnam", "vn ") -> Region("越南", "🇻🇳")
            has("菲律宾", "philippines", "ph ") -> Region("菲律宾", "🇵🇭")
            has("印尼", "印度尼西亚", "indonesia", "id ") -> Region("印尼", "🇮🇩")
            has("阿根廷", "argentina") -> Region("阿根廷", "🇦🇷")
            has("巴西", "brazil") -> Region("巴西", "🇧🇷")
            has("迪拜", "dubai", "阿联酋") -> Region("阿联酋", "🇦🇪")
            has("瑞士", "swiss") -> Region("瑞士", "🇨🇭")
            has("瑞典", "sweden") -> Region("瑞典", "🇸🇪")
            has("波兰", "poland") -> Region("波兰", "🇵🇱")
            has("乌克兰", "ukraine") -> Region("乌克兰", "🇺🇦")
            has("中国", "回国", "china") -> Region("中国", "🇨🇳")
            else -> null
        }
    }

    /** The emoji a node name already starts with (handles regional-indicator flag pairs). */
    fun leadingEmoji(name: String): String {
        if (name.isEmpty()) return ""
        val cp = name.codePointAt(0)
        if (cp in 0x1F1E6..0x1F1FF && name.codePointCount(0, name.length) >= 2) {
            val cp2 = name.codePointAt(Character.charCount(cp))
            if (cp2 in 0x1F1E6..0x1F1FF) {
                return name.substring(0, Character.charCount(cp) + Character.charCount(cp2))
            }
        }
        return String(Character.toChars(cp))
    }

    fun flagOf(name: String): String {
        if (name.isBlank()) return ""
        val c = name[0]
        // already decorated with an emoji / group marker
        if (Character.isSurrogate(c)) return ""
        if (name.startsWith("♻") || name.startsWith("⚖") || name.startsWith("🔯") || name.startsWith("🚀")) return ""
        return regionOf(name)?.flag ?: "🌐"
    }

    // ---------------------------------------------------------------- header

    /** Android dnsmasq / tethering DNS daemon UID (`AID_DNS_TETHER`). */
    private const val TETHER_DNS_UID = 1052

    private val DOMESTIC_DNS = listOf(
        "https://dns.alidns.com/dns-query",
        "https://doh.pub/dns-query",
        "223.5.5.5"
    )

    private val DOMESTIC_FAST_DNS = listOf(
        "https://dns.alidns.com/dns-query",
        "223.5.5.5",
        "119.29.29.29"
    )

    private val DIRECT_DNS = listOf(
        "223.5.5.5",
        "119.29.29.29",
        "https://dns.alidns.com/dns-query"
    )

    /**
     * Pins built-in domestic resolvers to DIRECT so `respect-rules: true` can never loop
     * domestic DNS through a proxy in global mode or third-party rule sets, and disables
     * AAAA lookups when IPv6 proxy is off so IPv4-only links never dial unreachable IPv6.
     */
    private fun tagDomesticDns(servers: List<String>, ipv6: Boolean, pinDirect: Boolean): List<String> {
        val params = buildList {
            if (pinDirect) add("DIRECT")
            if (!ipv6) add("disable-ipv6=true")
        }
        if (params.isEmpty()) return servers
        val suffix = "#" + params.joinToString("&")
        return servers.map { s -> if ('#' in s) s else s + suffix }
    }

    private fun primaryDns(s: ProxySettings): List<String> = when (s.dnsPreset) {
        "google", "cf" -> tagDomesticDns(DOMESTIC_FAST_DNS, s.ipv6, pinDirect = true)
        "custom" -> s.customDns.split(",", "\n").map { it.trim() }.filter { it.isNotBlank() }
            .ifEmpty { tagDomesticDns(DOMESTIC_DNS, s.ipv6, pinDirect = true) }
        else -> tagDomesticDns(DOMESTIC_DNS, s.ipv6, pinDirect = true)
    }.distinct()

    private fun fallbackDns(s: ProxySettings): List<String> = when (s.dnsPreset) {
        "google" -> listOf("https://dns.google/dns-query")
        "cf" -> listOf("https://cloudflare-dns.com/dns-query")
        "custom" -> emptyList()
        else -> listOf("https://dns.google/dns-query", "https://cloudflare-dns.com/dns-query")
    }

    private fun header(s: ProxySettings): String {
        val primary = primaryDns(s)
        val fallback = fallbackDns(s)
        val b = StringBuilder()
        // Marker read by module/gen.sh: the WebUI must not silently drop App rules.
        b.append("# managed-by: tunclash-app\n")
        b.append("mixed-port: 7890\n")
        b.append("allow-lan: false\n")
        b.append("bind-address: 127.0.0.1\n")
        val cfgMode = when (s.mode) {
            "global", "direct" -> s.mode
            else -> "rule"
        }
        b.append("mode: ").append(cfgMode).append("\n")
        b.append("log-level: ").append(s.logLevel).append("\n")
        // Keep the core dual-stack: IPv6 is rejected by a rule when the user
        // turns it off, instead of blocking IPv6 in the system (which breaks IMS).
        b.append("ipv6: true\n")
        // Bit 24 (0x1000000) sits cleanly above Android Netd's fwmark bits (0..19) and below
        // ADBlocker's marks (bits 26..27); paired with ctl.sh pref 8920 bypass it guarantees
        // mihomo's own sockets never loop back into mihomo0 even while offline / switching.
        b.append("routing-mark: 16777216\n")
        b.append("unified-delay: true\n")
        b.append("tcp-concurrent: true\n")
        b.append("keep-alive-idle: 15\n")
        b.append("keep-alive-interval: 15\n")
        // Always resolve socket owner UID/process so active connections show real Android apps
        // even when per-app routing uses TUN uid lists instead of PROCESS-NAME rules.
        b.append("find-process-mode: always\n")
        b.append("external-controller: 127.0.0.1:9090\n")
        b.append("secret: ").append(Yaml.quote(s.secret)).append("\n")
        b.append("geodata-mode: false\n")
        b.append("geo-auto-update: false\n")
        b.append("profile:\n  store-selected: true\n  store-fake-ip: true\n")
        b.append("sniffer:\n")
        b.append("  enable: true\n")
        b.append("  force-dns-mapping: true\n")
        b.append("  parse-pure-ip: true\n")
        b.append("  override-destination: true\n")
        b.append("  sniff:\n")
        b.append("    TLS:\n      ports: [443, 8443]\n")
        b.append("    HTTP:\n      ports: [80, 8080-8880]\n")
        b.append("    QUIC:\n      ports: [443, 8443]\n")
        b.append("tun:\n")
        b.append("  enable: true\n")
        b.append("  stack: ").append(s.tunStack).append("\n")
        b.append("  device: mihomo0\n")
        b.append("  ipv6: true\n")
        b.append("  auto-route: true\n")
        // App NetworkMonitor + ctl.sh netwatch pin the live Android default uplink explicitly;
        // sing-tun's built-in netlink monitor misreads Android Netd policy routing and flips
        // onto IPv6-only VoLTE/IMS interfaces (rmnet_data3/4), cancelling in-flight DNS/TCP.
        b.append("  auto-detect-interface: false\n")
        b.append("  dns-hijack:\n    - any:53\n")
        if (s.perAppEnabled && s.perAppUids.isNotEmpty()) {
            val key = if (s.perAppWhitelist) "include-uid" else "exclude-uid"
            // In whitelist + tether proxy mode, hotspot clients rely on Android's
            // dnsmasq (UID 1052) so its DNS queries must also enter TUN dns-hijack.
            val uids = if (s.perAppWhitelist && s.tetherMode == "proxy") {
                s.perAppUids + TETHER_DNS_UID
            } else {
                s.perAppUids
            }
            b.append("  ").append(key).append(":\n")
            uids.sorted().forEach { b.append("    - ").append(it).append("\n") }
        }
        b.append("  mtu: ").append(s.mtu).append("\n")
        b.append("dns:\n")
        b.append("  enable: true\n")
        b.append("  listen: 127.0.0.1:1053\n")
        b.append("  ipv6: ").append(s.ipv6).append("\n")
        b.append("  enhanced-mode: fake-ip\n")
        b.append("  fake-ip-range: 198.18.0.1/16\n")
        b.append("  respect-rules: true\n")
        b.append("  fake-ip-filter:\n")
        listOf(
            "geosite:private", "geosite:cn",
            "*.lan", "*.local", "*.localdomain",
            "localhost.ptlogin2.qq.com", "localhost.sec.qq.com",
            "+.msftconnecttest.com", "+.msftncsi.com",
            "connect.rom.miui.com", "captive.apple.com",
            "wifi.vivo.com.cn", "connectivitycheck.platform.hicloud.com",
            "+.heytapdl.com", "+.heytapmobile.com",
            "time.*.com", "time.*.gov", "time.*.edu.cn", "time.*.apple.com",
            "ntp.*.com", "+.pool.ntp.org",
            "+.srv.nintendo.net", "+.stun.playstation.net", "xbox.*.microsoft.com",
            "+.battlenet.com.cn", "+.wotgame.cn",
            "+.stun.*", "+.stun.*.*", "+.stun.*.*.*"
        ).forEach { b.append("    - ").append(Yaml.quote(it)).append("\n") }
        b.append("  default-nameserver:\n")
        tagDomesticDns(listOf("223.5.5.5", "119.29.29.29"), s.ipv6, pinDirect = false).forEach {
            b.append("    - ").append(Yaml.quote(it)).append("\n")
        }
        b.append("  proxy-server-nameserver:\n")
        tagDomesticDns(DIRECT_DNS, s.ipv6, pinDirect = false).forEach {
            b.append("    - ").append(Yaml.quote(it)).append("\n")
        }
        b.append("  direct-nameserver:\n")
        tagDomesticDns(DIRECT_DNS, s.ipv6, pinDirect = false).forEach {
            b.append("    - ").append(Yaml.quote(it)).append("\n")
        }
        b.append("  direct-nameserver-follow-policy: false\n")
        b.append("  nameserver:\n")
        primary.forEach { b.append("    - ").append(Yaml.quote(it)).append("\n") }
        if (fallback.isNotEmpty()) {
            b.append("  fallback:\n")
            fallback.forEach { b.append("    - ").append(Yaml.quote(it)).append("\n") }
            b.append("  fallback-filter:\n")
            b.append("    geoip: true\n")
            b.append("    geoip-code: CN\n")
            b.append("    ipcidr:\n")
            b.append("      - 240.0.0.0/4\n")
            b.append("      - 0.0.0.0/32\n")
            b.append("      - 127.0.0.1/32\n")
        }
        val cnPolicyDns = tagDomesticDns(DOMESTIC_FAST_DNS, s.ipv6, pinDirect = true)
            .joinToString(", ") { Yaml.quote(it) }
        b.append("  nameserver-policy:\n")
        b.append("    \"geosite:cn,private\": [").append(cnPolicyDns).append("]\n")
        return b.toString()
    }

    // ---------------------------------------------------------------- rules

    private fun adProviderRules(s: ProxySettings): List<String> =
        if (!s.adBlock || s.adSources.isEmpty()) emptyList()
        else s.adSources.indices.map { "RULE-SET,ad" + it + ",REJECT" }

    private fun providerBlock(s: ProxySettings): String {
        if (!s.adBlock || s.adSources.isEmpty()) return ""
        val b = StringBuilder("rule-providers:\n")
        s.adSources.forEachIndexed { i, src ->
            b.append("  ad").append(i).append(":\n")
            b.append("    type: http\n")
            b.append("    behavior: ").append(src.behavior).append("\n")
            b.append("    format: ").append(src.format).append("\n")
            b.append("    url: ").append(Yaml.quote(src.url)).append("\n")
            b.append("    path: ./ad").append(i).append(".yaml\n")
            b.append("    interval: ").append(s.adUpdateHours.coerceIn(1, 168) * 3600).append("\n")
        }
        return b.toString()
    }

    /** Adds (or merges into) a top level rule-providers: key. */
    private fun withProviders(text: String, s: ProxySettings): String {
        if (!s.adBlock || s.adSources.isEmpty()) return text
        val block = providerBlock(s)
        val entries = block.removePrefix("rule-providers:\n").trimEnd()
        val lines = text.lines().toMutableList()
        val inlineIdx = lines.indexOfFirst { it.matches(Regex("^rule-providers:\\s*\\{\\s*\\}\\s*(?:#.*)?$")) }
        if (inlineIdx >= 0) {
            lines[inlineIdx] = "rule-providers:"
            lines.add(inlineIdx + 1, entries)
            return lines.joinToString("\n")
        }
        val idx = lines.indexOfFirst { it.matches(Regex("^rule-providers:\\s*(?:#.*)?$")) }
        return if (idx >= 0) {
            lines.add(idx + 1, entries)
            lines.joinToString("\n")
        } else {
            text.trimEnd() + "\n\n" + block
        }
    }

    private fun adRules(s: ProxySettings): List<String> =
        if (!s.adBlock) emptyList()
        else listOf("GEOSITE,category-ads-all,REJECT", "DOMAIN-KEYWORD,adservice,REJECT")

    /**
     * Built-in Play download CDNs. They must stay before the ad rule sets:
     * a rule update must never be able to classify these as ads and stall
     * downloads. They follow the selected proxy group.
     */
    private fun playCdnRules(target: String): List<String> = listOf(
        "DOMAIN-SUFFIX,xn--ngstr-lra8j.com,$target",
        "DOMAIN-SUFFIX,gvt1.com,$target",
        "DOMAIN-SUFFIX,gvt2.com,$target",
        "DOMAIN,dl.google.com,$target"
    )

    private fun privateDirectRules(): List<String> = listOf(
        "DOMAIN-SUFFIX,lan,DIRECT",
        "DOMAIN-SUFFIX,local,DIRECT",
        "IP-CIDR,127.0.0.0/8,DIRECT,no-resolve",
        "IP-CIDR,10.0.0.0/8,DIRECT,no-resolve",
        "IP-CIDR,172.16.0.0/12,DIRECT,no-resolve",
        "IP-CIDR,192.168.0.0/16,DIRECT,no-resolve",
        "IP-CIDR,100.64.0.0/10,DIRECT,no-resolve",
        "IP-CIDR,169.254.0.0/16,DIRECT,no-resolve",
        "IP-CIDR,224.0.0.0/4,DIRECT,no-resolve"
    )

    private fun rulesFor(
        s: ProxySettings,
        target: String,
        includeDirect: Boolean = true,
        knownGroups: Set<String>? = null
    ): List<String> {
        val rules = mutableListOf<String>()
        rules += customRules(s.customRulesTop, target, knownGroups)
        rules += playCdnRules(target)
        rules += adProviderRules(s)
        rules += adRules(s)
        // IPv6 off means "reject IPv6 inside the tunnel", not "block IPv6 in
        // the system": IMS/VoLTE uses an IPv6-only PDN and must stay untouched.
        if (!s.ipv6) rules += "IP-CIDR6,::/0,REJECT"
        if (includeDirect) {
            rules += privateDirectRules()
        }
        when (s.rulePreset) {
            "global" -> {
                rules += customRules(s.customRulesBottom, target, knownGroups)
                rules += "MATCH," + target
            }
            "direct" -> {
                rules += customRules(s.customRulesBottom, target, knownGroups)
                rules += "MATCH,DIRECT"
            }
            else -> {
                // domain based first: domestic DNS answers for blocked domains are often polluted,
                // so GEOIP,CN alone would send google/youtube DIRECT.
                rules += "DOMAIN-SUFFIX,clientservices.googleapis.com," + target + ""
                rules += "DOMAIN-SUFFIX,services.googleapis.cn," + target + ""
                rules += "DOMAIN-SUFFIX,googleusercontent.com," + target + ""
                rules += "DOMAIN-SUFFIX,ggpht.com," + target + ""
                // Business groups use the bundled geosite data, so no remote
                // rule-provider is required and Play CDN rules stay above them.
                // Keep all domain/geosite rules above GEOIP rules and mark service
                // GEOIP rules no-resolve so domain connections never trigger extra DNS.
                rules += "GEOSITE,openai," + AI
                rules += "GEOSITE,anthropic," + AI
                rules += "DOMAIN-SUFFIX,claude.ai," + AI
                rules += "DOMAIN-SUFFIX,gemini.google.com," + AI
                rules += "DOMAIN-SUFFIX,bard.google.com," + AI
                rules += "DOMAIN-SUFFIX,aistudio.google.com," + AI
                rules += "DOMAIN-SUFFIX,generativelanguage.googleapis.com," + AI
                rules += "GEOSITE,netflix," + STREAM
                rules += "GEOSITE,disney," + STREAM
                rules += "GEOSITE,youtube," + STREAM
                rules += "GEOSITE,spotify," + STREAM
                rules += "DOMAIN-SUFFIX,primevideo.com," + STREAM
                rules += "DOMAIN-SUFFIX,amazonvideo.com," + STREAM
                rules += "GEOSITE,telegram," + TELEGRAM
                rules += "GEOSITE,steam," + GAME
                rules += "GEOSITE,epicgames," + GAME
                rules += "GEOSITE,apple," + APPLE
                rules += "GEOSITE,microsoft," + MICROSOFT
                rules += "GEOSITE,geolocation-!cn," + target
                rules += "DOMAIN-SUFFIX,cn,DIRECT"
                rules += "GEOSITE,cn,DIRECT"
                rules += "GEOIP,openai," + AI + ",no-resolve"
                rules += "GEOIP,netflix," + STREAM + ",no-resolve"
                rules += "GEOIP,disney," + STREAM + ",no-resolve"
                rules += "GEOIP,telegram," + TELEGRAM + ",no-resolve"
                rules += "GEOIP,CN,DIRECT"
                rules += customRules(s.customRulesBottom, target, knownGroups)
                rules += "MATCH," + target
            }
        }
        return rules
    }

    private fun rulesBlock(s: ProxySettings, target: String, knownGroups: Set<String>? = null): String {
        val b = StringBuilder("rules:\n")
        rulesFor(s, target, knownGroups = knownGroups).forEach { b.append("  - ").append(it).append("\n") }
        return b.toString()
    }

    // ---------------------------------------------------------------- nodes

    private fun nodesOf(raw: String): List<Node> {
        val blocks = if (ShareLinks.looksLikeLinks(raw)) ShareLinks.toBlocks(raw) else Yaml.proxyBlocks(raw)
        return blocks.mapNotNull { block ->
            val name = Yaml.field(block, "name").ifBlank { return@mapNotNull null }
            Node(
                block = block,
                name = name,
                type = Yaml.field(block, "type"),
                server = Yaml.field(block, "server"),
                port = Yaml.field(block, "port")
            )
        }
    }

    /** The proxy group a config's final MATCH rule points to (falls back to the first selector). */
    fun mainTarget(text: String): String? {
        for (line in text.lines()) {
            val t = line.trim()
            if (!t.startsWith("-")) continue
            val rule = Yaml.unquote(t.removePrefix("-").trim())
            if (rule.startsWith("MATCH,", ignoreCase = true)) {
                val name = rule.substringAfter(',').trim()
                if (name.isNotBlank()) return name
            }
        }
        val groups = text.substringAfter("proxy-groups:", "")
        val g = Regex("""(?m)^\s*-\s*name:\s*(.+?)\s*$""").find(groups) ?: return null
        return Yaml.unquote(g.groupValues[1]).ifBlank { null }
    }

    private val JUNK = listOf("剩余流量", "距离下次重置", "套餐到期", "到期时间", "官网", "客服", "超时请重启", "订阅", "过期")
    fun isJunkNode(name: String): Boolean = JUNK.any { name.contains(it) }

    private val nodeCountCache = object : LinkedHashMap<String, Int>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > 64
    }

    fun nodeCount(raw: String): Int {
        if (raw.isBlank()) return 0
        val key = contentDigest(raw)
        synchronized(nodeCountCache) {
            nodeCountCache[key]?.let { return it }
        }
        val count = nodesOf(raw).size
        synchronized(nodeCountCache) {
            nodeCountCache[key] = count
        }
        return count
    }

    private fun contentDigest(raw: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(raw.toByteArray(Charsets.UTF_8))
        val hex = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    /** Deduplicate identical servers and resolve display name collisions. */
    private fun dedupe(all: List<Node>): List<Node> {
        val byKey = LinkedHashMap<String, Node>()
        val usedNames = HashSet<String>()
        for (n in all) {
            if (byKey.containsKey(n.key)) continue
            val base = Yaml.safeName(n.name)
            var finalName = base
            var i = 2
            while (!usedNames.add(finalName)) {
                finalName = base + " (" + i + ")"
                i++
            }
            byKey[n.key] = n.copy(name = finalName, block = Yaml.rename(n.block, finalName))
        }
        return byKey.values.toList()
    }

    private fun groupsFor(nodes: List<Node>, s: ProxySettings): String {
        val names = nodes.map { it.name }
        val regions = LinkedHashMap<String, MutableList<String>>()
        nodes.forEach { n ->
            val r = regionOf(n.name)
            if (r != null) regions.getOrPut(r.flag + " " + r.label) { mutableListOf() }.add(n.name)
        }
        val b = StringBuilder("proxy-groups:\n")
        fun q(s0: String) = Yaml.quote(s0)
        fun list(items: List<String>, indent: String = "      ") {
            items.forEach { b.append(indent).append("- ").append(q(it)).append("\n") }
        }
        // main selector
        b.append("  - name: ").append(q(TARGET)).append("\n    type: select\n    proxies:\n")
        list(listOf(AUTO, FALLBACK, BALANCE) + regions.keys.toList() + names)
        // url-test
        b.append("  - name: ").append(q(AUTO)).append("\n    type: url-test\n")
        b.append("    url: https://www.gstatic.com/generate_204\n    interval: 120\n    timeout: 2000\n    max-failed-times: 3\n    tolerance: 50\n")
        b.append("    lazy: false\n    proxies:\n")
        list(names)
        // fallback
        b.append("  - name: ").append(q(FALLBACK)).append("\n    type: fallback\n")
        b.append("    url: https://www.gstatic.com/generate_204\n    interval: 120\n    timeout: 2000\n    max-failed-times: 3\n    lazy: false\n")
        b.append("    proxies:\n")
        list(names)
        // load balance
        b.append("  - name: ").append(q(BALANCE)).append("\n    type: load-balance\n")
        b.append("    url: https://www.gstatic.com/generate_204\n    interval: 120\n    timeout: 2000\n    max-failed-times: 3\n    strategy: consistent-hashing\n")
        b.append("    proxies:\n")
        list(names)
        // region groups
        regions.forEach { (label, members) ->
            b.append("  - name: ").append(q(label)).append("\n    type: url-test\n")
            b.append("    url: https://www.gstatic.com/generate_204\n    interval: 120\n    timeout: 2000\n    max-failed-times: 3\n    tolerance: 50\n")
            b.append("    lazy: false\n    proxies:\n")
            list(members)
        }
        // Business groups: select groups switch instantly; their members use the
        // same url-test/fallback groups, so a network change only re-tests those.
        val base = listOf(TARGET, AUTO, FALLBACK, BALANCE) + regions.keys.toList()
        fun service(name: String, proxies: List<String>) {
            b.append("  - name: ").append(q(name)).append("\n    type: select\n    proxies:\n")
            list(proxies)
        }
        service(AI, base)
        service(STREAM, base)
        service(TELEGRAM, base)
        service(GAME, listOf("DIRECT") + base)
        service(APPLE, listOf("DIRECT") + base)
        service(MICROSOFT, listOf("DIRECT") + base)
        return b.toString()
    }

    private val BUILTIN_POLICIES = setOf("DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE")

    private fun groupNamesIn(yaml: String): Set<String> {
        val section = yaml.substringAfter("proxy-groups:", "")
        if (section.isBlank()) return emptySet()
        val end = Regex("""(?m)^[A-Za-z0-9_-]+:""").find(section)?.range?.first ?: section.length
        val body = section.substring(0, end)
        return Regex("""(?m)^\s*-\s*(?:\{\s*)?name:\s*([^,\n}]+)""")
            .findAll(body)
            .map { Yaml.unquote(it.groupValues[1].substringBefore(" #").trim()) }
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun customRules(
        raw: String,
        fallbackTarget: String? = null,
        knownGroups: Set<String>? = null
    ): List<String> = raw.lineSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .map { line -> remapMissingRuleTarget(line, fallbackTarget, knownGroups) }
        .toList()

    /**
     * Prevents saved custom rules from breaking validation when switching between
     * profiles that use different main selector group names (e.g. "Proxy" vs "🚀 节点选择").
     */
    private fun remapMissingRuleTarget(
        line: String,
        fallbackTarget: String?,
        knownGroups: Set<String>?
    ): String {
        if (fallbackTarget.isNullOrBlank() || knownGroups.isNullOrEmpty()) return line
        val parts = line.split(',')
        if (parts.size < 3) return line
        val type = parts[0].trim()
        if (type.equals("MATCH", ignoreCase = true)) return line
        val policy = parts[2].trim()
        if (policy.isBlank() || policy.uppercase() in BUILTIN_POLICIES || policy in knownGroups) return line
        return buildString {
            append(parts[0]).append(',').append(parts[1]).append(',').append(fallbackTarget)
            for (i in 3 until parts.size) append(',').append(parts[i])
        }
    }

    // ---------------------------------------------------------------- public

    private fun buildConfig(rawNodes: List<Node>, s: ProxySettings): String {
        val nodes = dedupe(rawNodes)
        val b = StringBuilder()
        b.append(header(s)).append("\n")
        if (nodes.isEmpty()) {
            b.append("proxies: []\nproxy-groups: []\n")
            b.append("rules:\n")
            if (!s.ipv6) b.append("  - IP-CIDR6,::/0,REJECT\n")
            b.append("  - MATCH,DIRECT\n")
            return b.toString()
        }
        b.append("proxies:\n")
        nodes.forEach { b.append(it.block).append("\n") }
        val groupsYaml = groupsFor(nodes, s)
        b.append(groupsYaml)
        if (s.adBlock && s.adSources.isNotEmpty()) b.append(providerBlock(s))
        val knownGroups = groupNamesIn(groupsYaml) + nodes.map { it.name }
        b.append(rulesBlock(s, TARGET, knownGroups))
        return b.toString()
    }

    fun defaultConfig(s: ProxySettings): String = buildConfig(emptyList(), s)

    /** One profile -> runnable config. Imported configs keep their own rules. */
    fun compose(raw: String, s: ProxySettings): String {
        val text = ShareLinks.expand(raw.removePrefix("\uFEFF")).removePrefix("\uFEFF")
        val isLinks = ShareLinks.looksLikeLinks(text)
        val nodes = if (isLinks) nodesOf(text) else nodesOf(text)
        if (isLinks) return buildConfig(dedupe(nodes), s)
        if (!Yaml.hasProxies(text) && nodes.isEmpty()) {
            // Provider-only configs still need the same managed rule pipeline. Keeping
            // the original nodes/providers does not make custom, IPv6, or ad rules optional.
            var stripped = withProviders(Yaml.stripManaged(text).trim(), s)
            val target = mainTarget(stripped)
            val knownGroups = groupNamesIn(stripped)
            val playCdn = if (target != null) playCdnRules(target) else emptyList()
            val ipv6Reject = if (!s.ipv6) listOf("IP-CIDR6,::/0,REJECT") else emptyList()
            val top = customRules(s.customRulesTop, target, knownGroups) + playCdn + adProviderRules(s) + adRules(s) + ipv6Reject
            if (top.isNotEmpty()) stripped = Yaml.insertRules(stripped, top)
            val bottom = customRules(s.customRulesBottom, target, knownGroups)
            if (bottom.isNotEmpty()) stripped = Yaml.appendRules(stripped, bottom)
            return header(s) + "\n" + stripped + "\n"
        }
        if (nodes.isEmpty()) return buildConfig(emptyList(), s)
        val hasGroups = Regex("(?m)^proxy-groups:").containsMatchIn(text)
        if (!hasGroups) {
            // no strategy groups: rebuild from parsed nodes so names stay consistent
            return buildConfig(nodes, s)
        }
        var stripped = withProviders(Yaml.stripManaged(text).trim(), s)
        val smart = mutableListOf<String>()
        val target = mainTarget(stripped)
        val knownGroups = groupNamesIn(stripped) + nodes.map { it.name }
        val playCdn = if (target != null) playCdnRules(target) else emptyList()
        val ipv6Reject = if (!s.ipv6) listOf("IP-CIDR6,::/0,REJECT") else emptyList()
        if (target != null) {
            smart += "DOMAIN-SUFFIX,clientservices.googleapis.com," + target
            smart += "DOMAIN-SUFFIX,services.googleapis.cn," + target
            smart += "DOMAIN-SUFFIX,googleusercontent.com," + target
            smart += "DOMAIN-SUFFIX,ggpht.com," + target
            if (s.rulePreset == "smart") {
                smart += "GEOSITE,geolocation-!cn," + target
                smart += "GEOSITE,cn,DIRECT"
            }
        }
        val extraRules = customRules(s.customRulesTop, target, knownGroups) + playCdn + adProviderRules(s) + adRules(s) + ipv6Reject + privateDirectRules() + smart
        if (extraRules.isNotEmpty()) stripped = Yaml.insertRules(stripped, extraRules)
        val bottom = customRules(s.customRulesBottom, target, knownGroups)
        if (bottom.isNotEmpty()) stripped = Yaml.appendRules(stripped, bottom)
        return header(s) + "\n" + stripped + "\n"
    }

    /** Merge every source into one deduplicated config with region groups. */
    fun merge(sources: List<String>, s: ProxySettings): String {
        val keys = s.mergeFilter.split(",", "，", " ", "\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val all = sources.filter { it.isNotBlank() }
            .flatMap { nodesOf(ShareLinks.expand(it)) }
            .filterNot { isJunkNode(it.name) }
            .filterNot { node -> keys.any { node.name.contains(it, ignoreCase = true) } }
        return buildConfig(dedupe(all), s)
    }

    /** Extract just the display names, used for "整合前" previews. */
    fun nodeNames(raw: String): List<String> = nodesOf(ShareLinks.expand(raw)).map { it.name }
}