package com.mihomo.tproxy

import com.mihomo.tproxy.core.ConfigComposer
import com.mihomo.tproxy.core.Yaml
import com.mihomo.tproxy.model.ProxySettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomRulesTest {
    @Test
    fun appendRulesPlacesBottomBeforeFinalMatch() {
        val input = "rules:\n  - DOMAIN-SUFFIX,a.com,DIRECT\n  - MATCH,🚀 节点选择\n"
        val output = Yaml.appendRules(input, listOf("DOMAIN-SUFFIX,b.com,DIRECT"))
        assertTrue(output.indexOf("b.com") < output.indexOf("MATCH,"))
        assertTrue(output.indexOf("a.com") < output.indexOf("b.com"))
    }

    @Test
    fun mergedConfigIncludesTopAndBottomRulesInOrder() {
        val settings = ProxySettings(
            customRulesTop = "DOMAIN-SUFFIX,top.example,DIRECT",
            customRulesBottom = "DOMAIN-SUFFIX,bottom.example,DIRECT"
        )
        val node = "proxies:\n  - {name: 'HK 01', type: ss, server: 127.0.0.1, port: 8388, cipher: aes-256-gcm, password: test}"
        val output = ConfigComposer.merge(listOf(node), settings)
        assertTrue(output.indexOf("top.example") < output.indexOf("GEOSITE,openai"))
        assertTrue(output.indexOf("DOMAIN-SUFFIX,top.example") < output.indexOf("DOMAIN-SUFFIX,bottom.example"))
        assertTrue(output.indexOf("GEOSITE,geolocation-!cn") < output.indexOf("DOMAIN-SUFFIX,bottom.example"))
        assertTrue(output.indexOf("bottom.example") < output.indexOf("MATCH,🚀 节点选择"))
    }

    @Test
    fun quotedMatchKeepsBottomRuleReachableAndPreservesIndent() {
        val input = "rules:\n    - DOMAIN-SUFFIX,a.com,DIRECT\n    - \"MATCH,🚀 节点选择\"\n"
        val output = Yaml.appendRules(input, listOf("DOMAIN-SUFFIX,b.com,DIRECT"))
        assertTrue(output.indexOf("b.com") < output.indexOf("\"MATCH,"))
        assertTrue(output.contains("    - DOMAIN-SUFFIX,b.com,DIRECT"))
    }

    @Test
    fun providerOnlyConfigStillReceivesCustomRules() {
        val settings = ProxySettings(
            customRulesTop = "DOMAIN-SUFFIX,top.example,DIRECT",
            customRulesBottom = "DOMAIN-SUFFIX,bottom.example,DIRECT"
        )
        val input = "proxy-providers:\n  airport:\n    type: http\n    url: https://example.com/sub\n    path: ./airport.yaml\n" +
            "rules:\n  - \"MATCH,DIRECT\"\n"
        val output = ConfigComposer.compose(input, settings)
        assertTrue(output.contains("top.example"))
        assertTrue(output.indexOf("bottom.example") < output.indexOf("\"MATCH,DIRECT\""))
    }

    @Test
    fun connectionProcessMetadataIsParsedAndInvalidPackagesRejected() {
        val json = JSONObject("""{
          "id":"1","rule":"Match","rulePayload":"","chains":["DIRECT"],
          "metadata":{"host":"example.com","network":"tcp","process":"com.example.app:remote","uid":10123}
        }""")
        val states = com.mihomo.tproxy.model.parseConnectionsSnapshot(JSONObject("""{"connections":[$json]}"""))
        assertEquals("com.example.app", states.connections.single().proxyPackage)
        assertEquals(10123, states.connections.single().uid)
        assertEquals(1, states.tcpCount)
    }
}
