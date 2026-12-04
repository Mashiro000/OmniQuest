package com.omniquest.app.keymapper

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class KeyMapperStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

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
        return parsed.copy(scenes = scenes)
    }

    fun save(config: KeyMapperConfig) {
        val encoded = runCatching { json.encodeToString(config) }.getOrNull() ?: return
        prefs.edit().putString(KEY_CONFIG, encoded).apply()
    }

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
        private const val PREFS_NAME = "omniquest_key_mapper"
        private const val KEY_CONFIG = "config_json_v2"
        private const val KEY_ROLLBACK = "rollback_snapshot_v2"
    }
}
