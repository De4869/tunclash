package com.mihomo.tproxy.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoreManagerValidationTest {
    private val manager = CoreManager(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun acceptsLittleEndianElf64Arm64() {
        val elf = ByteArray(64)
        elf[0] = 0x7f
        elf[1] = 'E'.code.toByte()
        elf[2] = 'L'.code.toByte()
        elf[3] = 'F'.code.toByte()
        elf[4] = 2
        elf[5] = 1
        elf[16] = 3
        elf[18] = 183.toByte()
        assertTrue(manager.isElf64Arm64(elf))
    }

    @Test
    fun rejectsWrongArchitectureAndTruncatedHeader() {
        val x86 = ByteArray(64)
        x86[0] = 0x7f
        x86[1] = 'E'.code.toByte()
        x86[2] = 'L'.code.toByte()
        x86[3] = 'F'.code.toByte()
        x86[4] = 2
        x86[5] = 1
        x86[16] = 3
        x86[18] = 62
        assertFalse(manager.isElf64Arm64(x86))
        assertFalse(manager.isElf64Arm64(ByteArray(20)))
    }
}
