package com.mihomo.tproxy

import java.net.URLEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationContractTest {
    @Test
    fun parsesEveryDeepLinkCommand() {
        val expected = mapOf(
            "start" to AutomationAction.START,
            "stop" to AutomationAction.STOP,
            "pause" to AutomationAction.PAUSE,
            "resume" to AutomationAction.RESUME
        )
        expected.forEach { (name, action) ->
            assertEquals(
                AutomationRequest.Command(action),
                AutomationContract.parseDeepLink("tunclash://$name")
            )
        }
        for (mode in listOf("rule", "global", "direct")) {
            assertEquals(
                AutomationRequest.Command(AutomationAction.SET_MODE, mode),
                AutomationContract.parseDeepLink("tunclash://switch?mode=$mode")
            )
        }
    }

    @Test
    fun rejectsMalformedCommandsAndModes() {
        val uris = listOf(
            "https://start",
            "tunclash://unknown",
            "tunclash://start/path",
            "tunclash://start?mode=global",
            "tunclash://switch",
            "tunclash://switch?mode=script",
            "tunclash://switch?mode=global&mode=rule",
            "tunclash://switch?mode=global&unexpected=1",
            "tunclash://start#fragment",
            "tunclash://start?",
            "tunclash://switch?mode=%ZZ"
        )
        uris.forEach { assertNull(it, AutomationContract.parseDeepLink(it)) }
    }

    @Test
    fun parsesBroadcastSetModeAndRejectsWrongContract() {
        assertEquals(
            AutomationRequest.Command(AutomationAction.SET_MODE, "global"),
            AutomationContract.parseBroadcast(
                AutomationContract.BROADCAST_ACTION, "setMode", " GLOBAL ", false
            )
        )
        assertNull(AutomationContract.parseBroadcast(AutomationContract.BROADCAST_ACTION, null, null, false))
        assertNull(AutomationContract.parseBroadcast("other", "stop", null, false))
        assertNull(AutomationContract.parseBroadcast(AutomationContract.BROADCAST_ACTION, "start", null, true))
        assertNull(AutomationContract.parseBroadcast(AutomationContract.BROADCAST_ACTION, "setMode", null, false))
    }

    @Test
    fun installConfigOnlyAcceptsSingleHttpUrl() {
        val url = "https://example.com/profile.yaml?token=a%2Fb"
        assertEquals(
            AutomationRequest.InstallConfig(url),
            AutomationContract.parseDeepLink("tunclash://install-config?url=${encode(url)}")
        )
        val rejected = listOf(
            "file:///data/local/tmp/config",
            "content://other/config",
            "javascript:alert(1)",
            "https://user:pass@example.com/config",
            "https:///missing-host",
            "https://example.com/" + "a".repeat(2050)
        )
        rejected.forEach { value ->
            val uri = "tunclash://install-config?url=${encode(value)}"
            assertNull(value, AutomationContract.parseDeepLink(uri))
        }
        assertNull(
            AutomationContract.parseDeepLink(
                "tunclash://install-config?url=https%3A%2F%2Fa.test&url=https%3A%2F%2Fb.test"
            )
        )
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())
}
