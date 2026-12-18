package com.mihomo.tproxy

import com.mihomo.tproxy.core.NetworkSnapshot
import com.mihomo.tproxy.core.NetworkSwitchDebouncer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class NetworkMonitorTest {

    @Test
    fun initialCallbackIgnoredAndRapidFlapsDebouncedIntoSingleSwitch() = runBlocking {
        val fired = CopyOnWriteArrayList<NetworkSnapshot>()
        val debouncer = NetworkSwitchDebouncer(this, debounceMs = 120L) { snap ->
            fired += snap
        }

        // Initial registration callback should NOT trigger a reset
        debouncer.onNetworkChanged(NetworkSnapshot("1|Wi-Fi|wlan0|192.168.1.2", "Wi-Fi"))
        delay(200)
        assertEquals(0, fired.size)

        // Rapid burst during Wi-Fi -> Cellular handoff
        debouncer.onNetworkChanged(NetworkSnapshot("2|蜂窝网络|rmnet_data0|", "蜂窝网络"))
        delay(40)
        debouncer.onNetworkChanged(NetworkSnapshot("2|蜂窝网络|rmnet_data0|10.1.2.3", "蜂窝网络"))
        delay(220)
        assertEquals(1, fired.size)
        assertEquals("蜂窝网络", fired[0].transportLabel)

        // Duplicate callback with same fingerprint must be ignored
        debouncer.onNetworkChanged(NetworkSnapshot("2|蜂窝网络|rmnet_data0|10.1.2.3", "蜂窝网络"))
        delay(200)
        assertEquals(1, fired.size)

        // Brief drop followed by returning to the same Wi-Fi must still recover
        debouncer.onNetworkLost()
        debouncer.onNetworkChanged(NetworkSnapshot("2|蜂窝网络|rmnet_data0|10.1.2.3", "蜂窝网络"))
        delay(200)
        assertEquals(2, fired.size)
        org.junit.Assert.assertFalse(fired[0].afterDrop)
        org.junit.Assert.assertTrue(fired[1].afterDrop)
    }

    @Test
    fun statefulTransportDetectionMatchesQuicAndIgnoresPlainTcp() {
        val proxies = org.json.JSONObject(
            """
            {
              "GLOBAL": {"type": "Selector", "now": "DIRECT", "all": ["DIRECT"]},
              "雪山·Link": {"type": "Selector", "now": "自动选择", "all": ["自动选择", "Hy2Node"]},
              "自动选择": {"type": "URLTest", "now": "Hy2Node", "all": ["Hy2Node", "SsNode"]},
              "Hy2Node": {"type": "Hysteria2"},
              "SsNode": {"type": "Shadowsocks"}
            }
            """.trimIndent()
        )
        assertEquals("Hysteria2", com.mihomo.tproxy.core.NetworkRecovery.activeLeafType(proxies))
        org.junit.Assert.assertTrue(com.mihomo.tproxy.core.NetworkRecovery.isStatefulTransport("Hysteria2"))
        org.junit.Assert.assertTrue(com.mihomo.tproxy.core.NetworkRecovery.isStatefulTransport("TUIC"))
        org.junit.Assert.assertTrue(com.mihomo.tproxy.core.NetworkRecovery.isStatefulTransport("WireGuard"))
        org.junit.Assert.assertFalse(com.mihomo.tproxy.core.NetworkRecovery.isStatefulTransport("Shadowsocks"))
        org.junit.Assert.assertFalse(com.mihomo.tproxy.core.NetworkRecovery.isStatefulTransport("Vless"))
        org.junit.Assert.assertFalse(com.mihomo.tproxy.core.NetworkRecovery.isStatefulTransport("Trojan"))
    }

    @Test
    fun isPhysicalUplinkRejectsNumericTableIdsAndVirtualDevices() {
        val valid = listOf("wlan0", "wlan1", "rmnet_data0", "rmnet_data7", "ccmni0", "eth0", "pdp0", "v4-rmnet_data7")
        val invalid = listOf("", "1024", "1032", "0", "mihomo0", "lo", "tun0", "utun0", "dummy0", "abd_dns", "rndis0", "ncm0", "swlan0", "wlan0_local", "local_network", "bt-pan")
        valid.forEach { iface ->
            org.junit.Assert.assertTrue("expected valid uplink: $iface", com.mihomo.tproxy.core.NetworkRecovery.isPhysicalUplink(iface))
        }
        invalid.forEach { iface ->
            org.junit.Assert.assertFalse("expected rejected uplink: $iface", com.mihomo.tproxy.core.NetworkRecovery.isPhysicalUplink(iface))
        }
    }

    @Test
    fun markRoutingRecoveryClearsStalePinDeduplicatesAndFallsBackWhenUnmarked() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val liveInterface = java.util.concurrent.atomic.AtomicReference("wlan0")
        val liveRoutingMark = java.util.concurrent.atomic.AtomicInteger(
            com.mihomo.tproxy.core.NetworkRecovery.SELF_ROUTING_MARK
        )
        val server = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        val worker = Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    sock.use { s ->
                        val reader = java.io.BufferedReader(java.io.InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        val parts = reqLine.split(' ')
                        val method = parts.getOrElse(0) { "" }
                        val path = parts.getOrElse(1) { "" }.substringBefore('?')
                        var contentLen = 0
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                            if (h.lowercase().startsWith("content-length:")) {
                                contentLen = h.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val body = if (contentLen > 0) {
                            val buf = CharArray(contentLen)
                            var off = 0
                            while (off < contentLen) {
                                val r = reader.read(buf, off, contentLen - off)
                                if (r < 0) break
                                off += r
                            }
                            String(buf, 0, off)
                        } else ""
                        requests += "$method $path $body".trim()
                        val (code, resp) = when {
                            method == "GET" && path == "/configs" ->
                                200 to """{"mode":"rule","interface-name":"${liveInterface.get()}","routing-mark":${liveRoutingMark.get()}}"""
                            method == "PATCH" && path == "/configs" -> {
                                val m = Regex("\"interface-name\"\\s*:\\s*\"([^\"]*)\"").find(body)
                                if (m != null) liveInterface.set(m.groupValues[1])
                                204 to ""
                            }
                            method == "GET" && path == "/proxies" ->
                                200 to """{"proxies":{"GLOBAL":{"type":"Selector","now":"DIRECT","all":["DIRECT"]}}}"""
                            method == "DELETE" && path == "/connections" -> 204 to ""
                            method == "POST" && path == "/cache/dns/flush" -> 204 to ""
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
            val api = com.mihomo.tproxy.core.MihomoApi(secret = "s", port = server.localPort)

            // 1. Mark routing with stale interface-name="wlan0" clears pin to "" and flushes.
            val r1 = com.mihomo.tproxy.core.NetworkRecovery.recover(
                api = api,
                transportLabel = "蜂窝网络",
                interfaceName = "rmnet_data4",
                lastHandledToken = "wlan0|192.168.1.2",
                uplinkToken = "rmnet_data4|10.1.2.3",
                markRouting = true
            )
            org.junit.Assert.assertFalse(r1.alreadyHandled)
            org.junit.Assert.assertTrue(r1.reboundInterface)
            org.junit.Assert.assertTrue(r1.closedConnections)
            org.junit.Assert.assertTrue(r1.flushedDns)
            assertEquals("", liveInterface.get())

            // 2. Same uplink already handled by netwatch -> skip duplicate drops completely.
            requests.clear()
            val r2 = com.mihomo.tproxy.core.NetworkRecovery.recover(
                api = api,
                transportLabel = "蜂窝网络",
                interfaceName = "rmnet_data4",
                lastHandledToken = "rmnet_data4|10.1.2.3",
                uplinkToken = "rmnet_data4|10.1.2.3",
                markRouting = true
            )
            org.junit.Assert.assertTrue(r2.alreadyHandled)
            org.junit.Assert.assertFalse(requests.any { it.startsWith("DELETE /connections") })

            // 3. New network with empty liveInterface & null lastHandledToken -> still flushes without redundant PATCH.
            requests.clear()
            val r3 = com.mihomo.tproxy.core.NetworkRecovery.recover(
                api = api,
                transportLabel = "Wi-Fi",
                interfaceName = "wlan0",
                lastHandledToken = null,
                uplinkToken = "wlan0|192.168.1.9",
                markRouting = true
            )
            org.junit.Assert.assertFalse(r3.alreadyHandled)
            org.junit.Assert.assertTrue(r3.reboundInterface)
            org.junit.Assert.assertTrue(r3.closedConnections)
            org.junit.Assert.assertFalse(requests.any { it.startsWith("PATCH /configs") })

            // 4. Fallback when routing-mark is absent -> pins physical uplink explicitly.
            liveRoutingMark.set(0)
            requests.clear()
            val r4 = com.mihomo.tproxy.core.NetworkRecovery.recover(
                api = api,
                transportLabel = "蜂窝网络",
                interfaceName = "rmnet_data7",
                lastHandledToken = "wlan0|192.168.1.9",
                uplinkToken = "rmnet_data7|10.2.3.4",
                markRouting = true
            )
            org.junit.Assert.assertFalse(r4.alreadyHandled)
            org.junit.Assert.assertTrue(r4.reboundInterface)
            assertEquals("rmnet_data7", liveInterface.get())
        } finally {
            runCatching { server.close() }
            worker.join(1000)
        }
    }
}
