package com.mihomo.tproxy

import com.mihomo.tproxy.core.FailoverOutcome
import com.mihomo.tproxy.core.MihomoApi
import com.mihomo.tproxy.core.NodeFailover
import com.mihomo.tproxy.data.SettingsRepository
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class NodeFailoverTest {

    @Test
    fun filtersInfoBannersAndPrefersFastestSameRegionNode() {
        assertTrue(NodeFailover.isInfoNode("剩余流量：165.52 GB"))
        assertTrue(NodeFailover.isInfoNode("距离下次重置剩余：8 天"))
        assertTrue(NodeFailover.isInfoNode("套餐到期：2027-08-25"))
        assertTrue(NodeFailover.isInfoNode("🔄建议每日更新订阅"))
        assertTrue(NodeFailover.isInfoNode("🛠️有超时请重启网络"))
        assertTrue(NodeFailover.isInfoNode("DIRECT"))
        assertFalse(NodeFailover.isInfoNode("🇭🇰香港HKT|专线住宅2"))
        assertFalse(NodeFailover.isInfoNode("🇯🇵日本·三网|SAK-1"))

        val delays = mapOf(
            "剩余流量：165.52 GB" to 12,
            "自动选择" to 50,
            "🇭🇰香港HKT|专线住宅1" to 40,
            "🇭🇰香港HKT|专线住宅2" to 92,
            "🇯🇵日本·三网|SAK-1" to 78,
            "🇺🇸美·洛杉矶|专线-DS1" to 180
        )
        val groups = setOf("雪山·Link", "自动选择", "故障转移")

        // Failing over from HK node prefers healthy HK node (92ms) over slightly faster JP (78ms).
        val sameRegion = NodeFailover.selectBestCandidate("🇭🇰香港HKT|专线住宅1", delays, groups)
        assertEquals("🇭🇰香港HKT|专线住宅2" to 92, sameRegion)

        // When same-region nodes are way too slow, falls back to fastest overall healthy node.
        val slowSameRegion = mapOf(
            "🇭🇰香港HKT|专线住宅2" to 950,
            "🇯🇵日本·三网|SAK-1" to 85
        )
        val fallback = NodeFailover.selectBestCandidate("🇭🇰香港HKT|专线住宅1", slowSameRegion, groups)
        assertEquals("🇯🇵日本·三网|SAK-1" to 85, fallback)

        // When only info nodes remain, returns null.
        val onlyInfo = mapOf("剩余流量：165.52 GB" to 15, "DIRECT" to 5)
        assertNull(NodeFailover.selectBestCandidate("🇭🇰香港HKT|专线住宅1", onlyInfo, groups))
    }

    @Test
    fun evaluateAndRecoverSwitchesDeadNodeClosesOnlyBrokenConnectionsAndTriggersSubRefresh() {
        val requests = CopyOnWriteArrayList<String>()
        val selected = AtomicReference("🇭🇰香港HKT|专线住宅1")
        val mode = AtomicReference("rule")
        val activeNodeDelay = AtomicReference(0) // 0 = timeout
        val groupDelaysJson = AtomicReference(
            """{"剩余流量：165.52 GB":10,"🇭🇰香港HKT|专线住宅2":81,"🇯🇵日本·三网|SAK-1":75}"""
        )
        val closedIds = CopyOnWriteArrayList<String>()

        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val worker = Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    sock.use { s ->
                        val rawIn = java.io.BufferedInputStream(s.getInputStream())
                        fun readHeaderLine(): String? {
                            val baos = java.io.ByteArrayOutputStream()
                            var prev = -1
                            while (true) {
                                val b = rawIn.read()
                                if (b == -1) return if (baos.size() == 0) null else baos.toString("ISO-8859-1")
                                if (b == '\n'.code) {
                                    val bytes = baos.toByteArray()
                                    val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                                    return String(bytes, 0, len, Charsets.ISO_8859_1)
                                }
                                baos.write(b)
                                prev = b
                            }
                        }
                        val reqLine = readHeaderLine() ?: return@use
                        val parts = reqLine.split(' ')
                        val method = parts.getOrElse(0) { "" }
                        val rawPath = parts.getOrElse(1) { "" }
                        val path = rawPath.substringBefore('?')
                        var contentLen = 0
                        while (true) {
                            val h = readHeaderLine() ?: break
                            if (h.isEmpty()) break
                            if (h.lowercase().startsWith("content-length:")) {
                                contentLen = h.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val body = if (contentLen > 0) {
                            val buf = ByteArray(contentLen)
                            var off = 0
                            while (off < contentLen) {
                                val r = rawIn.read(buf, off, contentLen - off)
                                if (r < 0) break
                                off += r
                            }
                            String(buf, 0, off, Charsets.UTF_8)
                        } else ""
                        requests += "$method $path $body".trim()
                        val (code, resp) = when {
                            method == "GET" && path == "/configs" ->
                                200 to """{"mode":"${mode.get()}"}"""
                            method == "GET" && path == "/proxies" ->
                                200 to """{
                                  "proxies": {
                                    "GLOBAL": {"type":"Selector","now":"DIRECT","all":["DIRECT"]},
                                    "雪山·Link": {"type":"Selector","now":"${selected.get()}","all":["自动选择","剩余流量：165.52 GB","🇭🇰香港HKT|专线住宅1","🇭🇰香港HKT|专线住宅2","🇯🇵日本·三网|SAK-1"]},
                                    "自动选择": {"type":"URLTest","now":"🇭🇰香港HKT|专线住宅2","all":["🇭🇰香港HKT|专线住宅1","🇭🇰香港HKT|专线住宅2"]},
                                    "🇭🇰香港HKT|专线住宅1": {"type":"Vless"},
                                    "🇭🇰香港HKT|专线住宅2": {"type":"Hysteria2"},
                                    "🇯🇵日本·三网|SAK-1": {"type":"Hysteria2"}
                                  }
                                }"""
                            method == "GET" && path.startsWith("/proxies/") && path.endsWith("/delay") -> {
                                val d = activeNodeDelay.get()
                                if (d > 0) 200 to """{"delay":$d}""" else 504 to """{"message":"timeout"}"""
                            }
                            method == "GET" && path.startsWith("/group/") && path.endsWith("/delay") -> {
                                val g = groupDelaysJson.get()
                                if (g.isNotBlank()) 200 to g else 504 to """{"message":"all timed out"}"""
                            }
                            method == "PUT" && path.startsWith("/proxies/") -> {
                                val m = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(body)
                                if (m != null) selected.set(m.groupValues[1])
                                204 to ""
                            }
                            method == "GET" && path == "/connections" ->
                                200 to """{
                                  "connections": [
                                    {"id":"proxy-conn-1","chains":["🇭🇰香港HKT|专线住宅1","雪山·Link"]},
                                    {"id":"wechat-direct-2","chains":["DIRECT"]}
                                  ]
                                }"""
                            method == "DELETE" && path.startsWith("/connections/") -> {
                                closedIds += path.substringAfter("/connections/")
                                204 to ""
                            }
                            else -> 200 to "{}"
                        }
                        val payload = resp.toByteArray(Charsets.UTF_8)
                        val out = s.getOutputStream()
                        val status = if (code == 204) "204 No Content" else "$code OK"
                        out.write(
                            ("HTTP/1.1 $status\r\nContent-Type: application/json\r\n" +
                                "Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                        )
                        if (payload.isNotEmpty()) out.write(payload)
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val api = MihomoApi(secret = "s", port = server.localPort)

            // 1. Healthy node -> NoOp, zero switches.
            activeNodeDelay.set(85)
            val rHealthy = NodeFailover.evaluateAndRecover(api, directProbe = { true })
            assertEquals(FailoverOutcome.NoOp("current_node_healthy"), rHealthy)
            assertEquals("🇭🇰香港HKT|专线住宅1", selected.get())

            // 2. Dead node -> switches to same-region HK2, closes ONLY proxy-conn-1, keeps WeChat DIRECT untouched!
            activeNodeDelay.set(0)
            closedIds.clear()
            val rSwitched = NodeFailover.evaluateAndRecover(api, directProbe = { true })
            assertTrue(rSwitched is FailoverOutcome.Switched)
            val sw = rSwitched as FailoverOutcome.Switched
            assertEquals("🇭🇰香港HKT|专线住宅2", sw.toNode)
            assertEquals(81, sw.delayMs)
            assertEquals(1, sw.closedConnections)
            assertEquals(listOf("proxy-conn-1"), closedIds.toList())
            assertEquals("🇭🇰香港HKT|专线住宅2", selected.get())

            // 3. All nodes dead + direct internet alive -> triggers emergency subscription refresh.
            groupDelaysJson.set("")
            val rAllDead = NodeFailover.evaluateAndRecover(api, directProbe = { true })
            assertTrue(rAllDead is FailoverOutcome.AllNodesDeadNeedsSubRefresh)

            // 4. All nodes dead + phone offline -> NoOp, never thrashes subscriptions.
            val rOffline = NodeFailover.evaluateAndRecover(api, directProbe = { false })
            assertEquals(FailoverOutcome.NoOp("no_healthy_candidate"), rOffline)
        } finally {
            runCatching { server.close() }
            worker.join(1000)
        }
    }

    @Test
    fun subscriptionStalenessAndSettingsDefaultsWorkAcrossUpgrades() {
        val now = 1_700_000_000_000L
        val freshUrl = Profile("1", "sub1", "url", "https://example.com/sub", "proxies: []", updatedAt = now - 2 * 3_600_000L)
        val staleUrl = Profile("2", "sub2", "url", "https://example.com/sub2", "proxies: []", updatedAt = now - 25 * 3_600_000L)
        val localOld = Profile("3", "local", "yaml", "", "proxies: []", updatedAt = now - 100 * 3_600_000L)

        assertFalse(SubAutoUpdateScheduler.isAnySubscriptionStale(listOf(freshUrl, localOld), 24, now))
        assertTrue(SubAutoUpdateScheduler.isAnySubscriptionStale(listOf(freshUrl, staleUrl), 24, now))
        assertFalse(SubAutoUpdateScheduler.isAnySubscriptionStale(listOf(staleUrl), 0, now))
        assertFalse(SubAutoUpdateScheduler.isAnySubscriptionStale(listOf(localOld), 12, now))

        // Legacy settings JSON without new keys defaults to subUpdateHours=24, autoFailover=true.
        val legacy = SettingsRepository.decodeSettings("""{"mode":"rule"}""", "sec")
        assertEquals(24, legacy.subUpdateHours)
        assertTrue(legacy.autoFailover)

        val custom = ProxySettings(subUpdateHours = 12, autoFailover = false, secret = "sec")
        val decoded = SettingsRepository.decodeSettings(SettingsRepository.encodeSettings(custom), "sec")
        assertEquals(12, decoded.subUpdateHours)
        assertFalse(decoded.autoFailover)
    }
}
