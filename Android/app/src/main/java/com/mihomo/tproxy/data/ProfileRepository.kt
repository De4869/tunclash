package com.mihomo.tproxy.data

import com.mihomo.tproxy.core.ConfigComposer
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.model.RuleSource
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Outcome for one URL subscription; local and merge profiles are not jobs. */
data class ProfileUpdateResult(
    val id: String,
    val name: String,
    val success: Boolean,
    val error: String? = null
)

data class ProfileUpdateSummary(
    val results: List<ProfileUpdateResult>,
    val mergeUpdated: Boolean
) {
    val successCount: Int get() = results.count { it.success }
    val failures: List<ProfileUpdateResult> get() = results.filterNot { it.success }
}

/**
 * Owns subscription fetching, local/link parsing, multi-subscription merging,
 * online ad-rule refreshes, and active YAML composition.
 */
class ProfileRepository(
    private val settingsRepo: SettingsRepository,
    private val fetcher: (String, Int, Boolean) -> SubResult = { url, _, insecure ->
        SubFetcher.fetch(url, insecure = insecure)
    }
) {
    private fun requireUsableSubscription(content: String, previousContent: String) {
        require(content.isNotBlank() || previousContent.isBlank()) { "订阅返回空内容，已保留原配置" }
        val trimmed = content.trimStart()
        require(!trimmed.startsWith("<")) { "订阅返回的是网页而非代理配置，已保留原配置" }
        val recognized = trimmed.contains("proxies:") || trimmed.contains("proxy-providers:") ||
            trimmed.contains("proxy-groups:") || com.mihomo.tproxy.core.ShareLinks.looksLikeLinks(trimmed)
        require(recognized) { "订阅内容不是有效的 Clash 配置或节点链接，已保留原配置" }
    }

    fun refreshNodeCounts() {
        var changed = false
        val fixed = settingsRepo.profiles.value.map { p ->
            if (p.content.isNotBlank() && p.nodeCount == 0) {
                changed = true
                p.copy(nodeCount = ConfigComposer.nodeCount(p.content))
            } else {
                p
            }
        }
        if (changed) settingsRepo.replaceProfiles(fixed)
    }

    fun composeActive(resolveUids: (Set<String>) -> Set<Int>): String =
        composeActive(settingsRepo.settings.value, resolveUids)

    /** Composes a candidate without requiring it to be persisted first. */
    fun composeActive(candidate: ProxySettings, resolveUids: (Set<String>) -> Set<Int>): String {
        val raw = candidate
        val s = if (raw.perAppEnabled) raw.copy(perAppUids = resolveUids(raw.perAppPackages)) else raw
        val p = settingsRepo.profile(settingsRepo.activeId.value)
        return when {
            p == null -> ConfigComposer.defaultConfig(s)
            p.isMerge -> ConfigComposer.merge(
                settingsRepo.profiles.value.filter { !it.isMerge && it.content.isNotBlank() }.map { it.content },
                s
            )
            else -> ConfigComposer.compose(p.content, s)
        }
    }

    fun addProfile(raw: String): Result<Profile> {
        val text = raw.trim()
        if (text.isBlank()) return Result.failure(IllegalArgumentException("内容为空"))
        val isUrl = (text.startsWith("http://") || text.startsWith("https://")) && !text.contains("\n")
        return if (isUrl) {
            runCatching {
                val sub = fetcher(text, 20000, settingsRepo.settings.value.skipTlsVerify)
                requireUsableSubscription(sub.content, "")
                val p = Profile(
                    id = settingsRepo.newId(),
                    name = sub.title.ifBlank { "订阅 " + (settingsRepo.profiles.value.size + 1) },
                    kind = "url",
                    url = text,
                    content = sub.content,
                    updatedAt = System.currentTimeMillis(),
                    upload = sub.upload,
                    download = sub.download,
                    total = sub.total,
                    expire = sub.expire,
                    nodeCount = ConfigComposer.nodeCount(sub.content)
                )
                settingsRepo.upsertProfile(p)
                p
            }
        } else {
            val count = ConfigComposer.nodeCount(text)
            val looksLikeConfig = text.contains("proxies:") || text.contains("proxy-providers:") ||
                text.contains("proxy-groups:") || text.contains("rules:")
            if (count == 0 && !looksLikeConfig) {
                return Result.failure(IllegalArgumentException("未识别到节点，请检查内容"))
            }
            val p = Profile(
                id = settingsRepo.newId(),
                name = "本地配置 " + (settingsRepo.profiles.value.size + 1),
                kind = if (text.contains("proxies:")) "yaml" else "links",
                content = text,
                updatedAt = System.currentTimeMillis(),
                nodeCount = count
            )
            settingsRepo.upsertProfile(p)
            Result.success(p)
        }
    }

    fun updateProfile(id: String): Result<Profile> {
        val p = settingsRepo.profile(id) ?: return Result.failure(IllegalStateException("配置不存在"))
        if (p.url.isBlank()) return Result.failure(IllegalStateException("本地配置无需更新"))
        return runCatching {
            val sub = fetcher(p.url, 20000, settingsRepo.settings.value.skipTlsVerify)
            requireUsableSubscription(sub.content, p.content)
            val next = p.copy(
                content = sub.content,
                updatedAt = System.currentTimeMillis(),
                upload = sub.upload,
                download = sub.download,
                total = sub.total,
                expire = sub.expire,
                nodeCount = ConfigComposer.nodeCount(sub.content)
            )
            settingsRepo.upsertProfile(next)
            next
        }
    }

    /** Backwards-compatible aggregate used by existing callers. */
    fun updateAll(): Pair<Int, Boolean> {
        val summary = updateAllDetailed()
        return summary.successCount to summary.mergeUpdated
    }

    /** Fetches at most three subscriptions at once and commits only successes. */
    fun updateAllDetailed(): ProfileUpdateSummary {
        val insecure = settingsRepo.settings.value.skipTlsVerify
        val targets = settingsRepo.profiles.value.filter { it.kind == "url" && it.url.isNotBlank() }
        if (targets.isEmpty()) return ProfileUpdateSummary(emptyList(), refreshMerge())
        val pool = Executors.newFixedThreadPool(minOf(3, targets.size))
        try {
            val jobs = targets.map { p ->
                Callable {
                    try {
                        val sub = fetcher(p.url, 20000, insecure)
                        requireUsableSubscription(sub.content, p.content)
                        val next = p.copy(
                            content = sub.content,
                            updatedAt = System.currentTimeMillis(),
                            upload = sub.upload,
                            download = sub.download,
                            total = sub.total,
                            expire = sub.expire,
                            nodeCount = ConfigComposer.nodeCount(sub.content)
                        )
                        settingsRepo.upsertProfile(next)
                        ProfileUpdateResult(p.id, p.name, true)
                    } catch (t: Throwable) {
                        ProfileUpdateResult(
                            p.id, p.name, false,
                            t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                        )
                    }
                }
            }
            // invokeAll preserves target order even though the requests run concurrently.
            val results = pool.invokeAll(jobs).map { it.get() }
            return ProfileUpdateSummary(results, refreshMerge())
        } finally {
            pool.shutdownNow()
            pool.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    fun refreshMerge(): Boolean {
        val existing = settingsRepo.profiles.value.firstOrNull { it.isMerge } ?: return false
        val sources = settingsRepo.profiles.value.filter { !it.isMerge && it.content.isNotBlank() }
        if (sources.isEmpty()) return false
        val yaml = ConfigComposer.merge(sources.map { it.content }, settingsRepo.settings.value)
        val count = ConfigComposer.nodeCount(yaml)
        settingsRepo.upsertProfile(
            existing.copy(
                name = "聚合节点 · " + sources.size + " 个订阅",
                updatedAt = System.currentTimeMillis(),
                nodeCount = count
            )
        )
        return true
    }

    fun mergeAll(): Result<Pair<Profile, Int>> {
        val sources = settingsRepo.profiles.value.filter { !it.isMerge && it.content.isNotBlank() }
        if (sources.isEmpty()) return Result.failure(IllegalStateException("没有可整合的订阅"))
        val yaml = ConfigComposer.merge(sources.map { it.content }, settingsRepo.settings.value)
        val count = ConfigComposer.nodeCount(yaml)
        val existing = settingsRepo.profiles.value.firstOrNull { it.isMerge }
        val p = Profile(
            id = existing?.id ?: settingsRepo.newId(),
            name = "聚合节点 · " + sources.size + " 个订阅",
            kind = "merge",
            content = "",
            updatedAt = System.currentTimeMillis(),
            nodeCount = count
        )
        settingsRepo.upsertProfile(p)
        return Result.success(p to sources.size)
    }

    fun syncMergedNodeCount(liveNodeCount: Int) {
        val active = settingsRepo.profile(settingsRepo.activeId.value) ?: return
        if (active.isMerge && active.nodeCount != liveNodeCount) {
            settingsRepo.upsertProfile(active.copy(nodeCount = liveNodeCount))
        }
    }

    fun deleteProfile(id: String) {
        settingsRepo.removeProfile(id)
    }

    fun addAdSource(url: String, behavior: String, format: String, label: String = ""): Result<ProxySettings> {
        val u = url.trim()
        if (!u.startsWith("http")) return Result.failure(IllegalArgumentException("请输入 http(s) 规则地址"))
        val s = settingsRepo.settings.value
        val name = label.trim().ifBlank { "规则 " + (s.adSources.size + 1) }
        val next = s.copy(adSources = s.adSources + RuleSource(name, u, behavior, format))
        settingsRepo.updateSettings(next)
        return Result.success(next)
    }

    fun removeAdSource(index: Int): ProxySettings? {
        val s = settingsRepo.settings.value
        if (index !in s.adSources.indices) return null
        val next = s.copy(adSources = s.adSources.filterIndexed { i, _ -> i != index })
        settingsRepo.updateSettings(next)
        return next
    }

    fun updateAdRules(): Triple<Int, Int, ProxySettings> {
        val s0 = settingsRepo.settings.value
        var ok = 0
        val list = s0.adSources.map { src ->
            val text = runCatching {
                SubFetcher.fetch(src.url, 25000, s0.skipTlsVerify).content
            }.getOrNull()
            if (text == null) src else {
                ok++
                src.copy(count = countRuleEntries(text, src.format), updatedAt = System.currentTimeMillis())
            }
        }
        val next = s0.copy(adSources = list)
        settingsRepo.updateSettings(next)
        val total = list.filter { it.count > 0 }.sumOf { it.count }
        return Triple(ok, total, next)
    }

    private fun countRuleEntries(text: String, format: String): Int {
        if (format.equals("mrs", true)) return -1
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val p = lines.indexOfFirst { it.startsWith("payload:") }
        val body = if (p >= 0) lines.drop(p + 1) else lines
        return when (format.lowercase()) {
            "yaml" -> body.count { it.startsWith("-") }
            else -> body.count { !it.startsWith("#") }
        }
    }
}
