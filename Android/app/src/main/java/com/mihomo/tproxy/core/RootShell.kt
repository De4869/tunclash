package com.mihomo.tproxy.core

import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class ShellResult(val code: Int, val out: String, val err: String) {
    val ok: Boolean get() = code == 0
    val message: String get() = (out.trim() + " " + err.trim()).trim()
}

/**
 * Long-lived interactive POSIX shell process that executes commands serially
 * using unique per-command stdout/stderr sentinels, avoiding per-command `su` forks.
 */
internal class PersistentShell(private val command: List<String>) {

    private val process: Process = ProcessBuilder(command).redirectErrorStream(false).start()
    private val writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
    private val outQueue = LinkedBlockingQueue<String>()
    private val errQueue = LinkedBlockingQueue<String>()
    @Volatile
    private var closed = false

    private val outThread = Thread({
        runCatching {
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    outQueue.offer(line)
                }
            }
        }
        outQueue.offer(EOF_MARKER)
    }, "PersistentShell-out").apply { isDaemon = true; start() }

    private val errThread = Thread({
        runCatching {
            BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    errQueue.offer(line)
                }
            }
        }
        errQueue.offer(EOF_MARKER)
    }, "PersistentShell-err").apply { isDaemon = true; start() }

    val isAlive: Boolean
        get() = !closed && runCatching { process.isAlive }.getOrDefault(false)

    @Synchronized
    fun exec(cmd: String, timeoutSec: Long): ShellResult? {
        if (!isAlive) return null
        val token = "__TC_" + UUID.randomUUID().toString().replace("-", "") + "__"
        val script = buildString {
            append(cmd)
            if (!cmd.endsWith('\n')) append('\n')
            append("__tc_ec=$?\n")
            append("printf '%s:%d\\n' '").append(token).append("' \"\$__tc_ec\"\n")
            append("printf '%s\\n' '").append(token).append("' >&2\n")
        }
        try {
            writer.write(script)
            writer.flush()
        } catch (_: Exception) {
            close()
            return null
        }

        val deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec.coerceAtLeast(1L))
        val out = StringBuilder()
        var exitCode: Int? = null
        while (true) {
            val remainMs = TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime())
            if (remainMs <= 0L) {
                close()
                return ShellResult(-1, out.toString(), "(timeout)")
            }
            val line = outQueue.poll(remainMs, TimeUnit.MILLISECONDS)
            if (line == null) {
                close()
                return ShellResult(-1, out.toString(), "(timeout)")
            }
            if (line === EOF_MARKER) {
                close()
                return null
            }
            val idx = line.indexOf(token)
            if (idx >= 0) {
                if (idx > 0) out.append(line, 0, idx)
                val codeStr = line.substring(idx + token.length).removePrefix(":").trim()
                exitCode = codeStr.toIntOrNull() ?: -1
                break
            }
            out.append(line).append('\n')
        }

        val err = StringBuilder()
        val errDeadlineNs = maxOf(deadlineNs, System.nanoTime() + TimeUnit.SECONDS.toNanos(2L))
        while (true) {
            val remainMs = TimeUnit.NANOSECONDS.toMillis(errDeadlineNs - System.nanoTime())
            if (remainMs <= 0L) {
                close()
                return ShellResult(-1, out.toString(), err.toString() + " (stderr timeout)")
            }
            val line = errQueue.poll(remainMs, TimeUnit.MILLISECONDS)
            if (line == null) {
                close()
                return ShellResult(-1, out.toString(), err.toString() + " (stderr timeout)")
            }
            if (line === EOF_MARKER) {
                close()
                return null
            }
            val idx = line.indexOf(token)
            if (idx >= 0) {
                if (idx > 0) err.append(line, 0, idx)
                break
            }
            err.append(line).append('\n')
        }

        return ShellResult(exitCode ?: -1, out.toString(), err.toString())
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching {
            writer.write("exit\n")
            writer.flush()
            writer.close()
        }
        runCatching { process.destroy() }
        runCatching {
            if (!process.waitFor(300, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
            }
        }
        outThread.interrupt()
        errThread.interrupt()
    }

    companion object {
        // Identity-compared EOF sentinel so normal stdout text can never collide with it.
        private val EOF_MARKER = String(charArrayOf('\u0000', 'E', 'O', 'F'))
    }
}

/**
 * Thin wrapper around KernelSU / Magisk su backed by a persistent root shell session.
 *
 * Note: on SukiSU + SUSFS setups /system/bin/su may be hidden from the app mount
 * namespace, so we always try the canonical path first (the kernel hook resolves
 * it by path string) and only then fall back to PATH lookup.
 */
object RootShell {

    private const val TAG = "MihomoRoot"

    private val candidates = listOf("/system/bin/su", "/debug_ramdisk/su", "/sbin/su", "su")

    @Volatile
    private var cached: Boolean? = null

    @Volatile
    private var working: String? = null

    @Volatile
    private var persistentSupported: Boolean = true

    @Volatile
    private var persistentRetryAtMs: Long = 0L

    private val sessionLock = Any()
    private var session: PersistentShell? = null

    fun exec(cmd: String, timeoutSec: Long = 20, stdin: ByteArray? = null): ShellResult {
        // Binary stdin uploads use a clean one-shot process so raw bytes never mix with shell lines.
        if (stdin != null) {
            return execOneShot(cmd, timeoutSec, stdin)
        }
        val activeSu = working
        if (activeSu != null && persistentUsable()) {
            val r = execPersistent(activeSu, cmd, timeoutSec)
            if (r != null) return r
        }
        return execOneShot(cmd, timeoutSec, null)
    }

    /**
     * A single failed handshake used to disable the persistent shell for the app's lifetime,
     * which silently made every later command pay a fresh `su` fork. Retry periodically instead.
     */
    private fun persistentUsable(): Boolean {
        if (persistentSupported) return true
        val now = System.currentTimeMillis()
        if (now < persistentRetryAtMs) return false
        persistentSupported = true
        return true
    }

    private fun execPersistent(su: String, cmd: String, timeoutSec: Long): ShellResult? {
        synchronized(sessionLock) {
            repeat(2) { attempt ->
                val cur = ensureSessionLocked(su) ?: return null
                val res = cur.exec(cmd, timeoutSec)
                if (res != null) {
                    if (res.code != 0) {
                        Log.w(TAG, "su[$su] exit=${res.code} err=${res.err.trim()}")
                    }
                    return res
                }
                closeSessionLocked()
                if (attempt == 0) {
                    Log.i(TAG, "persistent su exited unexpectedly, reopening")
                }
            }
            return null
        }
    }

    private fun ensureSessionLocked(su: String): PersistentShell? {
        session?.takeIf { it.isAlive }?.let { return it }
        closeSessionLocked()
        val opened = runCatching { PersistentShell(listOf(su)) }.getOrNull() ?: return null
        val handshake = opened.exec("echo __TC_READY__", 6)
        if (handshake != null && handshake.ok && handshake.out.contains("__TC_READY__")) {
            session = opened
            return opened
        }
        opened.close()
        persistentSupported = false
        persistentRetryAtMs = System.currentTimeMillis() + PERSISTENT_RETRY_MS
        Log.w(TAG, "persistent su handshake failed for $su, falling back to one-shot for ${PERSISTENT_RETRY_MS / 1000}s")
        return null
    }

    private fun closeSessionLocked() {
        runCatching { session?.close() }
        session = null
    }

    private fun execOneShot(cmd: String, timeoutSec: Long, stdin: ByteArray?): ShellResult {
        working?.let { w ->
            val r = run(w, cmd, timeoutSec, stdin)
            if (r.code != -127) return r
            working = null
        }
        var last = ShellResult(-1, "", "su not found")
        for (cand in candidates) {
            val r = run(cand, cmd, timeoutSec, stdin)
            if (r.code != -127) {
                working = cand
                return r
            }
            last = r
        }
        Log.e(TAG, "no usable su. last=" + last.err)
        return last
    }

    private fun run(su: String, cmd: String, timeoutSec: Long, stdin: ByteArray?): ShellResult {
        var process: Process? = null
        return try {
            val pb = ProcessBuilder(su, "-c", cmd)
            pb.redirectErrorStream(false)
            process = pb.start()
            if (stdin != null) {
                process.outputStream.use { it.write(stdin); it.flush() }
            } else {
                process.outputStream.close()
            }
            val out = StringBuilder()
            val err = StringBuilder()
            val tOut = Thread {
                runCatching { process.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') } }
            }
            val tErr = Thread {
                runCatching { process.errorStream.bufferedReader().forEachLine { err.append(it).append('\n') } }
            }
            tOut.start(); tErr.start()
            val done = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!done) {
                runCatching { process.destroyForcibly() }
                return ShellResult(-1, out.toString(), err.toString() + " (timeout)")
            }
            tOut.join(800); tErr.join(800)
            val code = process.exitValue()
            if (code != 0) Log.w(TAG, "su[" + su + "] exit=" + code + " err=" + err.toString().trim())
            ShellResult(code, out.toString(), err.toString())
        } catch (e: Exception) {
            runCatching { process?.destroyForcibly() }
            // -127 marks "binary could not be executed", so we try the next candidate
            ShellResult(-127, "", (e.message ?: e.javaClass.simpleName))
        }
    }

    fun hasRoot(): Boolean {
        cached?.let { return it }
        val r = exec("id", 10)
        val ok = r.ok && r.out.contains("uid=0")
        Log.i(TAG, "hasRoot=" + ok + " via=" + working + " out=" + r.out.trim() + " err=" + r.err.trim())
        cached = ok
        return ok
    }

    /** Retry the persistent shell at most once a minute after a failed handshake. */
    private const val PERSISTENT_RETRY_MS = 60_000L

    fun invalidate() {
        cached = null
        working = null
        persistentSupported = true
        persistentRetryAtMs = 0L
        synchronized(sessionLock) { closeSessionLocked() }
    }
}
