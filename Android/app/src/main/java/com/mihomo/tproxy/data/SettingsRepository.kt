package com.mihomo.tproxy.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import com.mihomo.tproxy.model.RuleSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.tunClashDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mihomo_prefs",
    produceMigrations = { ctx -> listOf(SharedPreferencesMigration(ctx, "mihomo_store")) }
)

/**
 * DataStore-backed persistence for settings, subscriptions, pause state, controller secret,
 * and cumulative traffic totals. Automatically migrates legacy `mihomo_store` SharedPreferences
 * on first launch so existing users keep every subscription and preference intact.
 */
class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    constructor(ctx: Context) : this(ctx.applicationContext.tunClashDataStore)

    private val writeLock = Any()

    private val _secret = MutableStateFlow("")
    val secret: String get() = _secret.value

    private val _settings = MutableStateFlow(ProxySettings())
    val settings: StateFlow<ProxySettings> = _settings.asStateFlow()

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()

    private val _activeId = MutableStateFlow("")
    val activeId: StateFlow<String> = _activeId.asStateFlow()

    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _trafficTotals = MutableStateFlow(0L to 0L)
    val trafficTotals: StateFlow<Pair<Long, Long>> = _trafficTotals.asStateFlow()

    init {
        val initial = runBlocking(Dispatchers.IO) { dataStore.data.first() }
        hydrate(initial)
    }

    private fun hydrate(prefs: Preferences) {
        var sec = prefs[KEY_SECRET].orEmpty()
        if (sec.isBlank()) {
            sec = UUID.randomUUID().toString().replace("-", "").substring(0, 16)
            scope.launch { dataStore.edit { it[KEY_SECRET] = sec } }
        }
        _secret.value = sec
        _settings.value = decodeSettings(prefs[KEY_SETTINGS].orEmpty(), sec)
        _profiles.value = decodeProfiles(prefs[KEY_PROFILES].orEmpty())
        _activeId.value = prefs[KEY_ACTIVE].orEmpty()
        _paused.value = prefs[KEY_PAUSED] ?: false
        _trafficTotals.value = (prefs[KEY_UP_TOTAL] ?: 0L).coerceAtLeast(0L) to
            (prefs[KEY_DOWN_TOTAL] ?: 0L).coerceAtLeast(0L)
    }

    fun updateSettings(next: ProxySettings) {
        val normalized = if (next.secret.isBlank()) next.copy(secret = secret) else next
        synchronized(writeLock) {
            _settings.value = normalized
        }
        scope.launch { dataStore.edit { it[KEY_SETTINGS] = encodeSettings(_settings.value) } }
    }

    fun setPaused(paused: Boolean) {
        synchronized(writeLock) {
            if (_paused.value == paused) return
            _paused.value = paused
        }
        scope.launch { dataStore.edit { it[KEY_PAUSED] = _paused.value } }
    }

    fun setActiveId(id: String) {
        synchronized(writeLock) {
            _activeId.value = id
        }
        scope.launch { dataStore.edit { it[KEY_ACTIVE] = _activeId.value } }
    }

    fun profile(id: String): Profile? = _profiles.value.firstOrNull { it.id == id }

    fun replaceProfiles(list: List<Profile>) {
        val copy = list.toList()
        synchronized(writeLock) {
            _profiles.value = copy
        }
        scope.launch {
            dataStore.edit { it[KEY_PROFILES] = encodeProfiles(_profiles.value) }
        }
    }

    fun upsertProfile(p: Profile) {
        synchronized(writeLock) {
            val list = _profiles.value.toMutableList()
            val idx = list.indexOfFirst { it.id == p.id }
            if (idx >= 0) list[idx] = p else list.add(p)
            _profiles.value = list.toList()
        }
        scope.launch {
            // A slow earlier write must not persist a stale concurrent snapshot.
            dataStore.edit { it[KEY_PROFILES] = encodeProfiles(_profiles.value) }
        }
    }

    fun removeProfile(id: String) {
        synchronized(writeLock) {
            _profiles.value = _profiles.value.filterNot { it.id == id }
            if (_activeId.value == id) _activeId.value = ""
        }
        scope.launch {
            dataStore.edit {
                it[KEY_PROFILES] = encodeProfiles(_profiles.value)
                if (_activeId.value.isBlank()) it[KEY_ACTIVE] = ""
            }
        }
    }

    fun saveTrafficTotals(up: Long, down: Long) {
        val safeUp = up.coerceAtLeast(0L)
        val safeDown = down.coerceAtLeast(0L)
        _trafficTotals.value = safeUp to safeDown
        scope.launch {
            dataStore.edit {
                it[KEY_UP_TOTAL] = safeUp
                it[KEY_DOWN_TOTAL] = safeDown
            }
        }
    }

    fun resetTrafficTotals() {
        saveTrafficTotals(0L, 0L)
    }

    fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

    /** Ensures all prior asynchronous DataStore writes have completed before a JobService exits. */
    suspend fun flushWrites() {
        runCatching { dataStore.edit { } }
    }

    companion object {
        private val KEY_SETTINGS = stringPreferencesKey("settings")
        private val KEY_PROFILES = stringPreferencesKey("profiles")
        private val KEY_ACTIVE = stringPreferencesKey("active")
        private val KEY_SECRET = stringPreferencesKey("secret")
        private val KEY_PAUSED = booleanPreferencesKey("paused")
        private val KEY_UP_TOTAL = longPreferencesKey("traffic_up_total")
        private val KEY_DOWN_TOTAL = longPreferencesKey("traffic_down_total")

        internal fun decodeSettings(raw: String, secret: String): ProxySettings {
            val j = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrNull() ?: JSONObject()
            return ProxySettings(
                themeMode = j.optString("themeMode", "system"),
                dynamicColor = j.optBoolean("dynamicColor", true),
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
                wifiPolicyEnabled = j.optBoolean("wifiPolicyEnabled", false),
                wifiPolicyMode = j.optString("wifiPolicyMode", "blacklist"),
                wifiBlacklist = j.optString("wifiBlacklist", ""),
                wifiWhitelist = j.optString("wifiWhitelist", ""),
                proxyOnNonWifi = j.optBoolean("proxyOnNonWifi", true),
                nonWifiMode = j.optString("nonWifiMode", ""),
                customRulesTop = j.optString("customRulesTop", ""),
                customRulesBottom = j.optString("customRulesBottom", ""),
                secret = secret
            )
        }

        internal fun encodeSettings(v: ProxySettings): String {
            val j = JSONObject()
            j.put("themeMode", v.themeMode)
            j.put("dynamicColor", v.dynamicColor)
            j.put("mode", v.mode)
            j.put("rulePreset", v.rulePreset)
            j.put("dnsPreset", v.dnsPreset)
            j.put("customDns", v.customDns)
            j.put("ipv6", v.ipv6)
            j.put("tetherMode", v.tetherMode)
            j.put("tunStack", v.tunStack)
            j.put("mtu", v.mtu)
            j.put("logLevel", v.logLevel)
            j.put("perAppEnabled", v.perAppEnabled)
            j.put("perAppWhitelist", v.perAppWhitelist)
            j.put("perAppPackages", JSONArray(v.perAppPackages.toList()))
            j.put("adBlock", v.adBlock)
            j.put("adUpdateHours", v.adUpdateHours)
            j.put("subUpdateHours", v.subUpdateHours)
            j.put("autoFailover", v.autoFailover)
            j.put("mergeFilter", v.mergeFilter)
            j.put("skipTlsVerify", v.skipTlsVerify)
            j.put("notifyNetworkSwitch", v.notifyNetworkSwitch)
            j.put("overlayNetworkSwitch", v.overlayNetworkSwitch)
            j.put("adSources", JSONArray().apply {
                v.adSources.forEach { s ->
                    put(JSONObject().apply {
                        put("name", s.name); put("url", s.url)
                        put("behavior", s.behavior); put("format", s.format)
                        put("count", s.count); put("updatedAt", s.updatedAt)
                    })
                }
            })
            j.put("bootStart", v.bootStart)
            j.put("wifiPolicyEnabled", v.wifiPolicyEnabled)
            j.put("wifiPolicyMode", v.wifiPolicyMode)
            j.put("wifiBlacklist", v.wifiBlacklist)
            j.put("wifiWhitelist", v.wifiWhitelist)
            j.put("proxyOnNonWifi", v.proxyOnNonWifi)
            j.put("nonWifiMode", v.nonWifiMode)
            j.put("customRulesTop", v.customRulesTop)
            j.put("customRulesBottom", v.customRulesBottom)
            return j.toString()
        }

        internal fun decodeProfiles(raw: String): List<Profile> {
            val arr = runCatching { JSONArray(raw.ifBlank { "[]" }) }.getOrNull() ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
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
            }
        }

        internal fun encodeProfiles(list: List<Profile>): String {
            val arr = JSONArray()
            list.forEach { p ->
                val o = JSONObject()
                o.put("id", p.id); o.put("name", p.name); o.put("kind", p.kind)
                o.put("url", p.url); o.put("content", p.content)
                o.put("updatedAt", p.updatedAt); o.put("upload", p.upload)
                o.put("download", p.download); o.put("total", p.total)
                o.put("expire", p.expire); o.put("nodeCount", p.nodeCount)
                arr.put(o)
            }
            return arr.toString()
        }
    }
}
