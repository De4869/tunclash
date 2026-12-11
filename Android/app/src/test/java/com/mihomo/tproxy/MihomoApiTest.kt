package com.mihomo.tproxy

import com.mihomo.tproxy.core.MihomoApi
import com.mihomo.tproxy.core.NetworkRecovery
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MihomoApiTest {

    private lateinit var server: ServerSocket
    private lateinit var api: MihomoApi
    private val requests = CopyOnWriteArrayList<String>()
    @Volatile
    private var currentInterfaceName = ""
    private val running = AtomicBoolean(true)
    private val pool = Executors.newCachedThreadPool()

    @Before
    fun setUp() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        pool.execute {
            while (running.get()) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                pool.execute {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        val parts = reqLine.split(" ")
                        val method = parts.getOrElse(0) { "" }
                        val rawTarget = parts.getOrElse(1) { "" }
                        val path = rawTarget.substringBefore("?")
                        var auth = ""
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                            if (h.startsWith("Authorization:", ignoreCase = true)) {
                                auth = h.substringAfter(":").trim()
                            }
                        }
                        requests += "$method $path|$auth"
                        val body = when {
                            method == "GET" && path == "/configs" -> """{"mode":"rule","interface-name":"$currentInterfaceName"}"""
                            method == "GET" && path == "/proxies" -> """
                                {
                                  "proxies": {
                                    "🚀 节点选择": {"type": "Selector", "all": ["♻️ 自动选择", "HK 01"], "now": "♻️ 自动选择"},
                                    "♻️ 自动选择": {"type": "URLTest", "all": ["HK 01", "JP 01"], "now": "HK 01"},
                                    "🔯 故障转移": {"type": "Fallback", "all": ["HK 01", "JP 01"], "now": "HK 01"},
                                    "HK 01": {"type": "Shadowsocks"}
                                  }
                                }
                            """.trimIndent()
                            method == "GET" && path == "/memory" -> """{"inuse": 25165824, "oslimit": 0}""" + "\n"
                            method == "GET" && path.startsWith("/group/") -> """{"HK 01": 42, "JP 01": 85}"""
                            else -> ""
                        }
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        val status = if (bytes.isEmpty()) "204 No Content" else "200 OK"
                        val head = buildString {
                            append("HTTP/1.1 $status\r\n")
                            if (bytes.isNotEmpty()) {
                                append("Content-Type: application/json\r\n")
                                append("Content-Length: ${bytes.size}\r\n")
                            }
                            append("Connection: close\r\n\r\n")
                        }
                        s.getOutputStream().apply {
                            write(head.toByteArray(Charsets.US_ASCII))
                            if (bytes.isNotEmpty()) write(bytes)
                            flush()
                        }
                    }
                }
            }
        }
        api = MihomoApi(secret = "unit-secret", port = server.localPort)
    }

    @After
    fun tearDown() {
        running.set(false)
        runCatching { server.close() }
        pool.shutdownNow()
    }

    @Test
    fun closeConnectionsAndFlushDnsUseExpectedMethodsAndAuth() {
        assertTrue(api.closeConnection("conn-42"))
        assertTrue(api.closeAllConnections())
        assertTrue(api.flushDnsCache())
        assertTrue(api.flushFakeIpCache())
        assertEquals(25165824L, api.memoryInUseBytes())
        assertEquals(
            listOf(
                "DELETE /connections/conn-42|Bearer unit-secret",
                "DELETE /connections|Bearer unit-secret",
                "POST /cache/dns/flush|Bearer unit-secret",
                "POST /cache/fakeip/flush|Bearer unit-secret",
                "GET /memory|Bearer unit-secret"
            ),
            requests.toList()
        )
    }

    @Test
    fun networkRecoveryRebindsInterfaceClosesConnectionsFlushesDnsAndProbesAutoGroups() = runBlocking {
        currentInterfaceName = "rmnet_data0"
        val result = NetworkRecovery.recover(api, transportLabel = "Wi-Fi", interfaceName = "wlan0", probeTimeoutMs = 1000)
        assertFalse(result.alreadyHandled)
        assertTrue(result.reboundInterface)
        assertTrue(result.closedConnections)
        assertTrue(result.flushedDns)
        assertEquals(1, result.probedGroups)
        assertEquals("Wi-Fi", result.transportLabel)
        assertEquals("wlan0", result.interfaceName)
        assertTrue(requests.any { it.startsWith("PATCH /configs") })
        assertTrue(requests.any { it.startsWith("DELETE /connections") })
        assertTrue(requests.any { it.startsWith("POST /cache/dns/flush") })
        assertEquals(1, requests.count { it.startsWith("GET /group/") })
    }

    @Test
    fun networkRecoverySkipsDuplicateDropWhenNetwatchAlreadyReboundInterface() = runBlocking {
        currentInterfaceName = "wlan0"
        val result = NetworkRecovery.recover(api, transportLabel = "Wi-Fi", interfaceName = "wlan0", probeTimeoutMs = 1000)
        assertTrue(result.alreadyHandled)
        assertFalse(result.reboundInterface)
        assertFalse(result.closedConnections)
        assertFalse(result.flushedDns)
        assertEquals(0, result.probedGroups)
        assertFalse(requests.any { it.startsWith("DELETE /connections") })
    }

    @Test
    fun networkRecoveryRunsWhenSameInterfaceIpChangesOrAfterDrop() = runBlocking {
        currentInterfaceName = "wlan0"
        val ipChanged = NetworkRecovery.recover(
            api = api,
            transportLabel = "Wi-Fi",
            interfaceName = "wlan0",
            probeTimeoutMs = 1000,
            lastHandledToken = "wlan0|192.168.1.2",
            uplinkToken = "wlan0|10.0.0.8"
        )
        assertFalse(ipChanged.alreadyHandled)
        assertTrue(ipChanged.closedConnections)
        assertTrue(ipChanged.flushedDns)

        requests.clear()
        val sameToken = NetworkRecovery.recover(
            api = api,
            transportLabel = "Wi-Fi",
            interfaceName = "wlan0",
            probeTimeoutMs = 1000,
            lastHandledToken = "wlan0|10.0.0.8",
            uplinkToken = "wlan0|10.0.0.8"
        )
        assertTrue(sameToken.alreadyHandled)
        assertFalse(requests.any { it.startsWith("DELETE /connections") })

        requests.clear()
        val afterDrop = NetworkRecovery.recover(
            api = api,
            transportLabel = "Wi-Fi",
            interfaceName = "wlan0",
            probeTimeoutMs = 1000,
            forceSameInterface = true,
            lastHandledToken = "wlan0|10.0.0.8",
            uplinkToken = "wlan0|10.0.0.8"
        )
        assertFalse(afterDrop.alreadyHandled)
        assertTrue(afterDrop.closedConnections)
    }
}
