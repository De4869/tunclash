package com.mihomo.tproxy

import com.mihomo.tproxy.core.WifiPolicy
import com.mihomo.tproxy.model.ProxySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WifiPolicyTest {

    @Test
    fun disabledPolicyNeverOverrides() {
        val settings = ProxySettings(wifiPolicyEnabled = false)
        assertNull(WifiPolicy.resolve(true, "Home", settings))
        assertNull(WifiPolicy.resolve(false, null, settings))
    }

    @Test
    fun nonWifiUsesProxySetting() {
        val base = ProxySettings(wifiPolicyEnabled = true)
        assertEquals("global", WifiPolicy.resolve(false, null, base.copy(proxyOnNonWifi = true)))
        assertEquals("direct", WifiPolicy.resolve(false, null, base.copy(proxyOnNonWifi = false)))
    }

    @Test
    fun blacklistDirectsOnlyExactMatches() {
        val settings = ProxySettings(
            wifiPolicyEnabled = true,
            wifiPolicyMode = WifiPolicy.BLACKLIST,
            wifiBlacklist = "Home\nOffice Guest\n"
        )
        assertEquals("direct", WifiPolicy.resolve(true, "Home", settings))
        assertEquals("direct", WifiPolicy.resolve(true, "Office Guest", settings))
        assertEquals("rule", WifiPolicy.resolve(true, "home", settings))
        assertEquals("rule", WifiPolicy.resolve(true, "Home 5G", settings))
        assertEquals("rule", WifiPolicy.resolve(true, "Cafe", settings))
    }

    @Test
    fun whitelistUsesRulesOnlyForExactMatches() {
        val settings = ProxySettings(
            wifiPolicyEnabled = true,
            wifiPolicyMode = WifiPolicy.WHITELIST,
            wifiWhitelist = "Home\nOffice Guest"
        )
        assertEquals("rule", WifiPolicy.resolve(true, "Home", settings))
        assertEquals("rule", WifiPolicy.resolve(true, "Office Guest", settings))
        assertEquals("direct", WifiPolicy.resolve(true, "home", settings))
        assertEquals("direct", WifiPolicy.resolve(true, "Home 5G", settings))
        assertEquals("direct", WifiPolicy.resolve(true, "Cafe", settings))
    }

    @Test
    fun missingOrUnknownSsidDoesNotOverride() {
        val settings = ProxySettings(wifiPolicyEnabled = true)
        assertNull(WifiPolicy.resolve(true, null, settings))
        assertNull(WifiPolicy.resolve(true, "", settings))
        assertNull(WifiPolicy.resolve(true, "<unknown ssid>", settings))
    }

    @Test
    fun invalidModeDoesNotOverride() {
        val settings = ProxySettings(
            wifiPolicyEnabled = true,
            wifiPolicyMode = "unexpected",
            wifiBlacklist = "Home",
            wifiWhitelist = "Home"
        )
        assertNull(WifiPolicy.resolve(true, "Home", settings))
    }

    @Test
    fun listParsingIgnoresBlankLinesAndPreservesCase() {
        assertEquals(
            setOf("Home", "home", "Office Guest"),
            WifiPolicy.ssids("\nHome\n\nhome\nOffice Guest\n")
        )
    }

    @Test
    fun nonWifiThreeWayModeSupportsRuleAndKeepsLegacyCompat() {
        val base = ProxySettings(wifiPolicyEnabled = true)
        assertEquals("rule", WifiPolicy.resolve(false, null, base.copy(nonWifiMode = "rule")))
        assertEquals("global", WifiPolicy.resolve(false, null, base.copy(nonWifiMode = "global")))
        assertEquals("direct", WifiPolicy.resolve(false, null, base.copy(nonWifiMode = "direct")))
        assertEquals("global", WifiPolicy.resolve(false, null, base.copy(nonWifiMode = "", proxyOnNonWifi = true)))
        assertEquals("direct", WifiPolicy.resolve(false, null, base.copy(nonWifiMode = "", proxyOnNonWifi = false)))
    }

    @Test
    fun rootWifiSsidParserHandlesCmdWifiAndIwOutputs() {
        val cmdStatus = """
            Wifi is enabled
            Wifi is connected to "My Office 5G"
            WifiInfo: SSID: "My Office 5G", BSSID: aa:bb:cc:dd:ee:ff
        """.trimIndent()
        assertEquals("My Office 5G", com.mihomo.tproxy.core.NetworkRecovery.parseRootWifiSsid(cmdStatus))

        val iwOut = """
            Connected to aa:bb:cc:dd:ee:ff (on wlan0)
                SSID: HomeWiFi
                freq: 5180
        """.trimIndent()
        assertEquals("HomeWiFi", com.mihomo.tproxy.core.NetworkRecovery.parseRootWifiSsid(iwOut))

        assertNull(com.mihomo.tproxy.core.NetworkRecovery.parseRootWifiSsid("Wifi is enabled\nWifi is not connected\n"))
        assertNull(com.mihomo.tproxy.core.NetworkRecovery.parseRootWifiSsid("WifiInfo: SSID: \"<unknown ssid>\""))
    }
}
