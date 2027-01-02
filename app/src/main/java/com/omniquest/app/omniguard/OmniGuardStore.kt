package com.omniquest.app.omniguard

import android.content.Context
import com.omniquest.app.omniguard.daemon.decodeConfigJson
import com.omniquest.app.omniguard.daemon.decodeEventJson
import com.omniquest.app.omniguard.daemon.encodeConfigJson
import com.omniquest.app.omniguard.daemon.encodeEventJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * OmniGuard 持久化存储与旧版配置（v1 -> v2）一次性迁移：
 * - 旧版 managedPackages + perAppPolicy:
 *   - HIBERNATE / RESTRICT_BG -> GuardMode.FORCE_STOP
 *   - STANDBY -> GuardMode.STANDBY
 *   - FREEZE -> 移入独立的 frozenPackages（不再混在后台管理模式中）
 * - 旧版 systemOptIns -> 迁移到 userOverrides（软保护确认记录）
 * - 旧版 originalModes Map<String, Map<String, String>> -> OriginalAppState
 * - 取消默认 dry-run；旧版若曾开启 autoEnabled && !dryRunOnly 则迁移为 enabled=true, onboardingCompleted=true
 */
internal class OmniGuardStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val idGen = AtomicLong(System.currentTimeMillis() * 1000L)

    private val _events = MutableStateFlow(loadEvents())
    val events: StateFlow<List<GuardEvent>> = _events.asStateFlow()

    fun loadConfig(): OmniGuardConfig {
        val rawV2 = prefs.getString(KEY_CONFIG_V2, null)
        if (!rawV2.isNullOrBlank()) {
            return runCatching { decodeConfigJson(JSONObject(rawV2)) }.getOrDefault(OmniGuardConfig())
        }
        val rawLegacy = prefs.getString(KEY_CONFIG_LEGACY, null) ?: return OmniGuardConfig()
        val migrated = migrateLegacyConfigJson(rawLegacy)
        saveConfig(migrated)
        return migrated
    }

    fun saveConfig(config: OmniGuardConfig) {
        prefs.edit().putString(KEY_CONFIG_V2, encodeConfigJson(config).toString()).apply()
    }

    fun appendEvent(event: GuardEvent) {
        val normalized = if (event.id <= 0L) event.copy(id = idGen.incrementAndGet()) else event
        val current = _events.value
        if (current.any { it.id == normalized.id && it.timestampMs == normalized.timestampMs && it.packageName == normalized.packageName }) {
            return
        }
        val updated = (listOf(normalized) + current)
            .sortedByDescending { it.timestampMs }
            .take(MAX_EVENTS)
        _events.value = updated
        persistEvents(updated)
    }

    fun mergeDaemonEvents(daemonEvents: List<GuardEvent>, labelResolver: (String) -> String) {
        if (daemonEvents.isEmpty()) return
        val existingByKey = _events.value.associateBy { "${it.id}:${it.packageName}:${it.timestampMs}" }.toMutableMap()
        for (ev in daemonEvents) {
            val labeled = if (ev.appLabel.isBlank()) ev.copy(appLabel = labelResolver(ev.packageName)) else ev
            existingByKey["${labeled.id}:${labeled.packageName}:${labeled.timestampMs}"] = labeled
        }
        val merged = existingByKey.values.sortedByDescending { it.timestampMs }.take(MAX_EVENTS)
        _events.value = merged
        persistEvents(merged)
    }

    fun clearEvents() {
        _events.value = emptyList()
        prefs.edit().remove(KEY_EVENTS_V2).apply()
    }

    private fun loadEvents(): List<GuardEvent> {
        val raw = prefs.getString(KEY_EVENTS_V2, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(decodeEventJson(it)) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistEvents(items: List<GuardEvent>) {
        val arr = JSONArray()
        items.forEach { arr.put(encodeEventJson(it)) }
        prefs.edit().putString(KEY_EVENTS_V2, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "omniguard_store_v1"
        private const val KEY_CONFIG_LEGACY = "config_json"
        private const val KEY_CONFIG_V2 = "config_v2_json"
        private const val KEY_EVENTS_V2 = "events_v2_json"
        private const val MAX_EVENTS = 300

        /**
         * 纯函数旧配置迁移（基于 kotlinx.serialization.json，不依赖 Android org.json stub，便于 JVM 单测与真机一致）：
         * HIBERNATE / RESTRICT_BG -> FORCE_STOP；STANDBY -> STANDBY；FREEZE -> 独立冻结工具集合。
         */
        fun migrateLegacyConfigJson(rawJson: String): OmniGuardConfig {
            return runCatching {
                val o = Json.parseToJsonElement(rawJson).jsonObject
                if ((o["schemaVersion"]?.jsonPrimitive?.intOrNull ?: 1) >= 2 && o.containsKey("entries")) {
                    val entriesObj = o["entries"]?.jsonObject
                    val entries = buildMap {
                        entriesObj?.forEach { (pkg, elem) ->
                            val eObj = elem.jsonObject
                            put(
                                pkg,
                                GuardEntry(
                                    mode = GuardMode.fromCode(eObj["mode"]?.jsonPrimitive?.contentOrNull),
                                    allowSync = eObj["allowSync"]?.jsonPrimitive?.booleanOrNull ?: false,
                                    keepWhilePlaying = eObj["keepWhilePlaying"]?.jsonPrimitive?.booleanOrNull ?: true,
                                    escalateMinutes = (eObj["escalateMinutes"]?.jsonPrimitive?.intOrNull ?: 30).coerceIn(0, 360)
                                )
                            )
                        }
                    }
                    val origObj = o["originalModes"]?.jsonObject
                    val originals = buildMap {
                        origObj?.forEach { (pkg, elem) ->
                            val m = elem.jsonObject
                            put(
                                pkg,
                                OriginalAppState(
                                    runInBackground = m["runInBackground"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                                    runAnyInBackground = m["runAnyInBackground"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                                    standbyBucket = m["standbyBucket"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                                )
                            )
                        }
                    }
                    return OmniGuardConfig(
                        enabled = o["enabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                        onboardingCompleted = o["onboardingCompleted"]?.jsonPrimitive?.booleanOrNull ?: false,
                        entries = entries,
                        leaveDelaySeconds = (o["leaveDelaySeconds"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 60),
                        screenOffMinutes = (o["screenOffMinutes"]?.jsonPrimitive?.intOrNull ?: 2).coerceIn(0, 60),
                        lowMemAutoEnabled = o["lowMemAutoEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                        lowMemThresholdMb = (o["lowMemThresholdMb"]?.jsonPrimitive?.intOrNull ?: 1800).coerceIn(600, 4096),
                        originalModes = originals,
                        userOverrides = o["userOverrides"].toKotlinStringSet(),
                        frozenPackages = o["frozenPackages"].toKotlinStringSet(),
                        pendingRefreeze = o["pendingRefreeze"].toKotlinStringSet()
                    )
                }

                val defaultLevel = (o["defaultPolicyLevel"]?.jsonPrimitive?.contentOrNull ?: "HIBERNATE").uppercase()
                val managed = o["managedPackages"].toKotlinStringSet()
                val systemOptIns = o["systemOptIns"].toKotlinStringSet()
                val legacyFrozen = o["frozenPackages"].toKotlinStringSet().toMutableSet()
                val legacyPendingRefreeze = o["pendingRefreeze"].toKotlinStringSet()

                val perAppRaw = buildMap {
                    o["perAppPolicy"]?.jsonObject?.forEach { (pkg, elem) ->
                        elem.jsonPrimitive.contentOrNull?.let { put(pkg, it.uppercase()) }
                    }
                }

                val entries = linkedMapOf<String, GuardEntry>()
                val escalateMinutes = if (o["autoHibernateEnabled"]?.jsonPrimitive?.booleanOrNull == true) {
                    (o["autoHibernateMinutes"]?.jsonPrimitive?.intOrNull ?: 30).coerceIn(5, 360)
                } else 30

                for (pkg in managed) {
                    val policy = perAppRaw[pkg] ?: defaultLevel
                    if (policy == "FREEZE") {
                        // FREEZE 从后台管理拆出，移入独立冻结工具
                        legacyFrozen += pkg
                        continue
                    }
                    val mode = when (policy) {
                        "STANDBY" -> GuardMode.STANDBY
                        else -> GuardMode.FORCE_STOP // HIBERNATE / RESTRICT_BG 均映射为强停
                    }
                    entries[pkg] = GuardEntry(
                        mode = mode,
                        allowSync = false,
                        keepWhilePlaying = true,
                        escalateMinutes = escalateMinutes
                    )
                }

                val migratedOriginals = buildMap {
                    o["originalModes"]?.jsonObject?.forEach { (pkg, elem) ->
                        val modes = elem.jsonObject
                        put(
                            pkg,
                            OriginalAppState(
                                runInBackground = modes["RUN_IN_BACKGROUND"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                                runAnyInBackground = modes["RUN_ANY_IN_BACKGROUND"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                                standbyBucket = modes["STANDBY_BUCKET"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }

                val wasActiveReal = (o["autoEnabled"]?.jsonPrimitive?.booleanOrNull == true) &&
                    (o["dryRunOnly"]?.jsonPrimitive?.booleanOrNull != true)
                val leaveDelay = (o["closeWindowDelaySeconds"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(1, 60)
                val screenOffMins = if (o["screenOffHibernateEnabled"]?.jsonPrimitive?.booleanOrNull != false) {
                    (o["screenOffDelayMinutes"]?.jsonPrimitive?.intOrNull ?: 2).coerceIn(1, 60)
                } else 0

                OmniGuardConfig(
                    enabled = wasActiveReal,
                    onboardingCompleted = wasActiveReal || entries.isNotEmpty(),
                    entries = entries,
                    leaveDelaySeconds = leaveDelay,
                    screenOffMinutes = screenOffMins,
                    lowMemAutoEnabled = o["lowMemGuardEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                    lowMemThresholdMb = (o["lowMemThresholdMb"]?.jsonPrimitive?.intOrNull ?: 1800).coerceIn(600, 4096),
                    originalModes = migratedOriginals,
                    userOverrides = systemOptIns,
                    frozenPackages = legacyFrozen,
                    pendingRefreeze = legacyPendingRefreeze
                )
            }.getOrDefault(OmniGuardConfig())
        }

        private fun JsonElement?.toKotlinStringSet(): Set<String> {
            val arr = this as? JsonArray ?: return emptySet()
            return arr.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.toSet()
        }
    }
}
