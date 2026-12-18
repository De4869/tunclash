package com.mihomo.tproxy.core

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Result of evaluating the active proxy node after consecutive dial errors. */
sealed class FailoverOutcome {
    data class NoOp(val reason: String) : FailoverOutcome()
    data class Switched(
        val group: String,
        val fromNode: String,
        val toNode: String,
        val delayMs: Int,
        val closedConnections: Int
    ) : FailoverOutcome()
    data class GroupReprobed(val group: String, val toLeaf: String) : FailoverOutcome()
    data class AllNodesDeadNeedsSubRefresh(val group: String) : FailoverOutcome()
}

/**
 * Passive-trigger smart node failover engine.
 *
 * Triggered only when `ctl.sh netwatch` observes repeated proxy dial errors while the device is
 * online and settled. Double-verifies the active leaf node before switching, filters out airport
 * info/metadata banners, prefers the fastest healthy node in the same region, closes only
 * connections bound to the broken node (leaving DIRECT domestic apps untouched), and requests an
 * emergency subscription refresh when all nodes fail while direct internet is alive.
 */
object NodeFailover {

    private val AUTO_GROUP_TYPES = setOf("URLTest", "Fallback", "LoadBalance")
    private val NON_PROXY_NAMES = setOf("DIRECT", "REJECT", "COMPATIBLE", "PASS")

    private val INFO_NODE_RE = Regex(
        "(剩余流量|距离下次|套餐|到期|官网|网址|建议每日|更新订阅|有超时|重置|过期|客服|失联|公告|教程|倍率说明|电报群|traffic|expire|reset|website|subscribe)",
        RegexOption.IGNORE_CASE
    )

    private val REGION_PATTERNS: List<Pair<String, Regex>> = listOf(
        "HK" to Regex("🇭🇰|香港|\\bHKT?\\b|\\bHKBN\\b|Hong\\s*Kong", RegexOption.IGNORE_CASE),
        "TW" to Regex("🇹🇼|台湾|臺灣|\\bTW\\b|Taiwan", RegexOption.IGNORE_CASE),
        "JP" to Regex("🇯🇵|日本|东京|大阪|樱花|软银|\\bJP\\b|Japan|Tokyo|Osaka", RegexOption.IGNORE_CASE),
        "SG" to Regex("🇸🇬|新加坡|狮城|\\bSG\\b|Singapore", RegexOption.IGNORE_CASE),
        "US" to Regex("🇺🇸|美国|美國|洛杉矶|圣何塞|西雅图|盐湖城|凤凰城|\\bUS\\b|United\\s*States|America", RegexOption.IGNORE_CASE),
        "KR" to Regex("🇰🇷|韩国|韓國|首尔|\\bKR\\b|Korea|Seoul", RegexOption.IGNORE_CASE),
        "UK" to Regex("🇬🇧|英国|英國|伦敦|\\bUK\\b|\\bGB\\b|London|Britain", RegexOption.IGNORE_CASE),
        "DE" to Regex("🇩🇪|德国|德國|法兰克福|\\bDE\\b|Germany|Frankfurt", RegexOption.IGNORE_CASE),
        "FR" to Regex("🇫🇷|法国|法國|巴黎|\\bFR\\b|France|Paris", RegexOption.IGNORE_CASE),
        "NL" to Regex("🇳🇱|荷兰|荷蘭|阿姆斯特丹|\\bNL\\b|Netherlands|Amsterdam", RegexOption.IGNORE_CASE),
        "MO" to Regex("🇲🇴|澳门|澳門|\\bMO\\b|Macau", RegexOption.IGNORE_CASE),
        "TH" to Regex("🇹🇭|泰国|泰國|曼谷|\\bTH\\b|Thailand|Bangkok", RegexOption.IGNORE_CASE),
        "VN" to Regex("🇻🇳|越南|\\bVN\\b|Vietnam", RegexOption.IGNORE_CASE),
        "CA" to Regex("🇨🇦|加拿大|\\bCA\\b|Canada", RegexOption.IGNORE_CASE),
        "AU" to Regex("🇦🇺|澳大利亚|澳洲|\\bAU\\b|Australia", RegexOption.IGNORE_CASE)
    )

    internal fun isInfoNode(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return true
        if (trimmed.uppercase() in NON_PROXY_NAMES) return true
        return INFO_NODE_RE.containsMatchIn(trimmed)
    }

    internal fun extractRegionKey(name: String): String? =
        REGION_PATTERNS.firstOrNull { (_, re) -> re.containsMatchIn(name) }?.first

    /**
     * Picks the best healthy replacement node from [delays].
     * Prefers the fastest healthy node in the same region as [currentName] when its latency is
     * reasonable (`<= min(800, bestOverall * 2 + 150)`), otherwise falls back to the fastest
     * healthy node overall.
     */
    internal fun selectBestCandidate(
        currentName: String,
        delays: Map<String, Int>,
        groupNames: Set<String>
    ): Pair<String, Int>? {
        val valid = delays.entries.filter { (name, delay) ->
            name != currentName &&
                name !in groupNames &&
                !isInfoNode(name) &&
                delay in 1..5000
        }
        if (valid.isEmpty()) return null
        val bestOverall = valid.minByOrNull { it.value } ?: return null
        val currentRegion = extractRegionKey(currentName)
        if (currentRegion != null) {
            val sameRegionBest = valid
                .filter { extractRegionKey(it.key) == currentRegion }
                .minByOrNull { it.value }
            val threshold = minOf(800, bestOverall.value * 2 + 150)
            if (sameRegionBest != null && sameRegionBest.value <= threshold) {
                return sameRegionBest.key to sameRegionBest.value
            }
        }
        return bestOverall.key to bestOverall.value
    }

    internal fun findMainSelectorGroup(proxies: JSONObject): String? {
        proxies.optJSONObject(ConfigComposer.TARGET)?.let { obj ->
            if (obj.optString("type") == "Selector" && (obj.optJSONArray("all")?.length() ?: 0) >= 2) {
                return ConfigComposer.TARGET
            }
        }
        val keys = proxies.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            if (name == "GLOBAL") continue
            val obj = proxies.optJSONObject(name) ?: continue
            if (obj.optString("type") == "Selector" && (obj.optJSONArray("all")?.length() ?: 0) >= 2) {
                return name
            }
        }
        return null
    }

    internal fun groupNamesOf(proxies: JSONObject): Set<String> {
        val out = mutableSetOf<String>()
        val keys = proxies.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            val obj = proxies.optJSONObject(name) ?: continue
            if (obj.optJSONArray("all") != null) out += name
        }
        return out
    }

    internal fun resolveLeaf(proxies: JSONObject, startGroup: String): Pair<String, String> {
        val immediate = proxies.optJSONObject(startGroup)?.optString("now").orEmpty()
        if (immediate.isBlank()) return "" to ""
        var cur = immediate
        repeat(5) {
            val obj = proxies.optJSONObject(cur) ?: return immediate to cur
            val next = obj.optString("now")
            if (next.isBlank() || next == cur || obj.optJSONArray("all") == null) {
                return immediate to cur
            }
            cur = next
        }
        return immediate to cur
    }

    private fun parseDelayMap(body: JSONObject?): Map<String, Int> {
        if (body == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = body.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val d = body.optInt(k, 0)
            if (d > 0) out[k] = d
        }
        return out
    }

    /** Closes only active connections whose proxy chain traverses any name in [brokenNames]. */
    internal fun closeBrokenConnections(api: MihomoApi, brokenNames: Set<String>): Int {
        val targets = brokenNames.filter { it.isNotBlank() }.toSet()
        if (targets.isEmpty()) return 0
        val arr = api.connections()?.optJSONArray("connections") ?: return 0
        var closed = 0
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            val chains = item.optJSONArray("chains") ?: continue
            var matched = false
            for (j in 0 until chains.length()) {
                if (chains.optString(j) in targets) {
                    matched = true
                    break
                }
            }
            if (matched && api.closeConnection(id)) closed++
        }
        return closed
    }

    private fun defaultDirectProbe(): Boolean {
        val urls = listOf(
            "https://connect.rom.miui.com/generate_204",
            "https://www.baidu.com"
        )
        for (u in urls) {
            val ok = runCatching {
                val c = URL(u).openConnection() as HttpURLConnection
                c.requestMethod = "HEAD"
                c.connectTimeout = 3000
                c.readTimeout = 3000
                c.instanceFollowRedirects = false
                try {
                    c.responseCode in 200..399
                } finally {
                    c.disconnect()
                }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    /**
     * Evaluates whether the currently active node is broken and recovers cleanly.
     * All probe timeouts are tightly bounded so BroadcastReceiver invocations stay well below ANR.
     */
    fun evaluateAndRecover(
        api: MihomoApi,
        allowSubRefreshCheck: Boolean = true,
        directProbe: () -> Boolean = ::defaultDirectProbe
    ): FailoverOutcome {
        val cfg = api.configs() ?: return FailoverOutcome.NoOp("api_unavailable")
        if (cfg.optString("mode") == "direct") return FailoverOutcome.NoOp("direct_mode")
        val proxies = api.proxies()?.optJSONObject("proxies") ?: return FailoverOutcome.NoOp("no_proxies")
        val mainGroup = findMainSelectorGroup(proxies) ?: return FailoverOutcome.NoOp("no_selector_group")
        val (currentSelection, currentLeaf) = resolveLeaf(proxies, mainGroup)
        if (currentSelection.isBlank() || currentSelection.uppercase() in NON_PROXY_NAMES) {
            return FailoverOutcome.NoOp("direct_or_reject")
        }
        if (currentLeaf.isBlank() || currentLeaf.uppercase() in NON_PROXY_NAMES) {
            return FailoverOutcome.NoOp("direct_leaf")
        }

        // Double-probe the active leaf so a single target-site timeout never causes a false switch,
        // while both dead nodes (0% success) and flaky lossy nodes fail at least one of two probes.
        val probe1 = api.delay(currentLeaf, timeoutMs = 2200)
        if (probe1 in 1..2200) {
            runCatching { Thread.sleep(300) }
            val probe2 = api.delay(currentLeaf, timeoutMs = 2200)
            if (probe2 in 1..2200) {
                return FailoverOutcome.NoOp("current_node_healthy")
            }
        }

        val groupNames = groupNamesOf(proxies)
        val selObj = proxies.optJSONObject(currentSelection)
        val selType = selObj?.optString("type").orEmpty()
        if (selType in AUTO_GROUP_TYPES) {
            val res = api.groupDelayResult(currentSelection, timeoutMs = 2800)
            val delays = parseDelayMap(res?.takeIf { it.ok }?.body)
            val bestInAuto = selectBestCandidate("", delays, groupNames)
            if (bestInAuto != null) {
                val updated = api.proxies()?.optJSONObject("proxies")
                val newLeaf = updated?.let { resolveLeaf(it, mainGroup).second }.orEmpty()
                    .ifBlank { bestInAuto.first }
                closeBrokenConnections(api, setOf(currentLeaf))
                return FailoverOutcome.GroupReprobed(currentSelection, newLeaf)
            }
            if (allowSubRefreshCheck && directProbe()) {
                return FailoverOutcome.AllNodesDeadNeedsSubRefresh(mainGroup)
            }
            return FailoverOutcome.NoOp("upstream_offline")
        }

        // Manual node selection: probe all candidates in mainGroup concurrently via Mihomo.
        val res = api.groupDelayResult(mainGroup, timeoutMs = 2800)
        val delays = parseDelayMap(res?.takeIf { it.ok }?.body)
        val best = selectBestCandidate(currentSelection, delays, groupNames)
        if (best != null) {
            val (toNode, delayMs) = best
            if (api.select(mainGroup, toNode)) {
                val closed = closeBrokenConnections(api, setOf(currentSelection, currentLeaf))
                return FailoverOutcome.Switched(
                    group = mainGroup,
                    fromNode = currentSelection,
                    toNode = toNode,
                    delayMs = delayMs,
                    closedConnections = closed
                )
            }
            return FailoverOutcome.NoOp("select_failed")
        }

        // Zero healthy replacement nodes in the entire group: verify direct internet before
        // requesting an emergency subscription refresh.
        if (allowSubRefreshCheck && directProbe()) {
            return FailoverOutcome.AllNodesDeadNeedsSubRefresh(mainGroup)
        }
        return FailoverOutcome.NoOp("no_healthy_candidate")
    }

    /** Picks and activates the fastest healthy non-info node after an emergency subscription refresh. */
    fun pickFastestAfterSubUpdate(api: MihomoApi): Pair<String, Int>? {
        val proxies = api.proxies()?.optJSONObject("proxies") ?: return null
        val mainGroup = findMainSelectorGroup(proxies) ?: return null
        val res = api.groupDelayResult(mainGroup, timeoutMs = 3500)
        val delays = parseDelayMap(res?.takeIf { it.ok }?.body)
        val best = selectBestCandidate("", delays, groupNamesOf(proxies)) ?: return null
        return if (api.select(mainGroup, best.first)) best else null
    }
}
