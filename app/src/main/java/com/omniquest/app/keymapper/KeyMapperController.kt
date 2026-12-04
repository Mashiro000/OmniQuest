package com.omniquest.app.keymapper

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.widget.Toast
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.lang.ref.WeakReference
import java.util.Calendar
import java.util.UUID

internal class KeyMapperController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway
) {
    private val store = KeyMapperStore(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

    private val _config = MutableStateFlow(store.load())
    val config: StateFlow<KeyMapperConfig> = _config.asStateFlow()

    private val _runtimeState = MutableStateFlow(KeyMapperRuntimeState())
    val runtimeState: StateFlow<KeyMapperRuntimeState> = _runtimeState.asStateFlow()

    private val _eventLogs = MutableStateFlow<List<KeyMapperEventLog>>(emptyList())
    val eventLogs: StateFlow<List<KeyMapperEventLog>> = _eventLogs.asStateFlow()

    private val _detectedKeys = MutableStateFlow<List<DetectedKeyEvent>>(emptyList())
    val detectedKeys: StateFlow<List<DetectedKeyEvent>> = _detectedKeys.asStateFlow()

    private val _dryRunTraces = MutableStateFlow<List<DryRunTrace>>(emptyList())
    val dryRunTraces: StateFlow<List<DryRunTrace>> = _dryRunTraces.asStateFlow()

    private val _conflicts = MutableStateFlow<List<KeyConflictItem>>(emptyList())
    val conflicts: StateFlow<List<KeyConflictItem>> = _conflicts.asStateFlow()

    private val _activeActionMenu = MutableStateFlow<KeyActionMenu?>(null)
    val activeActionMenu: StateFlow<KeyActionMenu?> = _activeActionMenu.asStateFlow()

    private val _macroRunProgress = MutableStateFlow<List<String>>(emptyList())
    val macroRunProgress: StateFlow<List<String>> = _macroRunProgress.asStateFlow()

    @Volatile
    private var serviceRef: WeakReference<OmniKeyMapperAccessibilityService>? = null

    @Volatile
    private var keyRecordCallback: ((Int, String, String) -> Unit)? = null

    @Volatile
    private var activeMacroJob: Job? = null

    private val engine = KeyMapperEngine(
        scope = scope,
        configProvider = { _config.value },
        envProvider = { devId, devName -> captureEnvironment(devId, devName) },
        dryRunStateProvider = {
            val r = _runtimeState.value
            Triple(r.dryRunEnabled, r.dryRunExecuteActions, r.dryRunTargetRuleId)
        },
        onExecuteRule = { rule, triggerKey, isRelease, env, sceneName ->
            executeRule(rule, triggerKey, isRelease, env, sceneName)
        },
        onReplayOriginalKey = { keyCode -> replayOriginalKey(keyCode) },
        onDryRunTrace = { trace ->
            _dryRunTraces.update { (listOf(trace) + it).take(40) }
        },
        onLogEvent = { keyCode, detail, rule, env, sceneName ->
            appendLog(
                keyCode = keyCode,
                detail = detail,
                rule = rule,
                env = env,
                sceneName = sceneName,
                success = true
            )
        }
    )

    init {
        refreshServiceState()
        refreshInputDevices()
        recomputeConflicts()
        scope.launch {
            shizuku.status.collect { status ->
                _runtimeState.update { it.copy(shizukuConnected = status.connected || commandGateway.isConnected) }
                if (status.connected) onPrivilegedBackendReady()
            }
        }
        scope.launch {
            commandGateway.connectionState.collect {
                val connected = commandGateway.isConnected || shizuku.status.value.connected
                _runtimeState.update { it.copy(shizukuConnected = connected) }
                if (connected) onPrivilegedBackendReady()
            }
        }
    }

    // region Capabilities & Service Auth

    private fun serviceComponentName(): String =
        ComponentName(context, OmniKeyMapperAccessibilityService::class.java).flattenToString()

    private fun serviceShortComponentName(): String =
        ComponentName(context, OmniKeyMapperAccessibilityService::class.java).flattenToShortString()

    fun hasWriteSecureSettings(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isAccessibilityServiceEnabledInSettings(): Boolean {
        val enabled = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
        if (!enabled) return false
        val services = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val full = serviceComponentName()
        val short = serviceShortComponentName()
        return services.split(':').any { entry ->
            val trimmed = entry.trim()
            trimmed.equals(full, ignoreCase = true) || trimmed.equals(short, ignoreCase = true)
        }
    }

    fun refreshServiceState() {
        val accEnabled = isAccessibilityServiceEnabledInSettings()
        val connected = serviceRef?.get() != null
        val writeSecure = hasWriteSecureSettings()
        val writeSettings = Settings.System.canWrite(context)
        val overlay = Settings.canDrawOverlays(context)
        val privConnected = shizuku.status.value.connected || commandGateway.isConnected
        val hasFlash = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        _runtimeState.update {
            it.copy(
                accessibilityEnabled = accEnabled,
                serviceConnected = connected,
                writeSecureSettingsGranted = writeSecure,
                writeSettingsGranted = writeSettings,
                overlayGranted = overlay,
                shizukuConnected = privConnected,
                hasFlashlight = hasFlash
            )
        }
    }

    /** 检查某项动作在当前设备上的实际可用状态（可用 / 需授权 / 当前设备不支持）。 */
    fun inspectActionCapability(type: KeyActionType): ActionCapabilityStatus {
        val rt = _runtimeState.value
        return when (type) {
            KeyActionType.TOGGLE_FLASHLIGHT ->
                if (rt.hasFlashlight) ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.UNSUPPORTED
            KeyActionType.GLOBAL_BACK,
            KeyActionType.GLOBAL_HOME,
            KeyActionType.GLOBAL_RECENTS,
            KeyActionType.GLOBAL_NOTIFICATIONS,
            KeyActionType.GLOBAL_QUICK_SETTINGS,
            KeyActionType.LOCK_SCREEN,
            KeyActionType.BLOCK_KEY ->
                if (rt.fullyActive) ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.NEEDS_PERMISSION
            KeyActionType.TAKE_SCREENSHOT ->
                if (rt.fullyActive || rt.shizukuConnected) ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.NEEDS_PERMISSION
            KeyActionType.SIMULATE_KEY,
            KeyActionType.INPUT_TEXT,
            KeyActionType.PASTE_CLIPBOARD,
            KeyActionType.SHELL_COMMAND ->
                if (rt.shizukuConnected) ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.NEEDS_PERMISSION
            KeyActionType.ADJUST_BRIGHTNESS,
            KeyActionType.TOGGLE_ROTATION ->
                if (rt.writeSettingsGranted || rt.shizukuConnected) ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.NEEDS_PERMISSION
            KeyActionType.TOGGLE_HUD ->
                if (rt.overlayGranted) ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.NEEDS_PERMISSION
            else -> ActionCapabilityStatus.AVAILABLE
        }
    }

    private suspend fun onPrivilegedBackendReady() {
        refreshServiceState()
        if (_config.value.masterEnabled && !isAccessibilityServiceEnabledInSettings()) {
            enableAccessibilityViaPrivilegedBridge(silent = true)
        }
    }

    suspend fun enableAccessibilityViaPrivilegedBridge(silent: Boolean = false): Result<String> =
        withContext(Dispatchers.IO) {
            val pkg = context.packageName
            val fullComponent = serviceComponentName()
            val shortComponent = serviceShortComponentName()

            if (hasWriteSecureSettings()) {
                val direct = runCatching {
                    val existing = Settings.Secure.getString(
                        context.contentResolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                    ).orEmpty()
                    val merged = mergeAccessibilityServices(existing, fullComponent, shortComponent)
                    Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged)
                    Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    "已直接通过 WRITE_SECURE_SETTINGS 启用按键映射服务"
                }
                if (direct.isSuccess && isAccessibilityServiceEnabledInSettings()) {
                    refreshServiceState()
                    if (!silent) _runtimeState.update { it.copy(lastAuthMessage = direct.getOrNull()) }
                    return@withContext direct
                }
            }

            if (!shizuku.status.value.connected && !commandGateway.isConnected) {
                val msg = "内置 Shizuku 未运行，请先启动 Shizuku 后一键授权，或前往系统无障碍设置手动开启"
                if (!silent) _runtimeState.update { it.copy(lastAuthMessage = msg) }
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val existingRaw = runPrivileged("settings get secure enabled_accessibility_services")
                .getOrDefault("").trim().takeUnless { it == "null" }.orEmpty()
            val merged = mergeAccessibilityServices(existingRaw, fullComponent, shortComponent).replace("'", "")
            val cmd = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || true" +
                " && appops set $pkg WRITE_SETTINGS allow 2>/dev/null || true" +
                " && appops set $pkg SYSTEM_ALERT_WINDOW allow 2>/dev/null || true" +
                " && settings put secure enabled_accessibility_services '$merged'" +
                " && settings put secure accessibility_enabled 1"
            val result = runPrivileged(cmd)
            refreshServiceState()
            if (result.isSuccess && isAccessibilityServiceEnabledInSettings()) {
                val msg = "已通过内置 Shizuku 自动授权并启用按键映射服务"
                _runtimeState.update { it.copy(lastAuthMessage = msg) }
                Result.success(msg)
            } else {
                val err = result.exceptionOrNull()?.message ?: "写入无障碍服务配置后回读未生效"
                if (!silent) _runtimeState.update { it.copy(lastAuthMessage = "授权失败：$err") }
                Result.failure(IllegalStateException(err))
            }
        }

    suspend fun disableAccessibilityViaPrivilegedBridge(): Result<String> = withContext(Dispatchers.IO) {
        val fullComponent = serviceComponentName()
        val shortComponent = serviceShortComponentName()
        fun removeSelf(existing: String): String =
            existing.split(':').map { it.trim() }.filter {
                it.isNotBlank() && !it.equals("null", true) &&
                    !it.equals(fullComponent, true) && !it.equals(shortComponent, true)
            }.joinToString(":")

        if (hasWriteSecureSettings()) {
            val res = runCatching {
                val existing = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, removeSelf(existing))
                "已停用按键映射无障碍服务"
            }
            refreshServiceState()
            if (res.isSuccess) return@withContext res
        }
        if (shizuku.status.value.connected || commandGateway.isConnected) {
            val existing = runPrivileged("settings get secure enabled_accessibility_services").getOrDefault("").trim()
            val updated = removeSelf(existing).replace("'", "")
            val res = runPrivileged("settings put secure enabled_accessibility_services '$updated'")
            refreshServiceState()
            return@withContext res.map { "已通过 Shizuku 停用按键映射无障碍服务" }
        }
        Result.failure(IllegalStateException("无可用特权通道"))
    }

    fun openAccessibilitySettingsFallback() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private suspend fun runPrivileged(command: String): Result<String> {
        if (shizuku.status.value.connected) {
            val res = shizuku.runShell(command)
            if (res.isSuccess) return res
        }
        if (commandGateway.isConnected) {
            return commandGateway.runShell(command, source = "KEY_MAPPER")
        }
        return Result.failure(IllegalStateException("Shizuku 与本地 ADB 均未连接"))
    }

    // endregion

    // region Devices (4. 设备)

    fun refreshInputDevices() {
        val mgr = inputManager ?: return
        val ids = runCatching { mgr.inputDeviceIds }.getOrDefault(IntArray(0))
        val existingById = _config.value.devices.associateBy { it.id }
        val connectedMap = LinkedHashMap<String, InputDeviceRecord>()

        for (devId in ids) {
            val dev = runCatching { mgr.getInputDevice(devId) }.getOrNull() ?: continue
            if (dev.isVirtual) continue
            val sources = dev.sources
            val isKeyOrPad = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD ||
                (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (!isKeyOrPad) continue

            val stableId = dev.descriptor.ifBlank { "${dev.vendorId}:${dev.productId}:${dev.name}" }
            val cat = classifyDevice(dev)
            val prev = existingById[stableId]
            connectedMap[stableId] = InputDeviceRecord(
                id = stableId,
                name = dev.name.ifBlank { "输入设备 #$devId" },
                alias = prev?.alias.orEmpty(),
                category = cat,
                connected = true,
                lastSeenMs = prev?.lastSeenMs ?: System.currentTimeMillis(),
                lastKeyCode = prev?.lastKeyCode ?: 0,
                vendorId = dev.vendorId,
                productId = dev.productId
            )
        }

        // 保留曾连接过但当前断开的历史设备（方便重命名或迁移绑定）
        val merged = buildList {
            addAll(connectedMap.values)
            existingById.values.filter { it.id !in connectedMap }.forEach { old ->
                add(old.copy(connected = false))
            }
        }
        updateConfig { it.copy(devices = merged) }
        evaluateAutoSceneSwitch("设备列表刷新")
    }

    private fun classifyDevice(dev: InputDevice): InputDeviceCategory {
        val sources = dev.sources
        val nameLower = dev.name.lowercase()
        return when {
            (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                "xbox" in nameLower || "dualshock" in nameLower || "dualsense" in nameLower ||
                "gamepad" in nameLower || "controller" in nameLower -> InputDeviceCategory.GAMEPAD
            !dev.isExternal -> InputDeviceCategory.BUILTIN
            "bluetooth" in nameLower || "bt" in nameLower || dev.vendorId == 0x05ac || dev.vendorId == 0x046d ->
                InputDeviceCategory.BLUETOOTH
            else -> InputDeviceCategory.USB
        }
    }

    fun renameDevice(deviceId: String, alias: String) {
        updateConfig { cfg ->
            cfg.copy(devices = cfg.devices.map { if (it.id == deviceId) it.copy(alias = alias.trim()) else it })
        }
    }

    fun copyDeviceRules(fromDeviceId: String, toDeviceId: String): Int {
        val sourceRules = _config.value.rules.filter { fromDeviceId in it.conditions.inputDeviceIds }
        if (sourceRules.isEmpty()) return 0
        val clones = sourceRules.map { rule ->
            val replaced = rule.conditions.inputDeviceIds.map { if (it == fromDeviceId) toDeviceId else it }.distinct()
            rule.copy(
                id = UUID.randomUUID().toString(),
                name = "${rule.displayTitle()} (复制)",
                conditions = rule.conditions.copy(inputDeviceIds = replaced)
            )
        }
        updateConfig { it.copy(rules = clones + it.rules) }
        return clones.size
    }

    // endregion

    // region Config, Rules, Scenes, Library CRUD

    fun updateConfig(transform: (KeyMapperConfig) -> KeyMapperConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        store.save(updated)
        recomputeConflicts()
        if (!updated.masterEnabled || updated.paused) {
            engine.reset()
        }
    }

    private fun recomputeConflicts() {
        _conflicts.value = KeyMapperEngine.analyzeConflicts(_config.value)
    }

    fun setMasterEnabled(enabled: Boolean) {
        updateConfig { it.copy(masterEnabled = enabled, paused = false) }
        if (enabled && !isAccessibilityServiceEnabledInSettings()) {
            scope.launch { enableAccessibilityViaPrivilegedBridge(silent = false) }
        }
    }

    fun setPaused(paused: Boolean) {
        updateConfig { it.copy(paused = paused) }
    }

    fun upsertRule(rule: KeyMappingRule) {
        updateConfig { cfg ->
            val exists = cfg.rules.any { it.id == rule.id }
            val next = if (exists) cfg.rules.map { if (it.id == rule.id) rule else it } else listOf(rule) + cfg.rules
            val recent = (rule.actions.map { it.actionType } + cfg.recentActionTypes).distinct().take(10)
            cfg.copy(rules = next, recentActionTypes = recent)
        }
    }

    fun duplicateRule(ruleId: String) {
        val target = _config.value.rules.firstOrNull { it.id == ruleId } ?: return
        upsertRule(target.copy(id = UUID.randomUUID().toString(), name = "${target.displayTitle()} (副本)"))
    }

    fun toggleRule(ruleId: String, enabled: Boolean) {
        updateConfig { cfg ->
            cfg.copy(rules = cfg.rules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it })
        }
    }

    fun batchToggleRules(ruleIds: Set<String>, enabled: Boolean) {
        updateConfig { cfg ->
            cfg.copy(rules = cfg.rules.map { if (it.id in ruleIds) it.copy(enabled = enabled) else it })
        }
    }

    fun batchMoveRulesToScene(ruleIds: Set<String>, sceneId: String) {
        updateConfig { cfg ->
            cfg.copy(rules = cfg.rules.map { if (it.id in ruleIds) it.copy(sceneId = sceneId) else it })
        }
    }

    fun batchDeleteRules(ruleIds: Set<String>) {
        updateConfig { cfg ->
            cfg.copy(rules = cfg.rules.filterNot { it.id in ruleIds })
        }
    }

    fun deleteRule(ruleId: String) {
        updateConfig { cfg -> cfg.copy(rules = cfg.rules.filterNot { it.id == ruleId }) }
    }

    // Scenes
    fun switchSceneManually(sceneId: String, temporary: Boolean = false) {
        val sceneName = _config.value.scenes.firstOrNull { it.id == sceneId }?.name ?: "全局"
        updateConfig {
            it.copy(
                activeSceneId = sceneId,
                manualSceneOverride = !temporary,
                lastSceneSwitchReason = if (temporary) "临时切换至「$sceneName」" else "手动切换至「$sceneName」"
            )
        }
    }

    fun clearManualSceneOverride() {
        updateConfig { it.copy(manualSceneOverride = false) }
        evaluateAutoSceneSwitch("恢复自动场景切换")
    }

    fun upsertScene(scene: KeyScene) {
        updateConfig { cfg ->
            val exists = cfg.scenes.any { it.id == scene.id }
            val next = if (exists) cfg.scenes.map { if (it.id == scene.id) scene else it } else cfg.scenes + scene
            cfg.copy(scenes = next)
        }
    }

    fun deleteScene(sceneId: String) {
        if (sceneId == KeyMappingRule.SCENE_GLOBAL_ID) return
        updateConfig { cfg ->
            val nextScenes = cfg.scenes.filterNot { it.id == sceneId }
            val nextRules = cfg.rules.map { if (it.sceneId == sceneId) it.copy(sceneId = KeyMappingRule.SCENE_GLOBAL_ID) else it }
            val nextActive = if (cfg.activeSceneId == sceneId) KeyMappingRule.SCENE_GLOBAL_ID else cfg.activeSceneId
            cfg.copy(scenes = nextScenes, rules = nextRules, activeSceneId = nextActive)
        }
    }

    private fun evaluateAutoSceneSwitch(triggerReason: String) {
        val cfg = _config.value
        if (cfg.manualSceneOverride) return
        val fgPkg = _runtimeState.value.foregroundPackage
        val connectedDeviceIds = cfg.devices.filter { it.connected }.map { it.id }.toSet()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

        val candidates = cfg.scenes
            .filter { it.id != KeyMappingRule.SCENE_GLOBAL_ID }
            .sortedByDescending { it.priority }

        for (sc in candidates) {
            val matchApp = sc.autoForegroundPackages.isNotEmpty() && fgPkg in sc.autoForegroundPackages
            val matchDev = sc.autoDeviceIds.isNotEmpty() && sc.autoDeviceIds.any { it in connectedDeviceIds }
            val matchTime = sc.autoTimeEnabled && (
                if (sc.autoStartHour <= sc.autoEndHour) hour in sc.autoStartHour..sc.autoEndHour
                else hour >= sc.autoStartHour || hour <= sc.autoEndHour
            )
            if (matchApp || matchDev || matchTime) {
                val why = when {
                    matchApp -> "前台应用命中 ($fgPkg)"
                    matchDev -> "外设已连接"
                    else -> "时间段命中 (${sc.autoStartHour}:00-${sc.autoEndHour}:00)"
                }
                if (cfg.activeSceneId != sc.id) {
                    updateConfig { it.copy(activeSceneId = sc.id, lastSceneSwitchReason = "$why → 「${sc.name}」") }
                }
                return
            }
        }
        if (cfg.activeSceneId != KeyMappingRule.SCENE_GLOBAL_ID) {
            updateConfig { it.copy(activeSceneId = KeyMappingRule.SCENE_GLOBAL_ID, lastSceneSwitchReason = "$triggerReason → 恢复「全局」") }
        }
    }

    // Action Library: Saved Actions / Macros / Action Menus
    fun upsertSavedAction(item: SavedActionItem) {
        updateConfig { cfg ->
            val exists = cfg.savedActions.any { it.id == item.id }
            val next = if (exists) cfg.savedActions.map { if (it.id == item.id) item else it } else listOf(item) + cfg.savedActions
            cfg.copy(savedActions = next)
        }
    }

    fun deleteSavedAction(id: String) {
        updateConfig { cfg -> cfg.copy(savedActions = cfg.savedActions.filterNot { it.id == id }) }
    }

    fun upsertMacro(macro: KeyMacro) {
        updateConfig { cfg ->
            val exists = cfg.macros.any { it.id == macro.id }
            val next = if (exists) cfg.macros.map { if (it.id == macro.id) macro else it } else listOf(macro) + cfg.macros
            cfg.copy(macros = next)
        }
    }

    fun deleteMacro(macroId: String) {
        updateConfig { cfg -> cfg.copy(macros = cfg.macros.filterNot { it.id == macroId }) }
    }

    fun upsertActionMenu(menu: KeyActionMenu) {
        updateConfig { cfg ->
            val exists = cfg.actionMenus.any { it.id == menu.id }
            val next = if (exists) cfg.actionMenus.map { if (it.id == menu.id) menu else it } else listOf(menu) + cfg.actionMenus
            cfg.copy(actionMenus = next)
        }
    }

    fun deleteActionMenu(menuId: String) {
        updateConfig { cfg -> cfg.copy(actionMenus = cfg.actionMenus.filterNot { it.id == menuId }) }
    }

    fun dismissActionMenu() {
        _activeActionMenu.value = null
    }

    // Impact Analysis (跨页面安全删除提示)
    fun findRulesUsingScene(sceneId: String): List<KeyMappingRule> =
        _config.value.rules.filter { it.sceneId == sceneId }

    fun findRulesUsingMacro(macroId: String): List<KeyMappingRule> =
        _config.value.rules.filter { r ->
            r.actions.any { it.macroId == macroId } || r.releaseActions.any { it.macroId == macroId }
        }

    fun findRulesUsingMenu(menuId: String): List<KeyMappingRule> =
        _config.value.rules.filter { r ->
            r.actions.any { it.menuId == menuId } || r.releaseActions.any { it.menuId == menuId }
        }

    fun findRulesUsingDevice(deviceId: String): List<KeyMappingRule> =
        _config.value.rules.filter { deviceId in it.conditions.inputDeviceIds }

    // endregion

    // region Dry-Run & Diagnostics (5. 测试与诊断)

    fun setDryRunConfig(enabled: Boolean, executeActions: Boolean, targetRuleId: String?) {
        _runtimeState.update {
            it.copy(
                dryRunEnabled = enabled,
                dryRunExecuteActions = executeActions,
                dryRunTargetRuleId = targetRuleId
            )
        }
    }

    fun clearDryRunTraces() {
        _dryRunTraces.value = emptyList()
    }

    fun clearLogs() {
        _eventLogs.value = emptyList()
    }

    fun clearDetectedKeys() {
        _detectedKeys.value = emptyList()
    }

    // endregion

    // region Backup & Migration (6.4)

    fun exportBackupJson(
        includeRules: Boolean = true,
        includeScenes: Boolean = true,
        includeLibrary: Boolean = true,
        onlyRuleIds: Set<String>? = null
    ): String {
        val cfg = _config.value
        val filtered = cfg.copy(
            rules = when {
                !includeRules -> emptyList()
                onlyRuleIds != null -> cfg.rules.filter { it.id in onlyRuleIds }
                else -> cfg.rules
            },
            scenes = if (includeScenes) cfg.scenes else emptyList(),
            savedActions = if (includeLibrary) cfg.savedActions else emptyList(),
            macros = if (includeLibrary) cfg.macros else emptyList(),
            actionMenus = if (includeLibrary) cfg.actionMenus else emptyList()
        )
        return store.json.encodeToString(filtered)
    }

    fun previewBackupImport(rawJson: String): Result<BackupImportPreview> = runCatching {
        val incoming = store.json.decodeFromString<KeyMapperConfig>(rawJson)
        val existingNames = _config.value.rules.map { it.displayTitle() }.toSet()
        val duplicates = incoming.rules.map { it.displayTitle() }.filter { it in existingNames }.distinct()
        BackupImportPreview(
            rulesCount = incoming.rules.size,
            scenesCount = incoming.scenes.size,
            macrosCount = incoming.macros.size,
            menusCount = incoming.actionMenus.size,
            savedActionsCount = incoming.savedActions.size,
            duplicateRuleNames = duplicates,
            rawJson = rawJson
        )
    }

    fun importBackupJson(rawJson: String, replaceExisting: Boolean): Result<String> = runCatching {
        val incoming = store.json.decodeFromString<KeyMapperConfig>(rawJson)
        // 批量导入前自动保存可恢复快照
        store.saveRollbackSnapshot(_config.value)
        updateConfig { current ->
            if (replaceExisting) {
                val scenes = if (incoming.scenes.none { it.id == KeyMappingRule.SCENE_GLOBAL_ID }) {
                    KeyMapperConfig.defaultScenes() + incoming.scenes
                } else incoming.scenes
                incoming.copy(scenes = scenes, devices = current.devices)
            } else {
                current.copy(
                    rules = (incoming.rules + current.rules).distinctBy { it.id },
                    scenes = (current.scenes + incoming.scenes).distinctBy { it.id },
                    savedActions = (current.savedActions + incoming.savedActions).distinctBy { it.id },
                    macros = (current.macros + incoming.macros).distinctBy { it.id },
                    actionMenus = (current.actionMenus + incoming.actionMenus).distinctBy { it.id }
                )
            }
        }
        "已导入 ${incoming.rules.size} 条规则、${incoming.scenes.size} 个场景、${incoming.macros.size} 个宏（已保留导入前快照）"
    }

    fun restoreRollbackSnapshot(): Result<String> {
        val snap = store.loadRollbackSnapshot() ?: return Result.failure(IllegalStateException("没有可恢复的导入前快照"))
        updateConfig { snap }
        return Result.success("已恢复至上次批量导入前的配置")
    }

    fun clearAllLocalData() {
        store.clearAll()
        _config.value = KeyMapperConfig()
        _eventLogs.value = emptyList()
        _detectedKeys.value = emptyList()
        _dryRunTraces.value = emptyList()
        recomputeConflicts()
    }

    // endregion

    // region Key Recording & Hardware Event Callbacks

    fun startRecordingKey(onKeyCaptured: (keyCode: Int, deviceId: String, deviceName: String) -> Unit) {
        keyRecordCallback = onKeyCaptured
        _runtimeState.update { it.copy(isRecordingKey = true) }
    }

    fun stopRecordingKey() {
        keyRecordCallback = null
        _runtimeState.update { it.copy(isRecordingKey = false) }
    }

    fun handleActivityKeyEvent(event: KeyEvent): Boolean {
        val (devId, devName) = resolveEventDevice(event)
        recordDetectedKey(event, devId, devName)
        val cb = keyRecordCallback ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode > 0) {
            mainHandler.post { cb(event.keyCode, devId, devName) }
            return true
        }
        return event.action == KeyEvent.ACTION_UP
    }

    internal fun onAccessibilityServiceConnected(service: OmniKeyMapperAccessibilityService) {
        serviceRef = WeakReference(service)
        refreshServiceState()
    }

    internal fun onAccessibilityServiceInterrupted() {
        engine.reset()
    }

    internal fun onAccessibilityServiceDisconnected(service: OmniKeyMapperAccessibilityService) {
        if (serviceRef?.get() === service) serviceRef = null
        engine.reset()
        refreshServiceState()
    }

    internal fun onForegroundPackageChanged(packageName: String) {
        _runtimeState.update { it.copy(foregroundPackage = packageName) }
        evaluateAutoSceneSwitch("前台应用切换")
    }

    internal fun handleAccessibilityKeyEvent(event: KeyEvent): Boolean {
        val (devId, devName) = resolveEventDevice(event)
        recordDetectedKey(event, devId, devName)

        val cb = keyRecordCallback
        if (cb != null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode > 0) {
                mainHandler.post { cb(event.keyCode, devId, devName) }
            }
            return true
        }
        return engine.onKeyEvent(event.keyCode, event.action, event.repeatCount, devId, devName)
    }

    private fun resolveEventDevice(event: KeyEvent): Pair<String, String> {
        val dev = event.device ?: return ("builtin" to "机身内置按键")
        val id = dev.descriptor.ifBlank { "${dev.vendorId}:${dev.productId}:${dev.name}" }
        val alias = _config.value.devices.firstOrNull { it.id == id }?.displayName()
        return id to (alias ?: dev.name.ifBlank { "输入设备 #${event.deviceId}" })
    }

    private fun recordDetectedKey(event: KeyEvent, devId: String, devName: String) {
        if (event.keyCode <= 0) return
        val actionLabel = when (event.action) {
            KeyEvent.ACTION_DOWN -> "按下"
            KeyEvent.ACTION_UP -> "松开"
            else -> "事件 ${event.action}"
        }
        val item = DetectedKeyEvent(
            keyCode = event.keyCode,
            keyName = KeyCodeCatalog.displayName(event.keyCode),
            actionLabel = actionLabel,
            isRepeat = event.repeatCount > 0,
            deviceId = devId,
            deviceName = devName
        )
        _detectedKeys.update { (listOf(item) + it).take(30) }
    }

    private fun captureEnvironment(deviceId: String, deviceName: String): KeyEnvironmentSnapshot {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return KeyEnvironmentSnapshot(
            foregroundPackage = _runtimeState.value.foregroundPackage,
            deviceId = deviceId,
            deviceName = deviceName,
            screenOn = powerManager?.isInteractive ?: true,
            isLocked = keyguardManager?.isKeyguardLocked ?: false,
            isLandscape = landscape,
            isCharging = charging,
            hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        )
    }

    // endregion

    // region Action & Macro Execution

    fun testRunActionSpec(spec: KeyActionSpec) {
        scope.launch {
            val res = executeSingleAction(spec)
            appendLog(
                keyCode = 0,
                detail = "试运行动作「${spec.summary()}」：${res.second}",
                rule = null,
                env = captureEnvironment("", "试运行"),
                sceneName = "动作库",
                success = res.first
            )
        }
    }

    fun testRunMacro(macro: KeyMacro) {
        activeMacroJob?.cancel()
        _macroRunProgress.value = listOf("开始试运行宏「${macro.name}」（共 ${macro.steps.size} 步）")
        activeMacroJob = scope.launch {
            for ((idx, step) in macro.steps.withIndex()) {
                val repeats = step.repeatCount.coerceIn(1, 20)
                for (r in 1..repeats) {
                    val (ok, msg) = executeSingleAction(step.action)
                    val tag = if (repeats > 1) "步骤 ${idx + 1} ($r/$repeats)" else "步骤 ${idx + 1}"
                    _macroRunProgress.update { it + "$tag · ${step.action.summary()} → ${if (ok) "成功" else "失败: $msg"}" }
                    if (!ok && !step.continueOnError) {
                        _macroRunProgress.update { it + "已按配置在失败处终止宏执行" }
                        return@launch
                    }
                }
            }
            _macroRunProgress.update { it + "宏试运行完成" }
        }
    }

    fun cancelMacroRun() {
        activeMacroJob?.cancel()
        activeMacroJob = null
        _macroRunProgress.update { it + "已手动取消宏执行" }
    }

    private fun executeRule(
        rule: KeyMappingRule,
        triggerKeyCode: Int,
        isRelease: Boolean,
        env: KeyEnvironmentSnapshot,
        sceneName: String
    ) {
        val specs = if (isRelease) rule.releaseActions else rule.actions
        if (specs.isEmpty()) return

        val cfg = _config.value
        if (cfg.hapticFeedback && !isRelease) performHapticFeedback()
        if (cfg.showTriggerToast && !isRelease) {
            mainHandler.post {
                Toast.makeText(context, "按键映射：${rule.displayTitle()}", Toast.LENGTH_SHORT).show()
            }
        }

        scope.launch {
            val start = SystemClock.elapsedRealtime()
            val stepResults = mutableListOf<String>()
            var allOk = true
            var missingPerm: String? = null
            for (spec in specs) {
                val (ok, msg, perm) = executeSingleActionWithPerm(spec)
                stepResults += "${spec.summary()}：${if (ok) "成功" else msg}"
                if (!ok) {
                    allOk = false
                    if (missingPerm == null) missingPerm = perm
                    if (!spec.continueOnError) break
                }
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            appendLog(
                keyCode = triggerKeyCode,
                detail = if (isRelease) "松开动作完成" else if (allOk) "执行成功" else "部分步骤失败",
                rule = rule,
                env = env,
                sceneName = sceneName,
                stepResults = stepResults,
                durationMs = elapsed,
                missingPermissionKey = missingPerm,
                success = allOk
            )
        }
    }

    private suspend fun executeSingleAction(spec: KeyActionSpec): Pair<Boolean, String> {
        val r = executeSingleActionWithPerm(spec)
        return r.first to r.second
    }

    private suspend fun executeSingleActionWithPerm(spec: KeyActionSpec): Triple<Boolean, String, String?> {
        val service = serviceRef?.get()
        return when (spec.actionType) {
            KeyActionType.GLOBAL_BACK -> runGlobalAction(service, AccessibilityService.GLOBAL_ACTION_BACK)
            KeyActionType.GLOBAL_HOME -> runGlobalAction(service, AccessibilityService.GLOBAL_ACTION_HOME)
            KeyActionType.GLOBAL_RECENTS -> runGlobalAction(service, AccessibilityService.GLOBAL_ACTION_RECENTS)
            KeyActionType.GLOBAL_NOTIFICATIONS -> runGlobalAction(service, AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            KeyActionType.GLOBAL_QUICK_SETTINGS -> runGlobalAction(service, AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            KeyActionType.LOCK_SCREEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    runGlobalAction(service, AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                } else Triple(false, "系统版本不支持锁屏动作", null)
            }
            KeyActionType.TAKE_SCREENSHOT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && service != null) {
                    val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                    Triple(ok, if (ok) "已截图" else "系统截图调用失败", null)
                } else {
                    val path = "/sdcard/Pictures/Screenshots/OmniQuest_${System.currentTimeMillis()}.png"
                    val res = runPrivileged("screencap -p '$path'")
                    if (res.isSuccess) Triple(true, "已保存 $path", null)
                    else Triple(false, res.exceptionOrNull()?.message ?: "需要无障碍或 Shizuku", "accessibility")
                }
            }
            KeyActionType.VOLUME_UP -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                Triple(true, "已调高音量", null)
            }
            KeyActionType.VOLUME_DOWN -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                Triple(true, "已调低音量", null)
            }
            KeyActionType.VOLUME_MUTE_TOGGLE -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                Triple(true, "已切换静音", null)
            }
            KeyActionType.MEDIA_PLAY_PAUSE -> { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); Triple(true, "已切换播放/暂停", null) }
            KeyActionType.MEDIA_NEXT -> { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); Triple(true, "已切下一首", null) }
            KeyActionType.MEDIA_PREVIOUS -> { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); Triple(true, "已切上一首", null) }

            KeyActionType.TOGGLE_FLASHLIGHT -> Triple(false, "当前头显无闪光灯硬件", null)
            KeyActionType.ADJUST_BRIGHTNESS -> {
                val cur = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                val next = (cur + spec.brightnessDelta).coerceIn(10, 255)
                if (Settings.System.canWrite(context)) {
                    Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
                    Triple(true, "亮度已设为 $next", null)
                } else {
                    val res = runPrivileged("settings put system screen_brightness $next")
                    if (res.isSuccess) Triple(true, "亮度已设为 $next", null)
                    else Triple(false, "缺少修改系统设置或 Shizuku 权限", "write_settings")
                }
            }
            KeyActionType.TOGGLE_ROTATION -> {
                val cur = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0)
                val next = if (cur == 0) 1 else 0
                val res = runPrivileged("settings put system accelerometer_rotation $next")
                if (res.isSuccess) Triple(true, "自动旋转已切换为 ${if (next == 1) "开" else "关"}", null)
                else Triple(false, "需要 Shizuku 或修改系统设置权限", "write_settings")
            }
            KeyActionType.TOGGLE_HUD -> {
                mainHandler.post {
                    val intent = Intent(context, SpatialOverlayService::class.java).setAction(SpatialOverlayService.ACTION_TOGGLE_HUD)
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                        else context.startService(intent)
                    }
                }
                Triple(true, "已切换性能 HUD", null)
            }
            KeyActionType.LAUNCH_APP -> {
                val pkg = spec.targetPackage.trim()
                if (pkg.isBlank()) Triple(false, "未指定应用包名", null)
                else {
                    val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (launchIntent != null) {
                        mainHandler.post { runCatching { context.startActivity(launchIntent) } }
                        Triple(true, "已启动 $pkg", null)
                    } else {
                        val res = runPrivileged("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
                        if (res.isSuccess) Triple(true, "已通过 Shizuku 启动 $pkg", null)
                        else Triple(false, "未找到可启动入口", null)
                    }
                }
            }
            KeyActionType.OPEN_URL -> {
                val url = spec.textOrUrl.trim()
                if (url.isBlank()) Triple(false, "链接为空", null)
                else {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                    Triple(ok, if (ok) "已打开链接" else "无法打开链接", null)
                }
            }
            KeyActionType.SIMULATE_KEY -> {
                val keys = spec.targetKeyCodes.filter { it > 0 }
                if (keys.isEmpty()) Triple(false, "未设置目标按键", null)
                else {
                    keys.forEach { engine.markReplayBypass(it) }
                    val cmd = if (keys.size == 1) "input keyevent ${keys.first()}"
                    else "input keycombination ${keys.joinToString(" ")}"
                    val res = runPrivileged(cmd)
                    if (res.isSuccess) Triple(true, "已发送 ${KeyCodeCatalog.formatTriggerKeys(keys)}", null)
                    else Triple(false, "模拟按键需要 Shizuku", "shizuku")
                }
            }
            KeyActionType.INPUT_TEXT -> {
                val txt = spec.textOrUrl.replace(" ", "%s").replace("'", "")
                val res = runPrivileged("input text '$txt'")
                if (res.isSuccess) Triple(true, "已输入文本", null)
                else Triple(false, "输入文本需要 Shizuku", "shizuku")
            }
            KeyActionType.PASTE_CLIPBOARD -> {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (clip.isBlank()) Triple(false, "剪贴板为空", null)
                else {
                    val escaped = clip.replace(" ", "%s").replace("'", "")
                    val res = runPrivileged("input text '$escaped'")
                    if (res.isSuccess) Triple(true, "已粘贴剪贴板文本", null)
                    else Triple(false, "粘贴需要 Shizuku", "shizuku")
                }
            }
            KeyActionType.DELAY -> {
                delay(spec.delayMs.coerceIn(20L, 15_000L))
                Triple(true, "等待 ${spec.delayMs}ms", null)
            }
            KeyActionType.RUN_MACRO -> {
                val macro = _config.value.macros.firstOrNull { it.id == spec.macroId }
                if (macro == null) Triple(false, "未找到目标宏", null)
                else {
                    var okAll = true
                    for (step in macro.steps) {
                        repeat(step.repeatCount.coerceIn(1, 20)) {
                            val r = executeSingleActionWithPerm(step.action)
                            if (!r.first) {
                                okAll = false
                                if (!step.continueOnError) return@repeat
                            }
                        }
                    }
                    Triple(okAll, if (okAll) "宏「${macro.name}」执行完毕" else "宏「${macro.name}」部分步骤失败", null)
                }
            }
            KeyActionType.OPEN_ACTION_MENU -> {
                val menu = _config.value.actionMenus.firstOrNull { it.id == spec.menuId }
                    ?: _config.value.actionMenus.firstOrNull()
                if (menu == null) Triple(false, "未找到目标动作菜单", null)
                else {
                    _activeActionMenu.value = menu
                    Triple(true, "已呼出动作菜单「${menu.name}」", null)
                }
            }
            KeyActionType.SEND_INTENT -> {
                val act = spec.intentAction.trim()
                if (act.isBlank()) Triple(false, "Intent Action 为空", null)
                else {
                    val res = runPrivileged("am broadcast -a '${act.replace("'", "")}'")
                    if (res.isSuccess) Triple(true, "已发送广播 $act", null)
                    else {
                        runCatching { context.sendBroadcast(Intent(act)) }
                        Triple(true, "已发送本地广播 $act", null)
                    }
                }
            }
            KeyActionType.SHELL_COMMAND -> {
                val cmd = spec.shellCommand.trim()
                if (cmd.isBlank()) Triple(false, "Shell 命令为空", null)
                else {
                    val res = runPrivileged(cmd)
                    if (res.isSuccess) Triple(true, "命令执行成功", null)
                    else Triple(false, res.exceptionOrNull()?.message ?: "需要 Shizuku", "shizuku")
                }
            }
            KeyActionType.BLOCK_KEY -> Triple(true, "已拦截原按键", null)
        }
    }

    private fun runGlobalAction(service: OmniKeyMapperAccessibilityService?, actionId: Int): Triple<Boolean, String, String?> {
        if (service == null) return Triple(false, "无障碍服务未连接", "accessibility")
        val ok = service.performGlobalAction(actionId)
        return Triple(ok, if (ok) "成功" else "系统拒绝执行", null)
    }

    private fun dispatchMediaKey(mediaKeyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, mediaKeyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, mediaKeyCode, 0))
    }

    private fun replayOriginalKey(keyCode: Int) {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP ->
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            KeyEvent.KEYCODE_VOLUME_DOWN ->
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            KeyEvent.KEYCODE_VOLUME_MUTE ->
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> dispatchMediaKey(keyCode)
            else -> {
                engine.markReplayBypass(keyCode)
                scope.launch { runPrivileged("input keyevent $keyCode") }
            }
        }
    }

    private fun performHapticFeedback() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(VibrationEffect.createOneShot(22L, 120))
            }
        }
    }

    private fun appendLog(
        keyCode: Int,
        detail: String,
        rule: KeyMappingRule?,
        env: KeyEnvironmentSnapshot,
        sceneName: String,
        stepResults: List<String> = emptyList(),
        durationMs: Long = 0L,
        missingPermissionKey: String? = null,
        success: Boolean
    ) {
        val cfg = _config.value
        if (!cfg.recordDiagnostics) return
        if (env.foregroundPackage.isNotBlank() && env.foregroundPackage in cfg.privacyExcludedPackages) return
        val entry = KeyMapperEventLog(
            keyCode = keyCode,
            keyName = if (keyCode > 0) KeyCodeCatalog.displayName(keyCode) else "动作试运行",
            detail = detail,
            matchedRuleId = rule?.id,
            matchedRuleName = rule?.displayTitle(),
            sceneName = sceneName,
            deviceName = env.deviceName,
            foregroundPackage = env.foregroundPackage,
            conditionSummary = rule?.conditions?.summary().orEmpty(),
            stepResults = stepResults,
            durationMs = durationMs,
            missingPermissionKey = missingPermissionKey,
            success = success
        )
        _eventLogs.update { (listOf(entry) + it).take(120) }
    }

    // endregion

    companion object {
        internal fun mergeAccessibilityServices(
            existing: String,
            fullComponent: String,
            shortComponent: String
        ): String {
            val items = existing.split(':')
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                .toMutableList()
            val alreadyPresent = items.any {
                it.equals(fullComponent, ignoreCase = true) || it.equals(shortComponent, ignoreCase = true)
            }
            if (!alreadyPresent) items.add(fullComponent)
            return items.joinToString(":")
        }
    }
}
