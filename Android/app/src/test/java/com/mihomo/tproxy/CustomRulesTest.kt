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

    @Test
    fun connectionResolvesAppFromUidProcessPathAndDualAppUid() {
        val raw = JSONObject("""{"connections":[
          {"id":"1","rule":"GeoSite","rulePayload":"cn","chains":["DIRECT"],
           "metadata":{"host":"mm.qq.com","network":"tcp","uid":10256,"process":"","processPath":""}},
          {"id":"2","rule":"GeoSite","rulePayload":"cn","chains":["DIRECT"],
           "metadata":{"host":"dual.qq.com","network":"tcp","uid":99910256,"process":"","processPath":""}},
          {"id":"3","rule":"GeoSite","rulePayload":"cn","chains":["DIRECT"],
           "metadata":{"host":"pay.alipay.com","network":"tcp","uid":0,"process":"","processPath":"/data/app/~~abc==/com.eg.android.AlipayGphone-xyz==/base.apk"}},
          {"id":"4","rule":"GeoSite","rulePayload":"cn","chains":["DIRECT"],
           "metadata":{"host":"time.android.com","network":"tcp","uid":1000,"process":"android.uid.system","processPath":"android.uid.system"}}
        ]}""")
        val snap = com.mihomo.tproxy.model.parseConnectionsSnapshot(raw) { uid, pkg ->
            when {
                pkg == "com.eg.android.AlipayGphone" -> pkg to "支付宝"
                uid == 1000 -> "" to "Android 系统"
                uid == 10256 || uid == 99910256 -> "com.tencent.mm" to "微信"
                else -> "" to ""
            }
        }
        assertEquals(4, snap.totalCount)
        val byId = snap.connections.associateBy { it.id }
        assertEquals("com.tencent.mm", byId["1"]?.proxyPackage)
        assertEquals("微信", byId["1"]?.appLabel)
        assertEquals(99910256, byId["2"]?.uid)
        assertEquals("com.tencent.mm", byId["2"]?.proxyPackage)
        assertEquals("微信", byId["2"]?.appLabel)
        assertEquals("com.eg.android.AlipayGphone", byId["3"]?.proxyPackage)
        assertEquals("支付宝", byId["3"]?.appLabel)
        assertEquals(null, byId["4"]?.proxyPackage)
        assertEquals("Android 系统", byId["4"]?.appLabel)
    }

    @Test
    fun mihomoCamelCaseRulesValidateAndDeduplicateWithCustomRules() {
        val mihomoTypes = listOf(
            "DomainSuffix" to "example.com",
            "IPCIDR" to "10.0.0.0/8",
            "GeoSite" to "cn",
            "GeoIP" to "CN",
            "RuleSet" to "ad0",
            "ProcessName" to "com.example.app",
            "Match" to ""
        )
        for ((rawType, payload) in mihomoTypes) {
            val rule = com.mihomo.tproxy.model.EffectiveRule(
                type = rawType,
                payload = payload,
                proxy = "DIRECT"
            )
            val (ok, msg) = com.mihomo.tproxy.vm.RulesViewModel.validate(rule)
            assertTrue("Expected $rawType to validate, got: $msg", ok)
        }
        assertEquals(
            com.mihomo.tproxy.vm.RulesViewModel.canonicalRuleKey("DOMAIN-SUFFIX", "Example.COM", "🚀 节点选择"),
            com.mihomo.tproxy.vm.RulesViewModel.canonicalRuleKey("DomainSuffix", "example.com", "🚀 节点选择")
        )
        assertEquals(
            com.mihomo.tproxy.vm.RulesViewModel.canonicalRuleKey("IP-CIDR", "1.2.3.4/32", "DIRECT,no-resolve"),
            com.mihomo.tproxy.vm.RulesViewModel.canonicalRuleKey("IPCIDR", "1.2.3.4/32", "DIRECT")
        )
    }

    @Test
    fun thirdPartyProfileRemapsMissingDefaultGroupTargetInCustomRules() {
        val settings = ProxySettings(
            customRulesTop = "DOMAIN-SUFFIX,custom.example,🚀 节点选择\nDOMAIN-SUFFIX,direct.example,DIRECT"
        )
        val airportYaml = """
            proxies:
              - {name: "HK 01", type: ss, server: 1.1.1.1, port: 443, cipher: aes-256-gcm, password: p}
            proxy-groups:
              - name: Proxy
                type: select
                proxies:
                  - HK 01
            rules:
              - MATCH,Proxy
        """.trimIndent()
        val output = ConfigComposer.compose(airportYaml, settings)
        assertTrue(output.contains("DOMAIN-SUFFIX,custom.example,Proxy"))
        assertTrue(output.contains("DOMAIN-SUFFIX,direct.example,DIRECT"))
    }
}
