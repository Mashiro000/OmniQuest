package com.omniquest.app.omniguard

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

internal class OmniGuardStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val idGen = AtomicLong(System.currentTimeMillis())

    private val _logs = MutableStateFlow(loadLogs())
    val logs: StateFlow<List<GuardActionLogItem>> = _logs.asStateFlow()

    fun loadConfig(): OmniGuardConfig {
        val raw = prefs.getString(KEY_CONFIG, null) ?: return OmniGuardConfig()
        return runCatching {
            val o = JSONObject(raw)
            val perAppObj = o.optJSONObject("perAppPolicy")
            val perAppMap = buildMap {
                if (perAppObj != null) {
                    val keys = perAppObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, GuardPolicyLevel.fromCode(perAppObj.optString(k)))
                    }
                }
            }
            val originals = o.optJSONObject("originalModes")
            OmniGuardConfig(
                originalModes = originals?.keys()?.asSequence()?.associateWith { pkg ->
                    val modes = originals.getJSONObject(pkg)
                    modes.keys().asSequence().associateWith { key -> modes.getString(key) }
                }.orEmpty(),
                autoEnabled = o.optBoolean("autoEnabled", false),
                dryRunOnly = o.optBoolean("dryRunOnly", true),
                autoEnrollNewApps = o.optBoolean("autoEnrollNewApps", true),
                closeWindowHibernateEnabled = o.optBoolean("closeWindowHibernateEnabled", true),
                closeWindowDelaySeconds = o.optInt("closeWindowDelaySeconds", 4).coerceIn(2, 30),
                killAllOnHibernate = false,
                autoStandbyMinutes = o.optInt("autoStandbyMinutes", 10).coerceIn(1, 180),
                autoHibernateEnabled = o.optBoolean("autoHibernateEnabled", false),
                autoHibernateMinutes = o.optInt("autoHibernateMinutes", 30).coerceIn(5, 360),
                screenOffHibernateEnabled = o.optBoolean("screenOffHibernateEnabled", true),
                screenOffDelayMinutes = o.optInt("screenOffDelayMinutes", 2).coerceIn(1, 30),
                lowMemGuardEnabled = o.optBoolean("lowMemGuardEnabled", false),
                lowMemThresholdMb = o.optInt("lowMemThresholdMb", 1800).coerceIn(600, 4096),
                lowMemCooldownMinutes = o.optInt("lowMemCooldownMinutes", 5).coerceIn(1, 60),
                defaultPolicyLevel = GuardPolicyLevel.fromCode(o.optString("defaultPolicyLevel")),
                systemOptIns = o.optJSONArray("systemOptIns").toStringSet(),
                managedPackages = o.optJSONArray("managedPackages").toStringSet(),
                perAppPolicy = perAppMap,
                userProtectedPackages = o.optJSONArray("userProtectedPackages").toStringSet(),
                ignoredStaticVpnPackages = o.optJSONArray("ignoredStaticVpnPackages").toStringSet(),
                frozenPackages = o.optJSONArray("frozenPackages").toStringSet(),
                standbyPackages = o.optJSONArray("standbyPackages").toStringSet(),
                pendingRefreeze = o.optJSONArray("pendingRefreeze").toStringSet(),
                gamingSweep = o.optBoolean("gamingSweep", false),
                restrictedBgTrackedPackages = o.optJSONArray("restrictedBgTrackedPackages").toStringSet()
            )
        }.getOrDefault(OmniGuardConfig())
    }

    fun saveConfig(config: OmniGuardConfig) {
        val perAppObj = JSONObject().apply {
            config.perAppPolicy.forEach { (k, v) -> put(k, v.code) }
        }
        val o = JSONObject().apply {
            put("autoEnabled", config.autoEnabled)
            put("dryRunOnly", config.dryRunOnly)
            put("autoEnrollNewApps", config.autoEnrollNewApps)
            put("closeWindowHibernateEnabled", config.closeWindowHibernateEnabled)
            put("closeWindowDelaySeconds", config.closeWindowDelaySeconds)
            put("killAllOnHibernate", config.killAllOnHibernate)
            put("autoStandbyMinutes", config.autoStandbyMinutes)
            put("autoHibernateEnabled", config.autoHibernateEnabled)
            put("autoHibernateMinutes", config.autoHibernateMinutes)
            put("screenOffHibernateEnabled", config.screenOffHibernateEnabled)
            put("screenOffDelayMinutes", config.screenOffDelayMinutes)
            put("lowMemGuardEnabled", config.lowMemGuardEnabled)
            put("lowMemThresholdMb", config.lowMemThresholdMb)
            put("lowMemCooldownMinutes", config.lowMemCooldownMinutes)
            put("defaultPolicyLevel", config.defaultPolicyLevel.code)
            put("systemOptIns", JSONArray(config.systemOptIns.sorted()))
            put("managedPackages", JSONArray(config.managedPackages.sorted()))
            put("perAppPolicy", perAppObj)
            put("userProtectedPackages", JSONArray(config.userProtectedPackages.sorted()))
            put("ignoredStaticVpnPackages", JSONArray(config.ignoredStaticVpnPackages.sorted()))
            put("frozenPackages", JSONArray(config.frozenPackages.sorted()))
            put("standbyPackages", JSONArray(config.standbyPackages.sorted()))
            put("pendingRefreeze", JSONArray(config.pendingRefreeze.sorted()))
            put("gamingSweep", config.gamingSweep)
            put("originalModes", JSONObject().apply {
                config.originalModes.forEach { (pkg, modes) -> put(pkg, JSONObject(modes)) }
            })
            put("restrictedBgTrackedPackages", JSONArray(config.restrictedBgTrackedPackages.sorted()))
        }
        prefs.edit().putString(KEY_CONFIG, o.toString()).apply()
    }

    fun appendLog(
        packageName: String,
        appLabel: String,
        trigger: String,
        action: String,
        outcome: GuardActionOutcome,
        detail: String = "",
        memBeforeKb: Long? = null,
        memAfterKb: Long? = null
    ) {
        val item = GuardActionLogItem(
            id = idGen.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            packageName = packageName,
            appLabel = appLabel.ifBlank { packageName },
            trigger = trigger,
            action = action,
            outcome = outcome,
            detail = detail,
            memBeforeKb = memBeforeKb,
            memAfterKb = memAfterKb
        )
        val updated = (listOf(item) + _logs.value).take(MAX_LOGS)
        _logs.value = updated
        persistLogs(updated)
    }

    fun clearLogs() {
        _logs.value = emptyList()
        prefs.edit().remove(KEY_LOGS).apply()
    }

    private fun loadLogs(): List<GuardActionLogItem> {
        val raw = prefs.getString(KEY_LOGS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val outcome = GuardActionOutcome.entries.firstOrNull {
                        it.name == o.optString("outcome")
                    } ?: GuardActionOutcome.COMMAND_OK
                    add(
                        GuardActionLogItem(
                            id = o.optLong("id", i.toLong()),
                            timestampMs = o.optLong("timestampMs", 0L),
                            packageName = o.optString("packageName"),
                            appLabel = o.optString("appLabel"),
                            trigger = o.optString("trigger"),
                            action = o.optString("action"),
                            outcome = outcome,
                            detail = o.optString("detail"),
                            memBeforeKb = if (o.has("memBeforeKb")) o.optLong("memBeforeKb") else null,
                            memAfterKb = if (o.has("memAfterKb")) o.optLong("memAfterKb") else null
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistLogs(items: List<GuardActionLogItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("timestampMs", item.timestampMs)
                    put("packageName", item.packageName)
                    put("appLabel", item.appLabel)
                    put("trigger", item.trigger)
                    put("action", item.action)
                    put("outcome", item.outcome.name)
                    put("detail", item.detail)
                    item.memBeforeKb?.let { put("memBeforeKb", it) }
                    item.memAfterKb?.let { put("memAfterKb", it) }
                }
            )
        }
        prefs.edit().putString(KEY_LOGS, arr.toString()).apply()
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        return buildSet {
            for (i in 0 until length()) {
                val s = optString(i).trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "omniguard_store_v1"
        private const val KEY_CONFIG = "config_json"
        private const val KEY_LOGS = "logs_json"
        private const val MAX_LOGS = 200
    }
}
