package com.omniquest.app.installerx

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class InstallerXStore(context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val dir = File(context.filesDir, "installerx").apply { mkdirs() }
    private val configsFile = File(dir, "configs.json")
    private val prefsFile = File(dir, "preferences.json")
    private val historyFile = File(dir, "history.json")

    private val _configs = MutableStateFlow<List<InstallerXConfig>>(emptyList())
    val configs: StateFlow<List<InstallerXConfig>> = _configs.asStateFlow()

    private val _preferences = MutableStateFlow(InstallerXPreferences())
    val preferences: StateFlow<InstallerXPreferences> = _preferences.asStateFlow()

    private val _history = MutableStateFlow<List<InstallerXHistoryItem>>(emptyList())
    val history: StateFlow<List<InstallerXHistoryItem>> = _history.asStateFlow()

    init {
        loadAll()
    }

    private fun loadAll() {
        val loadedConfigs = runCatching {
            if (configsFile.exists()) json.decodeFromString<List<InstallerXConfig>>(configsFile.readText())
            else emptyList()
        }.getOrDefault(emptyList())

        if (loadedConfigs.isEmpty()) {
            val defaults = defaultSeedConfigs()
            _configs.value = defaults
            saveConfigsInternal(defaults)
        } else {
            _configs.value = loadedConfigs
        }

        val loadedPrefs = runCatching {
            if (prefsFile.exists()) json.decodeFromString<InstallerXPreferences>(prefsFile.readText())
            else InstallerXPreferences()
        }.getOrDefault(InstallerXPreferences())
        _preferences.value = loadedPrefs

        val loadedHistory = runCatching {
            if (historyFile.exists()) json.decodeFromString<List<InstallerXHistoryItem>>(historyFile.readText())
            else emptyList()
        }.getOrDefault(emptyList())
        _history.value = loadedHistory.sortedByDescending { it.timestampMs }
    }

    private fun defaultSeedConfigs(): List<InstallerXConfig> = listOf(
        InstallerXConfig(
            id = "default",
            name = "默认配置",
            description = "跟随全局授权与对话框模式，自动绕过低 Target SDK 限制，支持测试包",
            isDefault = true,
            authorizer = InstallerXAuthorizer.GLOBAL,
            installMode = InstallerXInstallMode.GLOBAL,
            replaceExisting = true,
            allowTestOnly = true,
            bypassLowTargetSdk = true
        ),
        InstallerXConfig(
            id = "preset_silent_fast",
            name = "静默极速安装",
            description = "使用内置 Shizuku 后台静默安装，自动授予运行时权限",
            isDefault = false,
            authorizer = InstallerXAuthorizer.SHIZUKU,
            installMode = InstallerXInstallMode.AUTO_NOTIFICATION,
            replaceExisting = true,
            allowTestOnly = true,
            bypassLowTargetSdk = true,
            grantAllPermissions = true
        ),
        InstallerXConfig(
            id = "preset_downgrade_dev",
            name = "开发调试与降级",
            description = "允许版本降级 (-d)、测试包 (-t)、自定义安装者与安装后 Speed-Profile 优化",
            isDefault = false,
            authorizer = InstallerXAuthorizer.SHIZUKU,
            installMode = InstallerXInstallMode.DIALOG,
            replaceExisting = true,
            allowDowngrade = true,
            allowTestOnly = true,
            bypassLowTargetSdk = true,
            enableManualDexopt = true,
            dexoptMode = InstallerXDexoptMode.SPEED_PROFILE
        )
    )

    fun resolveConfigForCaller(callerPackage: String?): InstallerXConfig {
        val list = _configs.value
        if (!callerPackage.isNullOrBlank()) {
            list.firstOrNull { callerPackage in it.callerPackages }?.let { return it }
        }
        val defaultId = _preferences.value.defaultConfigId
        return list.firstOrNull { it.id == defaultId }
            ?: list.firstOrNull { it.isDefault }
            ?: list.first()
    }

    fun resolveEffectiveAuthorizer(config: InstallerXConfig): InstallerXAuthorizer =
        InstallerXAuthorizer.SHIZUKU

    fun resolveEffectiveInstallMode(config: InstallerXConfig): InstallerXInstallMode =
        if (config.installMode == InstallerXInstallMode.GLOBAL) _preferences.value.defaultInstallMode
        else config.installMode

    @Synchronized
    fun upsertConfig(config: InstallerXConfig) {
        val now = System.currentTimeMillis()
        val updated = config.copy(updatedAtMs = now)
        val current = _configs.value.toMutableList()
        val idx = current.indexOfFirst { it.id == updated.id }
        if (idx >= 0) current[idx] = updated else current.add(updated)
        if (updated.isDefault) {
            for (i in current.indices) {
                if (current[i].id != updated.id && current[i].isDefault) {
                    current[i] = current[i].copy(isDefault = false)
                }
            }
            updatePreferences { it.copy(defaultConfigId = updated.id) }
        }
        _configs.value = current
        saveConfigsInternal(current)
    }

    @Synchronized
    fun deleteConfig(configId: String) {
        val current = _configs.value.filterNot { it.id == configId }
        if (current.isEmpty()) return
        val normalized = if (current.none { it.isDefault }) {
            current.mapIndexed { idx, c -> if (idx == 0) c.copy(isDefault = true) else c }
        } else current
        _configs.value = normalized
        saveConfigsInternal(normalized)
        if (_preferences.value.defaultConfigId == configId) {
            updatePreferences { it.copy(defaultConfigId = normalized.first { c -> c.isDefault }.id) }
        }
    }

    @Synchronized
    fun setDefaultConfig(configId: String) {
        val normalized = _configs.value.map { it.copy(isDefault = it.id == configId) }
        _configs.value = normalized
        saveConfigsInternal(normalized)
        updatePreferences { it.copy(defaultConfigId = configId) }
    }

    @Synchronized
    fun updatePreferences(transform: (InstallerXPreferences) -> InstallerXPreferences) {
        val next = transform(_preferences.value)
        _preferences.value = next
        runCatching { atomicWrite(prefsFile, json.encodeToString(next)) }
    }

    @Synchronized
    fun addHistory(item: InstallerXHistoryItem) {
        val next = (listOf(item) + _history.value).take(500)
        _history.value = next
        runCatching { atomicWrite(historyFile, json.encodeToString(next)) }
    }

    @Synchronized
    fun clearHistory() {
        _history.value = emptyList()
        runCatching { atomicWrite(historyFile, "[]") }
    }

    private fun saveConfigsInternal(list: List<InstallerXConfig>) {
        runCatching { atomicWrite(configsFile, json.encodeToString(list)) }
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }
}
