package com.mihomo.tproxy.data

import com.mihomo.tproxy.core.ConfigComposer
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.model.RuleSource

/**
 * Owns subscription fetching, local/link parsing, multi-subscription merging,
 * online ad-rule refreshes, and active YAML composition.
 */
class ProfileRepository(private val settingsRepo: SettingsRepository) {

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

    fun composeActive(resolveUids: (Set<String>) -> Set<Int>): String {
        val raw = settingsRepo.settings.value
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
                val sub = SubFetcher.fetch(text, insecure = settingsRepo.settings.value.skipTlsVerify)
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
            val sub = SubFetcher.fetch(p.url, insecure = settingsRepo.settings.value.skipTlsVerify)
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

    fun updateAll(): Pair<Int, Boolean> {
        var ok = 0
        val insecure = settingsRepo.settings.value.skipTlsVerify
        settingsRepo.profiles.value.filter { it.kind == "url" && it.url.isNotBlank() }.forEach { p ->
            val r = runCatching { SubFetcher.fetch(p.url, insecure = insecure) }
            if (r.isSuccess) {
                val sub = r.getOrThrow()
                settingsRepo.upsertProfile(
                    p.copy(
                        content = sub.content,
                        updatedAt = System.currentTimeMillis(),
                        upload = sub.upload,
                        download = sub.download,
                        total = sub.total,
                        expire = sub.expire,
                        nodeCount = ConfigComposer.nodeCount(sub.content)
                    )
                )
                ok++
            }
        }
        val hasMerge = refreshMerge()
        return ok to hasMerge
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

    fun addAdSource(url: String, behavior: String, format: String): Result<ProxySettings> {
        val u = url.trim()
        if (!u.startsWith("http")) return Result.failure(IllegalArgumentException("请输入 http(s) 规则地址"))
        val s = settingsRepo.settings.value
        val name = "规则 " + (s.adSources.size + 1)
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
