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
}
