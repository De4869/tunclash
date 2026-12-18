package com.mihomo.tproxy.core

import android.content.Context
import com.mihomo.tproxy.model.ProxySettings
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Owns the on-device runtime: binary, geo databases, generated config, control
 * script and the boot hook. Everything privileged goes through RootShell.
 */
class CoreManager(private val ctx: Context) {

    companion object {
        const val DIR = "/data/adb/mihomo_tproxy"
        const val BIN = "$DIR/bin/mihomo"
        const val CONFIG = "$DIR/data/config.yaml"
        const val LOG = "$DIR/logs/core.log"
        const val VALIDATE_LOG = "$DIR/logs/validate.log"
        const val CTL = "$DIR/ctl.sh"

        /**
         * One-step rollback slot kept around a core update in case the new build won't start.
         * It is gzip-compressed (61MB binary ≈ 13MB) and overwritten on every update, so the
         * on-disk cost is bounded no matter how many times the user updates.
         */
        const val BIN_PREV = "$DIR/bin/mihomo.prev.gz"
        const val VERSION_PREV = "$DIR/.version.prev"

        /** Last resort only: the real number is read from the binary or assets/core.version. */
        const val BUNDLED_FALLBACK = "1.19.32"

        const val BOOT_SCRIPT = "/data/adb/service.d/99-mihomo-tproxy.sh"

        private val VERSION_RE = Regex("""v?(\d+\.\d+\.\d+)""")

        /**
         * Turns raw "mihomo -t" output into a one-line message. mihomo logs in
         * logfmt, so the yaml error arrives as msg="...errors:\n  line 83: ..."
         * with escaped newlines/quotes; plain multi-line output is joined too.
         */
        fun readableValidationError(out: String): String {
            val lines = out.lines()
            var idx = lines.indexOfFirst { it.contains("fatal", true) || it.contains("error", true) }
            if (idx < 0) idx = lines.indexOfLast { it.isNotBlank() }
            if (idx < 0) return ""
            val parts = mutableListOf(lines[idx])
            var next = idx + 1
            while (parts.last().trimEnd().endsWith(":") && next < lines.size && parts.size < 4) {
                if (lines[next].isNotBlank()) parts += lines[next]
                next++
            }
            var s = parts.joinToString(" ").let { it.substringAfter("msg=", it) }.trim()
            if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
            val b = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        'n', 'r', 't' -> b.append(' ')
                        '"' -> b.append('"')
                        '\\' -> b.append('\\')
                        else -> b.append(c).append(s[i + 1])
                    }
                    i += 2
                    continue
                }
                b.append(c)
                i++
            }
            return b.toString().replace(Regex("\\s+"), " ").trim()
        }

        private val URL_RE = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        private val CRED_RE = Regex("""(?i)\b(secret|password|uuid|token)\s*[:=]\s*\S+""")

        /** Strips URLs and credential-like tokens before saving validation output for diagnostics. */
        fun sanitizeValidationOutput(out: String): String =
            out.replace(URL_RE, "<url>")
                .replace(CRED_RE) { "${it.groupValues[1]}=<redacted>" }
                .trim()
                .take(4096)
    }

    private val stage: File by lazy {
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "stage").apply { mkdirs() }
    }

    fun ensureDirs(): Boolean =
        RootShell.exec("mkdir -p $DIR/bin $DIR/geo $DIR/config $DIR/logs $DIR/run $DIR/data && chmod 755 $DIR $DIR/bin").ok

    fun binaryExists(): Boolean = RootShell.exec("test -x " + BIN + " && echo yes", 8).out.contains("yes")

    fun installedVersion(): String {
        val r = RootShell.exec("cat $DIR/.version 2>/dev/null", 8)
        return r.out.trim()
    }

    /**
     * Version of the core that shipped inside this APK. fetch-deps.sh writes
     * assets/core.version from the release it downloaded, so the app never has
     * to guess (or hardcode) which binary it is carrying.
     */
    fun bundledVersion(): String = runCatching {
        ctx.assets.open("core.version").bufferedReader().use { it.readText() }.trim().removePrefix("v")
    }.getOrDefault("").ifBlank { BUNDLED_FALLBACK }

    /** Version the installed binary reports; null when it cannot be executed. */
    fun binaryVersion(): String? {
        val out = RootShell.exec(BIN + " -v 2>/dev/null", 12).out
        return VERSION_RE.find(out)?.groupValues?.get(1)
    }

    fun installCore(onStep: (String) -> Unit): Result<String> {
        if (!RootShell.hasRoot()) return Result.failure(Exception("未获得 Root 权限"))
        onStep("准备目录")
        if (!ensureDirs()) return Result.failure(Exception("无法创建运行时目录"))
        if (!binaryExists()) {
            onStep("写入 mihomo 内核 (arm64)")
            if (!pushAssetGz("mihomo", "$DIR/bin/mihomo", 0b111101101)) return Result.failure(Exception("内核安装失败"))
        }
        onStep("写入 geo 数据库")
        pushAssetRaw("geoip.metadb", "$DIR/data/geoip.metadb", 0b110100100)
        pushAssetRaw("geosite.dat", "$DIR/data/geosite.dat", 0b110100100)
        onStep("写入控制脚本")
        syncControlScript()
        if (!File(LOG).exists()) RootShell.exec("touch $LOG")
        val version = binaryVersion() ?: bundledVersion()
        RootShell.exec("printf '%s' '" + version + "' > $DIR/.version")
        onStep("完成")
        return Result.success("内核 " + version + " 就绪")
    }

    /**
     * Keeps `/data/adb/mihomo_tproxy/ctl.sh` aligned with the APK asset so upgrades
     * automatically pick up bug fixes and the root-side network watcher.
     */
    fun syncControlScript(): Boolean = runCatching {
        val ctl = ctx.assets.open("ctl.sh").readBytes()
        val expectedSha = sha256Hex(ctl)
        val remoteSha = RootShell.exec("sha256sum '$CTL' 2>/dev/null | cut -d' ' -f1", 8).out.trim()
        if (remoteSha.equals(expectedSha, ignoreCase = true)) return true
        val ok = pushBytes(CTL, ctl, 0b111101101)
        if (ok && status()) {
            // Restart root-side netwatch so upgrades immediately pick up new handoff & tether logic.
            RootShell.exec("sh $CTL restart_netwatch", 12)
        }
        ok
    }.getOrDefault(false)

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Staging file path for streaming a downloaded core .gz archive without heap spikes. */
    fun createUpdateStagingFile(): File = File(stage, "core.download.gz")

    /**
     * Replaces the core from a downloaded .gz asset. The candidate is executed
     * from a staging path before the atomic rename, so validation and I/O
     * failures leave the installed core untouched.
     */
    fun installBinaryGz(gz: ByteArray, version: String): Boolean =
        installBinaryGzStream(gz.inputStream(), version)

    /** Streaming variant of [installBinaryGz] that avoids loading the full .gz into heap. */
    fun installBinaryGzFile(gzFile: File, version: String): Boolean = runCatching {
        gzFile.inputStream().use { installBinaryGzStream(it, version) }
    }.getOrDefault(false)

    private fun installBinaryGzStream(gzStream: InputStream, version: String): Boolean {
        val candidate = File(stage, "core.update")
        try {
            val extracted = runCatching {
                GZIPInputStream(gzStream).use { input ->
                    candidate.outputStream().use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)
            if (!extracted || candidate.length() < 1_000_000L) return false
            val header = readElfHeader(candidate) ?: return false
            if (!isElf64Arm64(header)) return false
            val staged = BIN + ".new"
            val expected = version.trim().removePrefix("v")
            val real = runCatching {
                if (!pushFile(candidate, staged, 0b111101101)) return@runCatching null
                val out = RootShell.exec("'$staged' -v 2>/dev/null", 20)
                if (!out.ok) return@runCatching null
                VERSION_RE.find(out.out)?.groupValues?.get(1)
            }.getOrNull()
            if (real == null || (expected.isNotBlank() && real != expected)) {
                RootShell.exec("rm -f '$staged'", 8)
                return false
            }
            // A failed backup must not consume the only known-good rollback slot.
            if (binaryExists() && !backupInstalledCore()) {
                RootShell.exec("rm -f '$staged'", 8)
                return false
            }
            val installed = RootShell.exec("mv -f '$staged' '$BIN' && echo ok", 30)
            if (!installed.ok || !installed.out.contains("ok") || binaryVersion() != real) {
                RootShell.exec("rm -f '$staged'", 8)
                // mv may already have replaced the installed file; never leave a
                // mismatched binary behind merely because a later check failed.
                if (hasBackup()) restoreBackup()
                return false
            }
            val saved = RootShell.exec(
                "printf '%s' '" + real + "' > '" + DIR + "/.version.new' && " +
                    "mv -f '" + DIR + "/.version.new' '" + DIR + "/.version' && echo ok", 8
            )
            if (!saved.ok || !saved.out.contains("ok")) {
                if (hasBackup()) restoreBackup()
                return false
            }
            return true
        } finally {
            candidate.delete()
        }
    }

    private fun readElfHeader(file: File): ByteArray? = runCatching {
        val buf = ByteArray(64)
        var offset = 0
        file.inputStream().use { input ->
            while (offset < buf.size) {
                val n = input.read(buf, offset, buf.size - offset)
                if (n <= 0) break
                offset += n
            }
        }
        if (offset >= 64) buf else null
    }.getOrNull()

    internal fun isElf64Arm64(raw: ByteArray): Boolean {
        if (raw.size < 64) return false
        return raw[0] == 0x7f.toByte() && raw[1] == 'E'.code.toByte() &&
            raw[2] == 'L'.code.toByte() && raw[3] == 'F'.code.toByte() &&
            raw[4].toInt() == 2 && raw[5].toInt() == 1 &&
            // e_type ET_DYN/ET_EXEC, e_machine EM_AARCH64 (183), little endian.
            (raw[16].toInt() and 0xff).let { it == 2 || it == 3 } &&
            raw[17].toInt() == 0 && (raw[18].toInt() and 0xff) == 183 &&
            raw[19].toInt() == 0
    }

    /**
     * Copies the currently installed binary into the single rollback slot (gzip-compressed).
     * The slot always holds exactly one previous version, so repeated updates cannot pile up.
     */
    fun backupInstalledCore(): Boolean {
        if (!binaryExists()) return false
        // Refuse to spend the last free space on a rollback copy that may not fit.
        val freeKb = RootShell.exec("df -k $DIR 2>/dev/null | tail -n 1 | awk '{print \$4}'", 8)
            .out.trim().toLongOrNull() ?: -1L
        if (freeKb in 1..102400L) return false
        val r = RootShell.exec(
            "gzip -c $BIN > $BIN_PREV.tmp && mv -f $BIN_PREV.tmp $BIN_PREV && " +
                "(cp -f $DIR/.version $VERSION_PREV 2>/dev/null || true) && echo ok",
            90
        )
        return r.ok && r.out.contains("ok")
    }

    fun hasBackup(): Boolean = RootShell.exec("test -s $BIN_PREV && echo yes", 8).out.contains("yes")

    /** Restores the previous binary; returns true when the slot was applied. */
    fun restoreBackup(): Boolean {
        if (!hasBackup()) return false
        val r = RootShell.exec(
            "gunzip -c $BIN_PREV > $BIN.tmp && chmod 755 $BIN.tmp && mv -f $BIN.tmp $BIN && " +
                "([ ! -f $VERSION_PREV ] || (cp -f $VERSION_PREV $DIR/.version.restore && " +
                "mv -f $DIR/.version.restore $DIR/.version)) && echo ok",
            90
        )
        return r.ok && r.out.contains("ok") && binaryVersion() != null
    }

    /** Drops the rollback slot once the new core has proven it can start. */
    fun clearBackup() {
        RootShell.exec("rm -f $BIN_PREV $VERSION_PREV $DIR/bin/mihomo.prev", 8)
    }

    /** Runs "mihomo -t" so a broken subscription can never take the running core down. */
    fun validateConfig(yaml: String): Pair<Boolean, String> {
        if (!pushBytes(DIR + "/data/.validate.yaml", yaml.toByteArray(), 0b110100100)) {
            return false to "无法写入校验文件"
        }
        val r = RootShell.exec(BIN + " -t -d " + DIR + "/data -f " + DIR + "/data/.validate.yaml 2>&1", 45)
        val out = r.out.trim()
        val ok = out.contains("test is successful")
        if (ok) {
            RootShell.exec("rm -f $VALIDATE_LOG", 6)
        } else {
            val summary = sanitizeValidationOutput(readableValidationError(out)).ifBlank { "validation failed" }
            val body = sanitizeValidationOutput(out)
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            val record = "[$stamp] $summary\n$body\n"
            pushBytes(VALIDATE_LOG, record.toByteArray(), 0b110100100)
        }
        return ok to out
    }

    fun writeConfig(yaml: String): Boolean {
        if (!pushBytes(CONFIG, yaml.toByteArray(), 0b110100100)) return false
        return true
    }

    fun readConfig(): String = RootShell.exec("cat $CONFIG 2>/dev/null", 10).out

    fun start(): ShellResult = RootShell.exec("sh $CTL start", 25)

    fun stop(): ShellResult = RootShell.exec("sh $CTL stop", 25)

    fun status(): Boolean = RootShell.exec("sh $CTL status", 10).out.contains("running")

    fun corePid(): String = RootShell.exec("cat $DIR/run/core.pid 2>/dev/null", 8).out.trim()

    /**
     * Real wall-clock start timestamp (ms) of the currently running Mihomo process,
     * derived from `core.pid`'s mtime so uptime survives app restarts.
     */
    fun coreStartEpochMs(): Long {
        val sec = RootShell.exec("stat -c %Y $DIR/run/core.pid 2>/dev/null", 8).out.trim().toLongOrNull()
        return if (sec != null && sec > 1_000_000_000L) sec * 1000L else 0L
    }

    fun tailLog(lines: Int = 200): String =
        RootShell.exec("tail -n " + lines + " $LOG 2>/dev/null", 10).out

    fun clearLog() { RootShell.exec(": > $LOG") }

    /** Syncs the background handoff notification toggle with root-side `ctl.sh netwatch`. */
    fun syncNotifyFlag(enabled: Boolean) {
        if (enabled) {
            RootShell.exec("rm -f $DIR/no_net_notify", 8)
        } else {
            RootShell.exec("touch $DIR/no_net_notify", 8)
        }
    }

    /** Syncs the smart node failover toggle with root-side `ctl.sh netwatch` (default enabled). */
    fun syncAutoFailoverFlag(enabled: Boolean) {
        if (enabled) {
            RootShell.exec("rm -f $DIR/no_auto_failover", 8)
        } else {
            RootShell.exec("touch $DIR/no_auto_failover", 8)
        }
    }

    /** Mirrors the scheduled subscription interval (hours, 0=off) so module WebUI stays synced. */
    fun syncSubUpdateHours(hours: Int) {
        val safe = if (hours <= 0) 0 else hours.coerceIn(1, 168)
        pushBytes("$DIR/sub_update_hours", "$safe\n".toByteArray(), 0b110100100)
    }

    fun setBootStart(enabled: Boolean, settings: ProxySettings): Boolean {
        if (!enabled) {
            RootShell.exec("rm -f $BOOT_SCRIPT " + DIR + "/auto_start")
            return true
        }
        pushBytes(DIR + "/auto_start", "1".toByteArray(), 0b110100100)
        val script = """
            #!/system/bin/sh
            # generated by Mihomo TProxy: wait for a real default route, then bounded retries.
            n=0
            while [ ${'$'}n -lt 30 ]; do
              if ip rule show 2>/dev/null | grep -Eq '^(31000|22000):.*lookup'; then break; fi
              sleep 3
              n=${'$'}((n+1))
            done
            n=0
            while [ ${'$'}n -lt 3 ]; do
              sh $CTL start
              sleep 2
              if sh $CTL status 2>/dev/null | grep -q running; then exit 0; fi
              sleep ${'$'}((5 * (n + 1)))
              n=${'$'}((n+1))
            done
            exit 1
        """.trimIndent() + "\n"
        val ok = pushBytes(BOOT_SCRIPT, script.toByteArray(), 0b111101101)
        return ok
    }

    /** Keeps $DIR/secret equal to the controller secret written into config.yaml. */
    fun pushSecret(secret: String): Boolean {
        if (secret.isBlank()) return false
        return pushBytes(DIR + "/secret", secret.toByteArray(), 0b110000000)
    }

    /** WebUI and module scripts share this flag, so both show the same pause state. */
    fun setPauseFlag(previousMode: String): Boolean =
        RootShell.exec(
            "mkdir -p $DIR/run && printf '%s' '" + previousMode + "' > $DIR/run/paused",
            8
        ).ok

    fun clearPauseFlag() {
        RootShell.exec("rm -f $DIR/run/paused", 8)
    }

    /**
     * Reads the shared pause flag written by either the App or KernelSU WebUI.
     * Returns null if root shell could not be queried so callers can preserve local state.
     */
    fun pauseFlagState(): Boolean? {
        val r = RootShell.exec("if [ -f $DIR/run/paused ]; then echo yes; else echo no; fi", 6)
        if (!r.ok) return null
        return when (r.out.trim()) {
            "yes" -> true
            "no" -> false
            else -> null
        }
    }

    /** Re-applies the TUN-scoped IPv6 ip6tables rule after a live config hot reload. */
    fun syncIpv6(): Boolean = RootShell.exec("sh $CTL sync_ipv6", 12).ok

    /** Ensures the kernel-level pref 8920 self-bypass rule (routing-mark 0x1000000) is installed. */
    fun syncSelfBypass(): Boolean = RootShell.exec("sh $CTL sync_self_bypass", 10).ok

    /**
     * Returns true when Mihomo's routing-mark (16777216) plus kernel pref 8920 bypass and
     * standard Android Netd default-network routing (pref 31000 on Android 12+, pref 22000 on
     * Android 8-11, or a main default route) are all verified active on this device.
     *
     * When true, leaving `interface-name` empty lets outbound sockets follow kernel default
     * network switches in 0ms without stale SO_BINDTODEVICE ENETUNREACH storms.
     */
    fun isMarkRoutingReady(liveConfig: org.json.JSONObject? = null): Boolean {
        if (liveConfig != null && liveConfig.optInt("routing-mark", 0) != NetworkRecovery.SELF_ROUTING_MARK) {
            return false
        }
        val cmd = """
            r4="$(ip rule show 2>/dev/null)"
            r6="$(ip -6 rule show 2>/dev/null)"
            printf '%s\n' "${'$'}r4" | grep -q '^8920:' || exit 1
            if printf '%s\n' "${'$'}r6" | grep -q '^9010:'; then
              printf '%s\n' "${'$'}r6" | grep -q '^8920:' || exit 1
            fi
            if printf '%s\n%s\n' "${'$'}r4" "${'$'}r6" | grep -Eq '^(31000|22000):.*fwmark 0x0/0xffff.*lookup'; then
              echo yes; exit 0
            fi
            if ip -4 route show table main 2>/dev/null | grep -q '^default ' || ip -6 route show table main 2>/dev/null | grep -q '^default '; then
              echo yes; exit 0
            fi
            exit 1
        """.trimIndent()
        return RootShell.exec(cmd, 8).out.contains("yes")
    }

    /**
     * Persists hotspot/USB tethering policy (`proxy` | `bypass` | `off`) to `$DIR/tether_mode`
     * and optionally applies it immediately via `ctl.sh sync_tether`.
     */
    fun syncTetherMode(mode: String, applyNow: Boolean = true): Boolean {
        val safe = when (mode) {
            "bypass", "off" -> mode
            else -> "proxy"
        }
        val wrote = pushBytes("$DIR/tether_mode", "$safe\n".toByteArray(), 0b110100100)
        if (!wrote) return false
        if (applyNow && status()) {
            return RootShell.exec("sh $CTL sync_tether", 12).ok
        }
        return true
    }

    /**
     * Returns the YAML path to pass to `PUT /configs`.
     * When [markRouting] is active, reloads [CONFIG] directly (keeping `interface-name` empty so
     * outbound sockets follow kernel pref 8920 -> pref 31000/22000 in 0ms). On fallback ROMs
     * without mark routing, creates a temporary reload YAML with `interface-name` pre-pinned.
     */
    fun prepareReloadConfig(iface: String, markRouting: Boolean = false): String {
        if (markRouting) return CONFIG
        val safe = iface.takeIf { NetworkRecovery.isPhysicalUplink(it) } ?: return CONFIG
        val target = "$DIR/data/.reload.yaml"
        val cmd = "mkdir -p $DIR/data && { printf 'interface-name: \"%s\"\\n' '$safe'; " +
            "grep -v '^interface-name:' '$CONFIG'; } > '$target' && chmod 644 '$target' && echo ok"
        return if (RootShell.exec(cmd, 8).out.contains("ok")) target else CONFIG
    }

    fun cleanupReloadConfig() {
        RootShell.exec("rm -f $DIR/data/.reload.yaml $DIR/run/reload.yaml", 6)
    }

    /** Shared `<iface>|<ipv4>` uplink token coordinated between the App and `ctl.sh netwatch`. */
    fun readLastUplink(): String =
        RootShell.exec("cat $DIR/run/last_uplink 2>/dev/null", 6).out.trim()

    fun writeLastUplink(token: String) {
        val safe = token.trim()
        if (safe.isBlank() || !safe.matches(Regex("[A-Za-z0-9_.:|-]{1,96}"))) return
        RootShell.exec("mkdir -p $DIR/run && printf '%s' '$safe' > $DIR/run/last_uplink", 6)
    }

    /**
     * Restores direct networking when no core is running but policy routing/TUN state
     * from a previous run is still installed. A crashed core leaves rules that drop
     * every packet, which looks exactly like "the phone has no network".
     */
    fun cleanupStaleRouting(): Boolean {
        if (status()) return false
        return RootShell.exec("sh $CTL cleanup", 15).ok
    }

    fun uninstallCore() {
        RootShell.exec("sh $CTL stop 2>/dev/null; rm -rf $DIR; rm -f $BOOT_SCRIPT")
    }

    // ---------- privileged file push ----------

    /**
     * aapt decompresses assets whose name ends with .gz and drops the suffix at
     * package time, so the shipped APK contains "mihomo" even though the build
     * put "mihomo.gz" in src/main/assets. Try the gz spelling first and fall
     * back to the raw one instead of depending on aapt's behaviour.
     */
    private fun pushAssetGz(name: String, dest: String, mode: Int): Boolean {
        val tmp = File(stage, "core.tmp")
        return try {
            runCatching {
                val gz = runCatching { ctx.assets.open("$name.gz") }.getOrNull()
                if (gz != null) {
                    GZIPInputStream(gz).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                } else {
                    ctx.assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                }
                if (tmp.length() < 1_000_000) return@runCatching false
                pushFile(tmp, dest, mode)
            }.getOrDefault(false)
        } finally {
            tmp.delete()
        }
    }

    private fun pushAssetRaw(asset: String, dest: String, mode: Int): Boolean {
        val tmp = File(stage, File(asset).name)
        return try {
            runCatching {
                ctx.assets.open(asset).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                pushFile(tmp, dest, mode)
            }.getOrDefault(false)
        } finally {
            tmp.delete()
        }
    }

    private fun pushFile(src: File, dest: String, mode: Int): Boolean {
        val staged = src.absolutePath
        val oct = Integer.toOctalString(mode)
        val r = RootShell.exec(
            "mkdir -p \$(dirname '" + dest + "') && cp -f '" + staged + "' '" + dest + "' && chmod " + oct + " '" + dest + "'",
            90
        )
        if (r.ok && sizeOf(dest) == src.length()) return true
        return pushStdin(dest, src.readBytes(), mode)
    }

    fun pushBytes(dest: String, bytes: ByteArray, mode: Int = 0b110100100): Boolean {
        if (pushStdin(dest, bytes, mode) && sizeOf(dest) == bytes.size.toLong()) return true
        val f = File(stage, "upload.tmp")
        return try {
            runCatching { f.writeBytes(bytes); pushFile(f, dest, mode) }.getOrDefault(false)
        } finally {
            f.delete()
        }
    }

    private fun pushStdin(dest: String, bytes: ByteArray, mode: Int): Boolean {
        val oct = Integer.toOctalString(mode)
        val cmd = "mkdir -p \$(dirname '" + dest + "') && cat > '" + dest + "' && chmod " + oct + " '" + dest + "'"
        return RootShell.exec(cmd, 240, bytes).ok
    }

    private fun sizeOf(dest: String): Long =
        RootShell.exec("wc -c < '" + dest + "' 2>/dev/null", 10).out.trim().toLongOrNull() ?: -1L
}