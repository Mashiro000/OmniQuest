package com.omniquest.app.appvolume

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class AppVolumeStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun load(): AppVolumeConfig {
        val raw = prefs.getString(KEY_CONFIG, null) ?: return AppVolumeConfig()
        val parsed = runCatching { json.decodeFromString<AppVolumeConfig>(raw) }
            .getOrDefault(AppVolumeConfig())
        val scenes = if (parsed.scenes.isEmpty()) AppVolumeConfig.defaultScenes() else parsed.scenes
        return parsed.copy(scenes = scenes)
    }

    fun save(config: AppVolumeConfig) {
        val encoded = runCatching { json.encodeToString(config) }.getOrNull() ?: return
        prefs.edit().putString(KEY_CONFIG, encoded).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "omniquest_app_volume"
        private const val KEY_CONFIG = "config_json_v1"
    }
}
