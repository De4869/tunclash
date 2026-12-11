package com.mihomo.tproxy.core

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mihomo external-controller client. Everything runs on loopback, so no auth
 * prompt is needed beyond the bearer secret written into the config.
 */
class MihomoApi(var secret: String = "mihomo-tproxy", var port: Int = 9090) {

    /** HTTP status plus parsed body; a null [body] on a non-2xx status explains the failure. */
    data class ApiResult(val status: Int, val body: JSONObject?) {
        val ok: Boolean get() = status in 200..299
    }

    private val base get() = "http://127.0.0.1:$port"

    private fun open(
        path: String,
        method: String = "GET",
        timeout: Int = 4000,
        hasBody: Boolean = false
    ): HttpURLConnection {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = timeout
        c.readTimeout = timeout
        c.setRequestProperty("Authorization", "Bearer " + secret)
        if (hasBody) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
        }
        return c
    }

    fun get(path: String, timeout: Int = 4000): JSONObject? = runCatching {
        val c = open(path, "GET", timeout, hasBody = false)
        try {
            if (c.responseCode !in 200..299) return null
            val text = c.inputStream.bufferedReader().readText()
            if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally { c.disconnect() }
    }.getOrNull()

    fun request(method: String, path: String, body: String?, timeout: Int = 4000): Boolean = runCatching {
        val sendEmptyPost = body == null && (method == "POST" || method == "PUT" || method == "PATCH")
        val hasBody = body != null || sendEmptyPost
        val c = open(path, method, timeout, hasBody = hasBody)
        try {
            if (body != null) {
                val bytes = body.toByteArray()
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            } else if (sendEmptyPost) {
                c.setFixedLengthStreamingMode(0)
                c.outputStream.use { }
            }
            c.responseCode in 200..299
        } finally { c.disconnect() }
    }.recoverCatching { err ->
        if (err is java.net.ProtocolException && method == "PATCH") {
            rawLoopbackRequest(method, path, body.orEmpty(), timeout)
        } else {
            false
        }
    }.getOrDefault(false)

    /** Fallback for JVMs whose HttpURLConnection rejects HTTP PATCH. */
    private fun rawLoopbackRequest(method: String, path: String, body: String, timeout: Int): Boolean {
        val payload = body.toByteArray(Charsets.UTF_8)
        return java.net.Socket().use { sock ->
            sock.connect(java.net.InetSocketAddress("127.0.0.1", port), timeout)
            sock.soTimeout = timeout
            val req = buildString {
                append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                append("Host: 127.0.0.1:").append(port).append("\r\n")
                append("Authorization: Bearer ").append(secret).append("\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            sock.getOutputStream().apply {
                write(req.toByteArray(Charsets.US_ASCII))
                if (payload.isNotEmpty()) write(payload)
                flush()
            }
            val statusLine = BufferedReader(InputStreamReader(sock.getInputStream())).readLine().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            code in 200..299
        }
    }

    fun version(): String? = get("/version")?.optString("version")?.takeIf { it.isNotBlank() }

    fun configs(): JSONObject? = get("/configs")

    fun proxies(): JSONObject? = get("/proxies")

    fun connections(): JSONObject? = get("/connections", 6000)

    /** Closes a single active connection by ID. */
    fun closeConnection(id: String): Boolean = request("DELETE", "/connections/" + enc(id), null, 4000)

    /** Closes every active connection so apps reconnect immediately on the new interface. */
    fun closeAllConnections(): Boolean = request("DELETE", "/connections", null, 4000)

    /** Reads one live sample from Mihomo's `/memory` stream and closes immediately. */
    fun memoryInUseBytes(): Long {
        var bytes = 0L
        runCatching {
            val c = open("/memory", "GET", 2500)
            try {
                if (c.responseCode in 200..299) {
                    BufferedReader(InputStreamReader(c.inputStream)).use { r ->
                        val line = r.readLine()
                        if (!line.isNullOrBlank()) {
                            bytes = JSONObject(line).optLong("inuse", 0L)
                        }
                    }
                }
            } finally {
                runCatching { c.disconnect() }
            }
        }
        return bytes
    }

    /** Flushes mihomo's DNS cache (keeps fake-ip mappings intact so active sockets don't lose domains). */
    fun flushDnsCache(): Boolean = request("POST", "/cache/dns/flush", null, 4000)

    /** Flushes mihomo's Fake-IP mapping table after DNS/Fake-IP policy changes. */
    fun flushFakeIpCache(): Boolean = request("POST", "/cache/fakeip/flush", null, 4000)

    fun setFindProcessMode(mode: String): Boolean =
        request("PATCH", "/configs", JSONObject().put("find-process-mode", mode).toString(), 4000)

    fun setMode(mode: String): Boolean =
        request("PATCH", "/configs", "{\"mode\":\"" + mode + "\"}")

    /** Forces Mihomo's outbound dialer onto the new physical uplink interface immediately. */
    fun setInterfaceName(iface: String): Boolean =
        request("PATCH", "/configs", "{\"interface-name\":\"" + esc(iface) + "\"}")

    fun select(group: String, node: String): Boolean =
        request("PUT", "/proxies/" + enc(group), "{\"name\":\"" + esc(node) + "\"}")

    fun delay(node: String, url: String = DELAY_TEST_URL, timeoutMs: Int = 3000): Int {
        val j = get("/proxies/" + enc(node) + "/delay?timeout=" + timeoutMs + "&url=" + enc(url), timeoutMs + 2500)
        return j?.optInt("delay", 0) ?: 0
    }

    /** Server side parallel latency test for every member of a group. */
    fun groupDelay(group: String, url: String = DELAY_TEST_URL, timeoutMs: Int = 3000): org.json.JSONObject? =
        groupDelayResult(group, url, timeoutMs)?.takeIf { it.ok }?.body

    /**
     * Same call as [groupDelay] but keeps the HTTP status, so callers can tell a dead
     * controller (null result) from e.g. 504 "all proxies timed out" or a 401 secret mismatch.
     *
     * Note: mihomo treats `timeout` as the deadline for the WHOLE group test, not per node.
     */
    fun groupDelayResult(
        group: String,
        url: String = DELAY_TEST_URL,
        timeoutMs: Int = 3000
    ): ApiResult? = runCatching {
        val c = open(
            "/group/" + enc(group) + "/delay?url=" + enc(url) + "&timeout=" + timeoutMs,
            "GET",
            timeoutMs + 20000
        )
        try {
            val status = c.responseCode
            val text = readBody(c)
            ApiResult(status, text?.takeIf { it.isNotBlank() }?.let { body ->
                runCatching { JSONObject(body) }.getOrNull()
            })
        } finally { c.disconnect() }
    }.getOrNull()

    /** Reads either the normal or the error stream so non-2xx bodies are not lost. */
    private fun readBody(c: HttpURLConnection): String? = runCatching {
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        stream?.bufferedReader()?.use { it.readText() }
    }.getOrNull()

    fun reloadConfig(path: String): Boolean =
        request("PUT", "/configs?force=true", "{\"path\":\"" + esc(path) + "\"}", 15000)

    /**
     * Light config reload (`force=false`) that keeps TUN and listeners intact while
     * recreating outbound proxy clients (clearing stale Hysteria2/TUIC QUIC pools).
     */
    fun softReloadConfig(path: String): Boolean =
        request("PUT", "/configs?force=false", "{\"path\":\"" + esc(path) + "\"}", 10000)

    /** Streams newline delimited JSON from /traffic, /logs or /connections. */
    fun stream(path: String, onLine: (String) -> Boolean) {
        val c = open(path, "GET", 5000)
        c.readTimeout = 0
        try {
            if (c.responseCode !in 200..299) return
            BufferedReader(InputStreamReader(c.inputStream)).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (!onLine(line)) break
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { c.disconnect() }
        }
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        /** 204 endpoint used for latency/health probes (HTTPS avoids carrier/portal hijacking). */
        const val DELAY_TEST_URL = "https://www.gstatic.com/generate_204"
    }
}