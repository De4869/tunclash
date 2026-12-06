package com.mihomo.tproxy.core

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class CoreUpdaterDownloadTest {
    private lateinit var server: ServerSocket
    private lateinit var base: String
    private val workers = mutableListOf<Thread>()

    @Before
    fun setUp() {
        server = ServerSocket(0)
        base = "http://127.0.0.1:${server.localPort}"
    }

    @After
    fun tearDown() {
        server.close()
        workers.forEach { it.join(2_000) }
    }

    private fun endpoint(declaredSize: Int, body: ByteArray) {
        workers += thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    socket.getInputStream().bufferedReader().let { reader ->
                        while (!reader.readLine().isNullOrEmpty()) Unit
                    }
                    socket.getOutputStream().use { out ->
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Length: $declaredSize\r\n" +
                                "Connection: close\r\n\r\n").toByteArray()
                        )
                        out.write(body)
                        out.flush()
                    }
                }
            }
        }
    }

    @Test
    fun acceptsExactBodyAndExpectedSize() {
        val body = ByteArray(100_000) { (it % 251).toByte() }
        endpoint(body.size, body)
        val result = CoreUpdater.download("$base/ok", false, body.size.toLong()) {}
        assertArrayEquals(body, result)
    }

    @Test
    fun rejectsBodyShorterThanContentLength() {
        endpoint(100_000, ByteArray(10_000))
        assertNull(CoreUpdater.download("$base/short", false) {})
    }

    @Test
    fun rejectsExpectedSizeMismatchWithoutReturningPartialBody() {
        endpoint(10_000, ByteArray(10_000))
        assertNull(CoreUpdater.download("$base/mismatch", false, 20_000) {})
    }
}
