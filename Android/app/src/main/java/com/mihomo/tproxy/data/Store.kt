package com.mihomo.tproxy.data

import android.content.Context
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.model.RuleSource
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Store(ctx: Context) {

    private val sp = ctx.getSharedPreferences("mihomo_store", Context.MODE_PRIVATE)
    private val cacheLock = Any()

    @Volatile
    private var cachedSettings: ProxySettings? = null

    @Volatile
    private var cachedProfiles: List<Profile>? = null

    @Volatile
    private var cachedActiveId: String? = null

    @Volatile
    private var cachedPaused: Boolean? = null

    @Volatile
    private var cachedSecret: String? = null

    var settings: ProxySettings
        get() {
            cachedSettings?.let { return it }
            return synchronized(cacheLock) {
                cachedSettings?.let { return it }
                val j = runCatching { JSONObject(sp.getString("settings", "{}")!!) }.getOrNull() ?: JSONObject()
                ProxySettings(
                    themeMode = j.optString("themeMode", "system"),
                    mode = j.optString("mode", "rule"),
                    rulePreset = j.optString("rulePreset", "smart"),
                    dnsPreset = j.optString("dnsPreset", "cn"),
                    customDns = j.optString("customDns", ""),
                    ipv6 = j.optBoolean("ipv6", false),
                    tetherMode = j.optString("tetherMode", "proxy").takeIf { it in setOf("proxy", "bypass", "off") } ?: "proxy",
                    tunStack = j.optString("tunStack", "mixed"),
                    mtu = j.optInt("mtu", 9000),
                    logLevel = j.optString("logLevel", "info"),
                    perAppEnabled = j.optBoolean("perAppEnabled", false),
                    perAppWhitelist = j.optBoolean("perAppWhitelist", false),
                    perAppPackages = j.optJSONArray("perAppPackages")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }.toSet()
                    } ?: emptySet(),
                    adBlock = j.optBoolean("adBlock", false),
                    adUpdateHours = j.optInt("adUpdateHours", 24),
                    subUpdateHours = j.optInt("subUpdateHours", 24).let { if (it <= 0) 0 else it.coerceIn(1, 168) },
                    autoFailover = j.optBoolean("autoFailover", true),
                    mergeFilter = j.optString("mergeFilter", ""),
                    skipTlsVerify = j.optBoolean("skipTlsVerify", false),
                    notifyNetworkSwitch = j.optBoolean("notifyNetworkSwitch", true),
                    overlayNetworkSwitch = j.optBoolean("overlayNetworkSwitch", false),
                    adSources = j.optJSONArray("adSources")?.let { a ->
                        (0 until a.length()).mapNotNull { i ->
                            val o = a.optJSONObject(i) ?: return@mapNotNull null
                            RuleSource(
                                o.optString("name"),
                                o.optString("url"),
                                o.optString("behavior", "domain"),
                                o.optString("format", "yaml"),
                                o.optInt("count", -1),
                                o.optLong("updatedAt", 0L)
                            )
                        }
                    } ?: emptyList(),
                    bootStart = j.optBoolean("bootStart", false),
                    secret = secret
                ).also { cachedSettings = it }
            }
        }
        set(v) {
            synchronized(cacheLock) {
                val normalized = if (v.secret.isBlank()) v.copy(secret = secret) else v
                cachedSettings = normalized
                val j = JSONObject()
                j.put("themeMode", normalized.themeMode)
                j.put("mode", normalized.mode)
                j.put("rulePreset", normalized.rulePreset)
                j.put("dnsPreset", normalized.dnsPreset)
                j.put("customDns", normalized.customDns)
                j.put("ipv6", normalized.ipv6)
                j.put("tetherMode", normalized.tetherMode)
                j.put("tunStack", normalized.tunStack)
                j.put("mtu", normalized.mtu)
                j.put("logLevel", normalized.logLevel)
                j.put("perAppEnabled", normalized.perAppEnabled)
                j.put("perAppWhitelist", normalized.perAppWhitelist)
                j.put("perAppPackages", JSONArray(normalized.perAppPackages.toList()))
                j.put("adBlock", normalized.adBlock)
                j.put("adUpdateHours", normalized.adUpdateHours)
                j.put("subUpdateHours", normalized.subUpdateHours)
                j.put("autoFailover", normalized.autoFailover)
                j.put("mergeFilter", normalized.mergeFilter)
                j.put("skipTlsVerify", normalized.skipTlsVerify)
                j.put("notifyNetworkSwitch", normalized.notifyNetworkSwitch)
                j.put("overlayNetworkSwitch", normalized.overlayNetworkSwitch)
                j.put("adSources", JSONArray().apply {
                    normalized.adSources.forEach { s ->
                        put(JSONObject().apply {
                            put("name", s.name); put("url", s.url)
                            put("behavior", s.behavior); put("format", s.format)
                            put("count", s.count); put("updatedAt", s.updatedAt)
                        })
                    }
                })
                j.put("bootStart", normalized.bootStart)
                sp.edit().putString("settings", j.toString()).apply()
            }
        }

    var secret: String
        get() {
            cachedSecret?.let { return it }
            return synchronized(cacheLock) {
                cachedSecret?.let { return it }
                var s = sp.getString("secret", "") ?: ""
                if (s.isBlank()) {
                    s = UUID.randomUUID().toString().replace("-", "").substring(0, 16)
                    sp.edit().putString("secret", s).apply()
                }
                cachedSecret = s
                s
            }
        }
        set(v) {
            synchronized(cacheLock) {
                cachedSecret = v
                cachedSettings = cachedSettings?.copy(secret = v)
                sp.edit().putString("secret", v).apply()
            }
        }

    var profiles: List<Profile>
        get() {
            cachedProfiles?.let { return it }
            return synchronized(cacheLock) {
                cachedProfiles?.let { return it }
                val raw = sp.getString("profiles", "[]") ?: "[]"
                val arr = runCatching { JSONArray(raw) }.getOrNull()
                    ?: return emptyList<Profile>().also { cachedProfiles = it }
                (0 until arr.length()).mapNotNull { i ->
                    runCatching {
                        val o = arr.getJSONObject(i)
                        Profile(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            kind = o.optString("kind"),
                            url = o.optString("url", ""),
                            content = o.optString("content", ""),
                            updatedAt = o.optLong("updatedAt", 0),
                            upload = o.optLong("upload", 0),
                            download = o.optLong("download", 0),
                            total = o.optLong("total", 0),
                            expire = o.optLong("expire", 0),
                            nodeCount = o.optInt("nodeCount", 0)
                        )
                    }.getOrNull()
                }.also { cachedProfiles = it }
            }
        }
        set(v) {
            synchronized(cacheLock) {
                val copy = v.toList()
                cachedProfiles = copy
                val arr = JSONArray()
                copy.forEach { p ->
                    val o = JSONObject()
                    o.put("id", p.id); o.put("name", p.name); o.put("kind", p.kind)
                    o.put("url", p.url); o.put("content", p.content)
                    o.put("updatedAt", p.updatedAt); o.put("upload", p.upload)
                    o.put("download", p.download); o.put("total", p.total)
                    o.put("expire", p.expire); o.put("nodeCount", p.nodeCount)
                    arr.put(o)
                }
                sp.edit().putString("profiles", arr.toString()).apply()
            }
        }

    var activeId: String
        get() = cachedActiveId ?: (sp.getString("active", "") ?: "").also { cachedActiveId = it }
        set(v) {
            cachedActiveId = v
            sp.edit().putString("active", v).apply()
        }

    /** Explicit pause state, decoupled from user-selected "direct" mode. */
    var paused: Boolean
        get() = cachedPaused ?: sp.getBoolean("paused", false).also { cachedPaused = it }
        set(v) {
            cachedPaused = v
            sp.edit().putBoolean("paused", v).apply()
        }

    var upTotal: Long
        get() = sp.getLong("traffic_up_total", 0L).coerceAtLeast(0L)
        private set(v) { sp.edit().putLong("traffic_up_total", v.coerceAtLeast(0L)).apply() }

    var downTotal: Long
        get() = sp.getLong("traffic_down_total", 0L).coerceAtLeast(0L)
        private set(v) { sp.edit().putLong("traffic_down_total", v.coerceAtLeast(0L)).apply() }

    fun saveTrafficTotals(up: Long, down: Long) {
        sp.edit()
            .putLong("traffic_up_total", up.coerceAtLeast(0L))
            .putLong("traffic_down_total", down.coerceAtLeast(0L))
            .apply()
    }

    fun resetTrafficTotals() {
        saveTrafficTotals(0L, 0L)
    }

    fun profile(id: String): Profile? = profiles.firstOrNull { it.id == id }

    fun upsert(p: Profile) {
        synchronized(cacheLock) {
            val list = profiles.toMutableList()
            val i = list.indexOfFirst { it.id == p.id }
            if (i >= 0) list[i] = p else list.add(p)
            profiles = list
        }
    }

    fun remove(id: String) {
        synchronized(cacheLock) {
            profiles = profiles.filterNot { it.id == id }
            if (activeId == id) activeId = ""
        }
    }

    fun newId(): String = UUID.randomUUID().toString().substring(0, 8)
}
