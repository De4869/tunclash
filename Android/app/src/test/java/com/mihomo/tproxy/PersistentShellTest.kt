package com.mihomo.tproxy

import com.mihomo.tproxy.core.PersistentShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PersistentShellTest {

    private fun findPosixSh(): String? {
        val candidates = listOf(
            "/bin/sh",
            "/usr/bin/sh",
            "C:\\Program Files\\Git\\bin\\sh.exe",
            "C:\\Program Files\\Git\\usr\\bin\\sh.exe"
        )
        return candidates.firstOrNull { File(it).canExecute() }
    }

    @Test
    fun persistentShellRunsSequentialCommandsPreservesExitCodeAndStreams() {
        val sh = findPosixSh()
        assumeTrue("POSIX sh not available on this host", sh != null)

        val shell = PersistentShell(listOf(sh!!))
        try {
            assertTrue(shell.isAlive)

            val r1 = shell.exec("echo hello_world", 5)
            assertNotNull(r1)
            assertTrue(r1!!.ok)
            assertEquals("hello_world", r1.out.trim())
            assertEquals("", r1.err.trim())

            // Command without trailing newline
            val r2 = shell.exec("printf '1.19.32'", 5)
            assertNotNull(r2)
            assertTrue(r2!!.ok)
            assertEquals("1.19.32", r2.out)

            // Non-zero exit code + stderr capture
            val r3 = shell.exec("echo oops >&2; false", 5)
            assertNotNull(r3)
            assertFalse(r3!!.ok)
            assertEquals(1, r3.code)
            assertEquals("oops", r3.err.trim())

            // Still alive and reusable after a failing command
            val r4 = shell.exec("echo still_here", 5)
            assertNotNull(r4)
            assertTrue(r4!!.ok)
            assertEquals("still_here", r4.out.trim())
        } finally {
            shell.close()
        }
        assertFalse(shell.isAlive)
    }
}
