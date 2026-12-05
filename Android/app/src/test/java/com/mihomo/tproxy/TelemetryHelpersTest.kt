package com.mihomo.tproxy

import com.mihomo.tproxy.model.formatNetworkSwitchBanner
import com.mihomo.tproxy.model.maskIpAddress
import com.mihomo.tproxy.model.parseConnectionsSnapshot
import com.mihomo.tproxy.ui.isTwoLetterIso
import com.mihomo.tproxy.ui.isoToFlagEmoji
import com.mihomo.tproxy.ui.normalizeFlagCode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelemetryHelpersTest {

    @Test
    fun formatNetworkSwitchBannerOmitsKernelInterfaceAndFormatsCleanChinese() {
        val cellular = formatNetworkSwitchBanner("蜂窝网络", 1240L)
        assertEquals("已切换至蜂窝网络 · 1.2s 重连", cellular)
        assertFalse(cellular.contains("rmnet"))

        val wifi = formatNetworkSwitchBanner("Wi-Fi", 420L)
        assertEquals("已切换至 Wi-Fi · 420ms 重连", wifi)
        assertFalse(wifi.contains("wlan"))
    }

    @Test
    fun maskIpAddressSupportsIpv4AndIpv6() {
        assertEquals("•••.•••.•••.•••", maskIpAddress("203.0.113.42"))
        assertEquals("••••:••••:••••:••••", maskIpAddress("2001:db8::1"))
        assertEquals("", maskIpAddress(""))
    }

    @Test
    fun parseConnectionsSnapshotCountsTcpUdpMemoryAndSortsByTraffic() {
        val json = JSONObject(
            """
            {
              "downloadTotal": 99999,
              "uploadTotal": 12345,
              "memory": 26214400,
              "connections": [
                {
                  "id": "c1",
                  "metadata": {
                    "network": "udp",
                    "host": "",
                    "destinationIP": "8.8.8.8",
                    "destinationPort": "443"
                  },
                  "upload": 100,
                  "download": 200,
                  "start": "2026-12-05T13:00:00Z",
                  "chains": ["DIRECT"],
                  "rule": "GEOIP",
                  "rulePayload": "CN"
                },
                {
                  "id": "c2",
                  "metadata": {
                    "network": "tcp",
                    "host": "www.google.com",
                    "destinationIP": "142.250.190.46",
                    "destinationPort": "443"
                  },
                  "upload": 2048,
                  "download": 8192,
                  "start": "2026-12-05T13:01:00Z",
                  "chains": ["日本·软银3", "雪山·Link"],
                  "rule": "GEOSITE",
                  "rulePayload": "google"
                }
              ]
            }
            """.trimIndent()
        )

        val snap = parseConnectionsSnapshot(json)
        assertEquals(2, snap.totalCount)
        assertEquals(1, snap.tcpCount)
        assertEquals(1, snap.udpCount)
        assertEquals(26214400L, snap.memoryBytes)
        // Highest traffic connection sorted first
        assertEquals("c2", snap.connections[0].id)
        assertEquals("www.google.com", snap.connections[0].displayHost)
        assertFalse(snap.connections[0].isDirect)
        assertEquals("日本·软银3", snap.connections[0].outboundNode)

        assertEquals("c1", snap.connections[1].id)
        assertEquals("8.8.8.8", snap.connections[1].displayHost)
        assertTrue(snap.connections[1].isDirect)
    }

    @Test
    fun flagHelpersNormalizeUkAndTwAndEncodeIsoFlagEmoji() {
        assertEquals("GB", normalizeFlagCode("uk"))
        assertEquals("CN", normalizeFlagCode("tw"))
        assertEquals("HK", normalizeFlagCode("hk"))
        assertEquals("MO", normalizeFlagCode("mo"))
        assertEquals("JP", normalizeFlagCode("jp"))
        assertTrue(isTwoLetterIso("JP"))
        assertFalse(isTwoLetterIso("AUTO"))
        assertEquals("\uD83C\uDDEF\uD83C\uDDF5", isoToFlagEmoji("JP"))
        assertEquals("\uD83C\uDDFA\uD83C\uDDF8", isoToFlagEmoji("US"))
    }
}
