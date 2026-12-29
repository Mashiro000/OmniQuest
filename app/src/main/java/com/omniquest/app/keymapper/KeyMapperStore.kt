package com.omniquest.app.keymapper

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

internal class KeyMapperStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): KeyMapperConfig {
        val raw = prefs.getString(KEY_CONFIG, null) ?: return KeyMapperConfig()
        val parsed = runCatching { json.decodeFromString<KeyMapperConfig>(raw) }
            .getOrDefault(KeyMapperConfig())
        // 确保内置全局场景始终存在
        val scenes = if (parsed.scenes.none { it.id == KeyMappingRule.SCENE_GLOBAL_ID }) {
            KeyMapperConfig.defaultScenes() + parsed.scenes
        } else {
            parsed.scenes
        }
        // 兼容旧配置：若旧 JSON 未显式保存 appFilterMode 且已有黑名单包名，自动切为黑名单模式
        val migratedMode = if ("\"appFilterMode\"" !in raw &&
            parsed.appFilterMode == GlobalAppFilterMode.ALL &&
            parsed.globalExcludedPackages.isNotEmpty()
        ) {
            GlobalAppFilterMode.BLACKLIST
        } else {
            parsed.appFilterMode
        }
        val normalized = parsed.copy(scenes = scenes, appFilterMode = migratedMode)
        if (normalized != parsed) save(normalized)
        return normalized
    }

    fun save(config: KeyMapperConfig) {
        val encoded = runCatching { json.encodeToString(config) }.getOrNull() ?: return
        prefs.edit().putString(KEY_CONFIG, encoded).apply()
    }

    fun saveEmergencyPause(config: KeyMapperConfig): Boolean =
        prefs.edit().putString(KEY_CONFIG, json.encodeToString(config)).commit()

    fun saveRollbackSnapshot(config: KeyMapperConfig) {
        val encoded = runCatching { json.encodeToString(config) }.getOrNull() ?: return
        prefs.edit().putString(KEY_ROLLBACK, encoded).apply()
    }

    fun loadRollbackSnapshot(): KeyMapperConfig? {
        val raw = prefs.getString(KEY_ROLLBACK, null) ?: return null
        return runCatching { json.decodeFromString<KeyMapperConfig>(raw) }.getOrNull()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
        }

        fun decodeBackup(raw: String): KeyMapperConfig {
            val root = json.parseToJsonElement(raw).jsonObject
            return json.decodeFromJsonElement(KeyMapperConfig.serializer(), preserveUnknownActions(root))
                .also { require(it.formatVersion in 1..2) { "不支持的备份格式版本 ${it.formatVersion}" } }
        }

        private fun preserveUnknownActions(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> {
                val actionId = (element["actionType"] as? JsonPrimitive)?.contentOrNull
                if (actionId != null && KeyActionType.entries.none { it.name == actionId }) {
                    JsonObject(element + mapOf(
                        "actionType" to JsonPrimitive(KeyActionType.UNAVAILABLE.name),
                        "unknownActionId" to JsonPrimitive(actionId)
                    ))
                } else JsonObject(element.mapValues { preserveUnknownActions(it.value) })
            }
            is JsonArray -> JsonArray(element.map(::preserveUnknownActions))
            else -> element
        }

        private const val PREFS_NAME = "omniquest_key_mapper"
        private const val KEY_CONFIG = "config_json_v2"
        private const val KEY_ROLLBACK = "rollback_snapshot_v2"
    }
}
