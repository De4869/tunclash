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
    }
}
