package com.omniquest.core.database

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.omniquest.core.model.AppRepoSource
import com.omniquest.core.model.AppSettingsState
import com.omniquest.core.model.CaptureConfig
import com.omniquest.core.model.PerformanceOverlayConfig
import com.omniquest.core.model.SpatialWidgetConfig
import com.omniquest.core.model.SpatialWidgetType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.omniDataStore by preferencesDataStore(name = "omniquest_prefs")

class SettingsRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val keyAppSettings = stringPreferencesKey("app_settings_json")
    private val keyCaptureConfig = stringPreferencesKey("capture_config_json")
    private val keyOverlayConfig = stringPreferencesKey("overlay_config_json")
    private val keyWidgetsConfig = stringPreferencesKey("widgets_config_json")
    private val keyRepoSources = stringPreferencesKey("repo_sources_json")

    private val keyAiSecret = stringPreferencesKey("ai_key_encrypted")

    val settingsFlow: Flow<AppSettingsState> = context.omniDataStore.data.map { prefs ->
        loadSettings(prefs)
    }

    private fun loadSettings(prefs: androidx.datastore.preferences.core.Preferences): AppSettingsState {
        val state = prefs[keyAppSettings]?.let {
            runCatching { json.decodeFromString<AppSettingsState>(it) }.getOrNull()
        } ?: AppSettingsState()
        val stored = prefs[keyAiSecret] ?: return state
        val secret = runCatching { decryptAiKey(stored) }.getOrDefault("")
        return state.copy(aiApiKey = secret)
    }

    private fun getAiEncryptionKey(): SecretKey {
        val alias = "omniquest_ai_api_key"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
            }.generateKey()
    }

    private fun encryptAiKey(secret: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getAiEncryptionKey())
        val encrypted = cipher.doFinal(secret.toByteArray())
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decryptAiKey(encoded: String): String {
        val data = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getAiEncryptionKey(), GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }

    suspend fun migrateAiKey() {
        context.omniDataStore.edit { prefs ->
            if (prefs[keyAiSecret] != null) return@edit
            val state = loadSettings(prefs)
            if (state.aiApiKey.isBlank()) return@edit
            prefs[keyAiSecret] = encryptAiKey(state.aiApiKey)
            prefs[keyAppSettings] = json.encodeToString(state.copy(aiApiKey = ""))
        }
    }

    val captureConfigFlow: Flow<CaptureConfig> = context.omniDataStore.data.map { prefs ->
        prefs[keyCaptureConfig]?.let {
            runCatching { json.decodeFromString<CaptureConfig>(it) }.getOrNull()
        } ?: CaptureConfig()
    }

    val overlayConfigFlow: Flow<PerformanceOverlayConfig> = context.omniDataStore.data.map { prefs ->
        prefs[keyOverlayConfig]?.let {
            runCatching { json.decodeFromString<PerformanceOverlayConfig>(it) }.getOrNull()
        } ?: PerformanceOverlayConfig()
    }

    val widgetsFlow: Flow<List<SpatialWidgetConfig>> = context.omniDataStore.data.map { prefs ->
        prefs[keyWidgetsConfig]?.let {
            runCatching { json.decodeFromString<List<SpatialWidgetConfig>>(it) }.getOrNull()
        } ?: defaultWidgets()
    }

    val repoSourcesFlow: Flow<List<AppRepoSource>> = context.omniDataStore.data.map { prefs ->
        prefs[keyRepoSources]?.let {
            runCatching { json.decodeFromString<List<AppRepoSource>>(it) }.getOrNull()
        } ?: listOf(
            AppRepoSource("fdroid", "F-Droid 开源应用库", "https://f-droid.org/repo/index-v2.json", true)
        )
    }

    suspend fun updateSettings(transform: (AppSettingsState) -> AppSettingsState) {
        context.omniDataStore.edit { prefs ->
            val current = loadSettings(prefs)
            val updated = transform(current)
            if (current.aiApiKey != updated.aiApiKey || (prefs[keyAiSecret] == null && updated.aiApiKey.isNotBlank())) {
                if (updated.aiApiKey.isBlank()) prefs.remove(keyAiSecret)
                else prefs[keyAiSecret] = encryptAiKey(updated.aiApiKey)
            }
            prefs[keyAppSettings] = json.encodeToString(updated.copy(aiApiKey = ""))
        }
    }

    suspend fun updateCaptureConfig(config: CaptureConfig) {
        context.omniDataStore.edit { it[keyCaptureConfig] = json.encodeToString(config) }
    }

    suspend fun updateOverlayConfig(config: PerformanceOverlayConfig) {
        context.omniDataStore.edit { it[keyOverlayConfig] = json.encodeToString(config) }
    }

    suspend fun updateWidgets(widgets: List<SpatialWidgetConfig>) {
        context.omniDataStore.edit { it[keyWidgetsConfig] = json.encodeToString(widgets) }
    }

    suspend fun updateRepoSources(repos: List<AppRepoSource>) {
        context.omniDataStore.edit { it[keyRepoSources] = json.encodeToString(repos) }
    }

    suspend fun resetAllDefaults() {
        context.omniDataStore.edit { it.clear() }
    }

    fun defaultWidgets(): List<SpatialWidgetConfig> = SpatialWidgetType.entries.mapIndexed { idx, type ->
        SpatialWidgetConfig(
            id = "widget_${type.name.lowercase()}",
            type = type,
            enabled = idx < 2,
            opacity = 0.80f
        )
    }
}
