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
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import com.omniquest.app.nav.QuestNavState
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import com.omniquest.app.appvolume.AppVolumePopupWindowActivity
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

    @Volatile
    private var lastCleanBackgroundAtMs: Long = 0L
    private val _waitingOverlayRule = MutableStateFlow<String?>(null)
    val waitingOverlayRule = _waitingOverlayRule.asStateFlow()
    private var overlayDecision: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private val runningRuleJobs = mutableMapOf<Pair<String, Boolean>, Job>()
    private val _ruleRunProgress = MutableStateFlow<List<String>>(emptyList())
    val ruleRunProgress = _ruleRunProgress.asStateFlow()
    private val _runningRuleIds = MutableStateFlow<Set<String>>(emptySet())
    val runningRuleIds = _runningRuleIds.asStateFlow()

    val shortcutRegistry = KeyShortcutRegistry(context, { _config.value }, ::selectShortcutProfile)
    val appActionDiscovery = AppActionDiscovery(context, ::runPrivileged)

    private val undoStack = ArrayDeque<KeyMapperConfig>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    fun undoLastChange(): Boolean {
        val previous = undoStack.removeLastOrNull() ?: return false
        _canUndo.value = undoStack.isNotEmpty()
        resetMappingSession()
        _config.value = previous
        store.save(previous)
        recomputeConflicts()
        return true
    }

    private fun selectShortcutProfile(id: String) = switchSceneManually(id)

    private data class LayerPress(val deviceId: String, val keyCode: Int)
    private var layerPress: LayerPress? = null
    private var layerTimeout: Job? = null
    private var lockedSceneId: String? = null
    private var recoveryVisible = false
    internal val detectingKeys = MutableStateFlow(false)
    private val authorizationWindow = MutableStateFlow(false)

    internal fun setAuthorizationWindow(visible: Boolean) {
        if (authorizationWindow.value == visible) return
        authorizationWindow.value = visible
        if (visible) resetMappingSession()
    }
    private val inputPresses = KeyPressReset()
    private val gamepadMotionMapper = GamepadMotionMapper()
    private val geteventParser = GeteventGamepadParser()
    private var privilegedGamepadJob: Job? = null
    private var recordingTimeout: Job? = null
    private val recentA11yEvents = HashMap<Pair<Int, Int>, Long>()

    private fun KeyMapperConfig.withRule(rule: KeyMappingRule): KeyMapperConfig {
        val rules = if (rules.any { it.id == rule.id }) {
            rules.map { if (it.id == rule.id) rule else it }
        } else listOf(rule) + rules
        val recent = (rule.actions.map { it.actionType } + recentActionTypes).distinct().take(10)
        return copy(rules = rules, recentActionTypes = recent)
    }

    private val safetyChord = VolumeSafetyChord()
    private val emergencyTimeout = Runnable {
        if (safetyChord.nextDeadline()?.let { it <= SystemClock.uptimeMillis() } == true && config.value.needsKeyFilter()) {
            val saved = emergencyPause()
            Toast.makeText(context, if (saved) "已暂停全部按键映射" else "已暂停，但保存失败", Toast.LENGTH_LONG).show()
        }
    }

    private fun trackVolume(device: String, key: Int, action: Int) {
        if (key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN) return
        if (!config.value.needsKeyFilter()) return
        safetyChord.update(device, key, action, SystemClock.uptimeMillis())
        mainHandler.removeCallbacks(emergencyTimeout)
        safetyChord.nextDeadline()?.let { mainHandler.postAtTime(emergencyTimeout, it) }
    }

    internal fun emergencyPause(): Boolean {
        setDryRunConfig(false, false, null)
        detectingKeys.value = false
        val paused = config.value.copy(paused = true)
        _config.value = paused
        undoStack.clear()
        _canUndo.value = false
        serviceRef?.get()?.setKeyFiltering(false)
        stopPrivilegedGamepadMonitor()
        return runCatching { store.saveEmergencyPause(paused) }.getOrDefault(false)
    }

    private fun resetMappingSession(keepRecording: Boolean = false) {
        safetyChord.reset()
        mainHandler.removeCallbacks(emergencyTimeout)
        if (!keepRecording) stopRecordingKey()
        exitLayer()
        inputPresses.invalidateHeld()
        gamepadMotionMapper.reset()
        engine.reset()
        runningRuleJobs.values.toList().forEach { it.cancel() }
    }

    fun setRecoveryVisible(visible: Boolean) {
        recoveryVisible = visible
        resetMappingSession()
    }

    private val engine = KeyMapperEngine(
        scope = CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate),
        configProvider = {
            val saved = _config.value
            _runtimeState.value.layerSceneId?.let { saved.copy(activeSceneId = it) } ?: saved
        },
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
        inputManager?.registerInputDeviceListener(object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = refreshInputDevices()
            override fun onInputDeviceChanged(deviceId: Int) = refreshInputDevices()
            override fun onInputDeviceRemoved(deviceId: Int) {
                resetMappingSession()
                refreshInputDevices()
            }
        }, mainHandler)
        recomputeConflicts()
        val inputRequested = combine(config, runtimeState, detectingKeys) { cfg, rt, detecting ->
            cfg.needsKeyFilter(rt.isRecordingKey, rt.dryRunEnabled, detecting = detecting)
        }.distinctUntilChanged()
        scope.launch(Dispatchers.Main.immediate) {
            combine(inputRequested, AppVolumePopupWindowActivity.popupVisibility, authorizationWindow) { requested, popup, protected ->
                !protected && (requested || popup)
            }.distinctUntilChanged().collect { serviceRef?.get()?.setKeyFiltering(it) }
        }
        scope.launch {
            combine(inputRequested, shizuku.status, commandGateway.connectionState) { requested, status, _ ->
                Triple(requested, status.connected, commandGateway.isConnected)
            }.distinctUntilChanged().collect { (mapping, privileged, connected) ->
                refreshServiceState()
                if (mapping && (privileged || connected) && !isAccessibilityServiceEnabledInSettings()) {
                    enableAccessibilityViaPrivilegedBridge(silent = true)
                }
                withContext(Dispatchers.Main.immediate) {
                    if (privileged && mapping) startPrivilegedGamepadMonitor()
                    else stopPrivilegedGamepadMonitor()
                }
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
            KeyActionType.APP_SHORTCUT -> if (shortcutRegistry.hasShortcutHostPermission())
                ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.NEEDS_PERMISSION
            KeyActionType.UNAVAILABLE -> ActionCapabilityStatus.UNSUPPORTED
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
            KeyActionType.TOGGLE_HUD, KeyActionType.START_MONITOR ->
                if (QuestNavState.isXrHeadset() || rt.overlayGranted) ActionCapabilityStatus.AVAILABLE else ActionCapabilityStatus.NEEDS_PERMISSION
            else -> ActionCapabilityStatus.AVAILABLE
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
                (if (QuestNavState.isXrHeadset()) "" else " && appops set $pkg SYSTEM_ALERT_WINDOW allow 2>/dev/null || true") +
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
            if (devId < 0) continue
            val sources = dev.sources
            val isGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (dev.isVirtual && !isGamepad) continue
            val isKeyOrPad = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD || isGamepad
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
                conditions = rule.conditions.copy(inputDeviceIds = replaced),
                enabled = rule.enabled
            )
        }
        updateConfig { it.copy(rules = clones + it.rules) }
        return clones.size
    }

    // endregion

    // region Config, Rules, Scenes, Library CRUD

    fun updateConfig(transform: (KeyMapperConfig) -> KeyMapperConfig) {
        val previous = _config.value
        val updated = transform(previous)
        if (updated == previous) return
        if (undoStack.size >= 20) undoStack.removeFirst()
        undoStack.addLast(previous)
        _canUndo.value = true
        if (updated.rules != previous.rules || updated.scenes != previous.scenes ||
            updated.activeSceneId != previous.activeSceneId || updated.paused != previous.paused ||
            updated.masterEnabled != previous.masterEnabled
        ) {
            resetMappingSession()
        }
        _config.value = updated
        store.save(updated)
        recomputeConflicts()
    }

    private fun recomputeConflicts() {
        _conflicts.value = KeyMapperEngine.analyzeConflicts(_config.value)
    }

    fun setMasterEnabled(enabled: Boolean) {
        updateConfig { it.copy(masterEnabled = enabled) }
        if (enabled) {
            if (!isAccessibilityServiceEnabledInSettings()) {
                scope.launch { enableAccessibilityViaPrivilegedBridge(silent = false) }
            }
        }
    }

    fun setPaused(paused: Boolean) {
        if (paused) {
            resetMappingSession()
        }
        updateConfig { it.copy(paused = paused) }
    }

    fun setGlobalAppFilterMode(mode: GlobalAppFilterMode) {
        updateConfig { it.copy(appFilterMode = mode) }
    }

    fun setAllowTriggerOnSystemHome(allow: Boolean) {
        updateConfig { it.copy(allowTriggerOnSystemHome = allow) }
    }

    fun toggleGlobalFilterPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return
        updateConfig { cfg ->
            when (cfg.appFilterMode) {
                GlobalAppFilterMode.BLACKLIST -> {
                    val next = if (pkg in cfg.globalExcludedPackages) cfg.globalExcludedPackages - pkg else cfg.globalExcludedPackages + pkg
                    cfg.copy(globalExcludedPackages = next)
                }
                GlobalAppFilterMode.WHITELIST -> {
                    val next = if (pkg in cfg.globalIncludedPackages) cfg.globalIncludedPackages - pkg else cfg.globalIncludedPackages + pkg
                    cfg.copy(globalIncludedPackages = next)
                }
                GlobalAppFilterMode.ALL -> cfg
            }
        }
    }

    fun clearGlobalFilterPackages() {
        updateConfig { cfg ->
            when (cfg.appFilterMode) {
                GlobalAppFilterMode.BLACKLIST -> cfg.copy(globalExcludedPackages = emptyList())
                GlobalAppFilterMode.WHITELIST -> cfg.copy(globalIncludedPackages = emptyList())
                GlobalAppFilterMode.ALL -> cfg
            }
        }
    }

    fun upsertRule(rule: KeyMappingRule) {
        updateConfig { it.withRule(rule) }
    }

    fun upsertRuleForced(rule: KeyMappingRule, disableConflictingIds: Set<String> = emptySet()) {
        val forced = rule.copy(enabled = true, forceEnabled = true)
        updateConfig { cfg ->
            val base = cfg.withRule(forced)
            if (disableConflictingIds.isEmpty()) base
            else base.copy(rules = base.rules.map { if (it.id in disableConflictingIds && it.id != forced.id) it.copy(enabled = false) else it })
        }
    }

    fun enableRuleForced(ruleId: String, disableConflictingIds: Set<String> = emptySet()) {
        updateConfig { cfg ->
            cfg.copy(
                rules = cfg.rules.map { rule ->
                    when {
                        rule.id == ruleId -> rule.copy(enabled = true, forceEnabled = true)
                        rule.id in disableConflictingIds -> rule.copy(enabled = false)
                        else -> rule
                    }
                }
            )
        }
    }

    fun duplicateRule(ruleId: String) {
        val target = _config.value.rules.firstOrNull { it.id == ruleId } ?: return
        upsertRule(target.copy(id = UUID.randomUUID().toString(), name = "${target.displayTitle()} (副本)"))
    }

    fun toggleRule(ruleId: String, enabled: Boolean) {
        batchToggleRules(setOf(ruleId), enabled)
    }

    fun batchToggleRules(ruleIds: Set<String>, enabled: Boolean) {
        updateConfig { cfg ->
            val rules = cfg.rules.map { rule ->
                if (rule.id !in ruleIds || rule.enabled == enabled) rule
                else if (enabled && KeyProtection.unsupportedReason(rule) != null) rule
                else rule.copy(enabled = enabled)
            }
            cfg.copy(rules = rules)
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

    fun findVolumeOverlayRule(): KeyMappingRule? {
        val rules = _config.value.rules
        return rules.firstOrNull { it.id == VOLUME_OVERLAY_HOTKEY_RULE_ID }
            ?: rules.firstOrNull { rule ->
                rule.actions.any { it.actionType == KeyActionType.TOGGLE_VOLUME_PANEL }
            }
    }

    fun findConflictingRules(
        keyCode: Int,
        triggerType: KeyTriggerType,
        excludeRuleId: String? = null
    ): List<KeyMappingRule> {
        return _config.value.rules.filter { rule ->
            rule.enabled &&
                rule.id != excludeRuleId &&
                rule.triggerType == triggerType &&
                rule.triggerKeyCodes == listOf(keyCode)
        }
    }

    fun bindVolumeOverlayHotkey(
        keyCode: Int,
        triggerType: KeyTriggerType = KeyTriggerType.SHORT_PRESS
    ): Result<String> {
        val protection = KeyProtection.binding(keyCode)
        if (protection.unsupported) {
            return Result.failure(IllegalArgumentException("${protection.level.label}：${protection.reason}"))
        }
        val existing = findVolumeOverlayRule()
        val ruleId = existing?.id ?: VOLUME_OVERLAY_HOTKEY_RULE_ID
        val newRule = KeyMappingRule(
            id = ruleId,
            name = "应用音量快捷面板",
            note = "全局唤出或隐藏独立应用音量弹窗",
            group = "应用音量",
            enabled = true,
            triggerKeyCodes = listOf(keyCode),
            triggerType = triggerType,
            actions = listOf(KeyActionSpec(actionType = KeyActionType.TOGGLE_VOLUME_PANEL)),
            keyBehavior = KeyBehaviorMode.INTERCEPT_ON_MATCH,
            priority = 80
        )
        updateConfig { cfg ->
            val replaced = cfg.rules.any { it.id == ruleId }
            val nextRules = if (replaced) {
                cfg.rules.map { if (it.id == ruleId) newRule else it }
            } else {
                listOf(newRule) + cfg.rules
            }
            cfg.copy(rules = nextRules)
        }
        val keyLabel = "${triggerType.shortLabel} ${KeyCodeCatalog.displayName(keyCode)}"
        return Result.success("已绑定全局快捷键：$keyLabel")
    }

    fun clearVolumeOverlayHotkey() {
        val existing = findVolumeOverlayRule() ?: return
        deleteRule(existing.id)
    }

    // Scenes
    fun switchSceneManually(sceneId: String, temporary: Boolean = false) {
        val scene = _config.value.scenes.firstOrNull { it.id == sceneId && it.enabled } ?: return
        lockedSceneId = sceneId.takeIf { temporary }
        updateConfig {
            it.copy(
                activeSceneId = sceneId,
                preferredSceneId = if (temporary) it.preferredSceneId else sceneId,
                manualSceneOverride = false,
                lastSceneSwitchReason = if (temporary) "临时锁定「${scene.name}」" else "手动选择「${scene.name}」"
            )
        }
    }

    fun clearManualSceneOverride() {
        lockedSceneId = null
        updateConfig { it.copy(manualSceneOverride = false) }
        evaluateAutoSceneSwitch("恢复自动场景切换")
    }

    fun duplicateScene(scene: KeyScene) {
        val id = UUID.randomUUID().toString()
        updateConfig { cfg ->
            cfg.copy(
                scenes = cfg.scenes + scene.copy(id = id, name = "${scene.name} (副本)", isBuiltIn = false, holdLayerKeyCode = null),
                rules = cfg.rules + cfg.rules.filter { it.sceneId == scene.id }
                    .map { it.copy(id = UUID.randomUUID().toString(), sceneId = id) }
            )
        }
    }

    fun exitLayer() {
        if (layerPress == null) return
        layerPress = null
        inputPresses.invalidateHeld()
        layerTimeout?.cancel()
        layerTimeout = null
        _runtimeState.update { it.copy(layerSceneId = null) }
        engine.reset()
    }

    fun upsertScene(scene: KeyScene) {
        updateConfig { cfg ->
            val exists = cfg.scenes.any { it.id == scene.id }
            val next = if (exists) cfg.scenes.map { if (it.id == scene.id) scene else it } else cfg.scenes + scene
            cfg.copy(scenes = next)
        }
        if (!scene.enabled && _config.value.activeSceneId == scene.id) {
            lockedSceneId = null
            updateConfig { it.copy(manualSceneOverride = false) }
        }
        if (!scene.enabled && _runtimeState.value.layerSceneId == scene.id) exitLayer()
        evaluateAutoSceneSwitch("配置变更")
    }

    fun deleteScene(sceneId: String) {
        if (sceneId == KeyMappingRule.SCENE_GLOBAL_ID) return
        if (lockedSceneId == sceneId) lockedSceneId = null
        if (_runtimeState.value.layerSceneId == sceneId) exitLayer()
        updateConfig { cfg ->
            val nextScenes = cfg.scenes.filterNot { it.id == sceneId }
            val nextRules = cfg.rules.map { if (it.sceneId == sceneId) it.copy(sceneId = KeyMappingRule.SCENE_GLOBAL_ID) else it }
            val nextActive = if (cfg.activeSceneId == sceneId) KeyMappingRule.SCENE_GLOBAL_ID else cfg.activeSceneId
            cfg.copy(
                scenes = nextScenes,
                rules = nextRules,
                activeSceneId = nextActive,
                preferredSceneId = if (cfg.preferredSceneId == sceneId) KeyMappingRule.SCENE_GLOBAL_ID else cfg.preferredSceneId,
                manualSceneOverride = cfg.manualSceneOverride && cfg.activeSceneId != sceneId
            )
        }
        evaluateAutoSceneSwitch("配置已删除")
    }

    private fun evaluateAutoSceneSwitch(triggerReason: String) {
        val cfg = _config.value
        if (cfg.manualSceneOverride || lockedSceneId != null) return
        val fgPkg = _runtimeState.value.foregroundPackage
        val connectedDeviceIds = cfg.devices.filter { it.connected }.map { it.id }.toSet()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

        val candidates = cfg.scenes
            .filter { it.id != KeyMappingRule.SCENE_GLOBAL_ID && it.enabled && it.holdLayerKeyCode == null }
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
        val fallback = cfg.scenes.firstOrNull { it.id == cfg.preferredSceneId && it.enabled }
            ?: cfg.scenes.first { it.id == KeyMappingRule.SCENE_GLOBAL_ID }
        if (cfg.activeSceneId != fallback.id) {
            updateConfig { it.copy(activeSceneId = fallback.id, lastSceneSwitchReason = "$triggerReason · 恢复「${fallback.name}」") }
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
        resetMappingSession()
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
        onlyRuleIds: Set<String>? = null,
        onlySceneId: String? = null
    ): String {
        val cfg = _config.value
        val filtered = cfg.copy(
            formatVersion = 2,
            rules = when {
                !includeRules -> emptyList()
                onlySceneId != null -> cfg.rules.filter { it.sceneId == onlySceneId }
                onlyRuleIds != null -> cfg.rules.filter { it.id in onlyRuleIds }
                else -> cfg.rules
            },
            scenes = if (includeScenes) cfg.scenes.filter { onlySceneId == null || it.id == onlySceneId } else emptyList(),
            savedActions = if (includeLibrary) cfg.savedActions else emptyList(),
            macros = if (includeLibrary) cfg.macros else emptyList(),
            actionMenus = if (includeLibrary) cfg.actionMenus else emptyList()
        )
        return KeyMapperStore.json.encodeToString(filtered)
    }

    fun previewBackupImport(rawJson: String): Result<BackupImportPreview> = runCatching {
        val incoming = KeyMapperStore.decodeBackup(rawJson)
        val existingNames = _config.value.rules.map { it.displayTitle() }.toSet()
        val existing = _config.value
        val existingIds = existing.rules.map { it.id }.toSet()
        val duplicates = incoming.rules.filter { it.id in existingIds || it.displayTitle() in existingNames }
            .map { it.displayTitle() }.distinct()
        val mergedRules = (existing.rules + incoming.rules).distinctBy { it.id }
        val incomingIds = incoming.rules.map { it.id }.toSet()
        val conflicts = KeyMapperEngine.analyzeConflicts(existing.copy(rules = mergedRules))
            .filter { conflict -> conflict.ruleIds.any { it in incomingIds } }.map { it.title }
        val actions = incoming.rules.flatMap { it.actions + it.releaseActions } +
            incoming.macros.flatMap { macro -> macro.steps.map { it.action } } +
            incoming.actionMenus.flatMap { menu -> menu.items.map { it.action } } +
            incoming.savedActions.map { it.action }
        val targets = actions.map { it.targetPackage }.filter { it.isNotBlank() }.toSet()
        val missing = targets.filter { pkg ->
            runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isFailure
        }
        BackupImportPreview(
            rulesCount = incoming.rules.size,
            scenesCount = incoming.scenes.size,
            macrosCount = incoming.macros.size,
            menusCount = incoming.actionMenus.size,
            savedActionsCount = incoming.savedActions.size,
            duplicateRuleNames = duplicates,
            rawJson = rawJson,
            newRuleCount = incoming.rules.count { it.id !in existingIds },
            conflicts = conflicts,
            unknownActions = actions.map { it.unknownActionId }.filter { it.isNotBlank() }.distinct(),
            missingPackages = missing,
            profiles = incoming.scenes,
            protectedBindings = incoming.rules.mapNotNull { rule ->
                KeyProtection.unsupportedReason(rule)?.let { "${rule.displayTitle()} · $it" }
            } + incoming.scenes.mapNotNull { scene ->
                val code = scene.holdLayerKeyCode ?: return@mapNotNull null
                val binding = KeyProtection.layerBinding(code)
                if (binding.unsupported) "${scene.name} · ${binding.level.label} · ${binding.reason}" else null
            }
        )
    }

    fun importBackupJson(
        rawJson: String,
        replaceExisting: Boolean,
        selectedSceneIds: Set<String>? = null,
        asNewProfiles: Boolean = false
    ): Result<String> = runCatching {
        val decoded = KeyMapperStore.decodeBackup(rawJson)
        val scenes = decoded.scenes.filter { selectedSceneIds == null || it.id in selectedSceneIds }
        val remapped = if (asNewProfiles) scenes.associate { it.id to UUID.randomUUID().toString() } else emptyMap()
        val macroIds = if (asNewProfiles) decoded.macros.associate { it.id to UUID.randomUUID().toString() } else emptyMap()
        val menuIds = if (asNewProfiles) decoded.actionMenus.associate { it.id to UUID.randomUUID().toString() } else emptyMap()
        fun remapAction(spec: KeyActionSpec) = spec.copy(
            sceneTargetId = remapped[spec.sceneTargetId] ?: spec.sceneTargetId,
            macroId = macroIds[spec.macroId] ?: spec.macroId,
            menuId = menuIds[spec.menuId] ?: spec.menuId
        )
        val incoming = decoded.copy(
            scenes = scenes.map { scene ->
                remapped[scene.id]?.let { scene.copy(id = it, name = "${scene.name} (导入)", isBuiltIn = false, holdLayerKeyCode = null) }
                    ?: scene
            },
            rules = decoded.rules.filter { selectedSceneIds == null || it.sceneId in selectedSceneIds }.map { rule ->
                val id = remapped[rule.sceneId] ?: return@map rule
                rule.copy(id = UUID.randomUUID().toString(), sceneId = id,
                    actions = rule.actions.map(::remapAction), releaseActions = rule.releaseActions.map(::remapAction))
            },
            savedActions = if (asNewProfiles) decoded.savedActions.map {
                it.copy(id = UUID.randomUUID().toString(), action = remapAction(it.action))
            } else decoded.savedActions,
            macros = decoded.macros.map { macro ->
                macroIds[macro.id]?.let { id ->
                    macro.copy(id = id, steps = macro.steps.map { it.copy(action = remapAction(it.action)) })
                } ?: macro
            },
            actionMenus = decoded.actionMenus.map { menu ->
                menuIds[menu.id]?.let { id ->
                    menu.copy(id = id, items = menu.items.map { it.copy(action = remapAction(it.action)) })
                } ?: menu
            },
            activeSceneId = KeyMappingRule.SCENE_GLOBAL_ID,
            preferredSceneId = KeyMappingRule.SCENE_GLOBAL_ID,
            manualSceneOverride = false
        )
        // 批量导入前自动保存可恢复快照
        store.saveRollbackSnapshot(_config.value)
        updateConfig { current ->
            if (replaceExisting) {
                val scenes = if (incoming.scenes.none { it.id == KeyMappingRule.SCENE_GLOBAL_ID }) {
                    KeyMapperConfig.defaultScenes() + incoming.scenes
                } else incoming.scenes
                incoming.copy(scenes = scenes, devices = current.devices, paused = current.paused || incoming.paused)
            } else {
                current.copy(
                    rules = (current.rules + incoming.rules).distinctBy { it.id },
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
        updateConfig { current -> snap.copy(paused = current.paused || snap.paused) }
        return Result.success("已恢复至上次批量导入前的配置")
    }

    fun clearAllLocalData() {
        resetMappingSession()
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
        resetMappingSession()
        keyRecordCallback = onKeyCaptured
        recordingTimeout = scope.launch(Dispatchers.Main.immediate) {
            delay(30_000)
            stopRecordingKey()
        }
        _runtimeState.update { it.copy(isRecordingKey = true) }
    }

    fun stopRecordingKey() {
        recordingTimeout?.cancel()
        recordingTimeout = null
        keyRecordCallback = null
        lastRecordedPress = null
        _runtimeState.update { it.copy(isRecordingKey = false) }
    }

    private data class RecordedPress(val deviceId: String, val keyCode: Int, val downTime: Long)
    private var lastRecordedPress: RecordedPress? = null

    private fun captureRecordingKeyCode(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        downTime: Long,
        deviceId: String,
        deviceName: String
    ): Boolean {
        val callback = keyRecordCallback ?: return false
        if (!canRecordKey(keyCode, action)) return false
        if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
            val press = RecordedPress(deviceId, keyCode, downTime)
            if (press != lastRecordedPress) {
                lastRecordedPress = press
                mainHandler.post {
                    if (keyRecordCallback === callback) callback(press.keyCode, deviceId, deviceName)
                }
            }
        }
        return true
    }

    private fun captureRecordingEvent(event: KeyEvent, deviceId: String, deviceName: String): Boolean =
        captureRecordingKeyCode(event.keyCode, event.action, event.repeatCount, event.downTime, deviceId, deviceName)

    fun handleActivityKeyEvent(event: KeyEvent): Boolean {
        if (event.repeatCount == 0) trackVolume("android:${event.deviceId}", event.keyCode, event.action)
        if (authorizationWindow.value) return false
        val (devId, devName) = resolveEventDevice(event)
        val now = SystemClock.elapsedRealtime()
        val seenInA11y = synchronized(recentA11yEvents) {
            val ts = recentA11yEvents[event.keyCode to event.action]
            ts != null && (now - ts) < 90L
        }
        if (captureRecordingEvent(event, devId, devName)) {
            if (!seenInA11y) recordDetectedKey(event, devId, devName, "Activity")
            return true
        }
        if (!seenInA11y) {
            recordDetectedKey(event, devId, devName, "Activity")
            if (!recoveryVisible && (_runtimeState.value.dryRunEnabled || _config.value.masterEnabled) && !isUnsupportedEvent(event)) {
                return engine.onKeyEvent(event.keyCode, event.action, event.repeatCount, devId, devName)
            }
        }
        return false
    }

    fun handleActivityGenericMotionEvent(event: MotionEvent): Boolean {
        if (authorizationWindow.value) return false
        if (!GamepadMotionMapper.isGamepadMotionSource(event.source)) return false
        val (devId, devName) = resolveInputDevice(event.device, event.deviceId)
        val transitions = gamepadMotionMapper.processMotionEvent(event, devId)
        if (transitions.isEmpty()) return false

        var consumed = false
        for (tr in transitions) {
            recordDetectedKeyCode(
                keyCode = tr.keyCode,
                action = tr.action,
                isRepeat = false,
                devId = devId,
                devName = devName,
                source = event.source,
                scanCode = 0,
                eventSource = "Activity"
            )
            if (captureRecordingKeyCode(tr.keyCode, tr.action, 0, event.eventTime, devId, devName)) {
                consumed = true
            } else if (!recoveryVisible && (_runtimeState.value.dryRunEnabled || _config.value.masterEnabled)) {
                if (engine.onKeyEvent(tr.keyCode, tr.action, 0, devId, devName)) {
                    consumed = true
                }
            }
        }
        return consumed
    }

    internal fun onAccessibilityServiceConnected(service: OmniKeyMapperAccessibilityService) {
        resetMappingSession(keepRecording = true)
        serviceRef = WeakReference(service)
        val rt = runtimeState.value
        service.setKeyFiltering(!authorizationWindow.value && config.value.needsKeyFilter(
            rt.isRecordingKey, rt.dryRunEnabled, AppVolumePopupWindowActivity.isPopupVisible, detectingKeys.value
        ))
        refreshServiceState()
        evaluateAutoSceneSwitch("监听服务连接")
        if (_config.value.needsKeyFilter() && shizuku.status.value.connected) {
            startPrivilegedGamepadMonitor()
        }
    }

    internal fun onAccessibilityServiceInterrupted() {
        resetMappingSession()
    }

    internal fun onAccessibilityServiceDisconnected(service: OmniKeyMapperAccessibilityService) {
        if (serviceRef?.get() !== service) return
        serviceRef = null
        setAuthorizationWindow(false)
        resetMappingSession()
        refreshServiceState()
    }

    internal fun onForegroundPackageChanged(packageName: String) {
        if (_runtimeState.value.foregroundPackage != packageName) exitLayer()
        _runtimeState.update { it.copy(foregroundPackage = packageName) }
        evaluateAutoSceneSwitch("前台应用切换")
    }

    internal fun handleAccessibilityKeyEvent(event: KeyEvent): Boolean {
        if (event.repeatCount == 0) trackVolume("android:${event.deviceId}", event.keyCode, event.action)
        if (authorizationWindow.value) return false
        val (devId, devName) = resolveEventDevice(event)
        recordDetectedKey(event, devId, devName, "Accessibility")
        synchronized(recentA11yEvents) {
            recentA11yEvents[event.keyCode to event.action] = SystemClock.elapsedRealtime()
        }

        // 录制状态必须消费事件，防止手柄 A/B/方向键触发页面焦点移动或返回退出
        if (captureRecordingEvent(event, devId, devName)) return true
        // 独立音量弹窗可见时，优先拦截方向键 / Space / Esc 供纯键盘控制
        if (com.omniquest.app.appvolume.AppVolumePopupWindowActivity.handleGlobalKeyEvent(event)) return true
        if (isUnsupportedEvent(event)) return false

        val press = KeyPressReset.Press(devId, event.keyCode)
        inputPresses.before(press, event.action, event.repeatCount)?.let { return it }
        val isSyntheticReplay = !GamepadMotionMapper.isGamepadKeyEvent(event) &&
            (event.deviceId <= 0 || event.device?.isVirtual == true)
        val intercepted = handleBindableKey(event, devId, devName, isSyntheticReplay)
        inputPresses.after(press, event.action, event.repeatCount, intercepted)
        return intercepted
    }

    private fun isUnsupportedEvent(event: KeyEvent): Boolean {
        val key = KeyProtection.binding(event.keyCode)
        if (!key.unsupported) return false
        if (_runtimeState.value.dryRunEnabled && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val trace = DryRunTrace(
                receivedKey = "${KeyCodeCatalog.displayName(event.keyCode)} (#${event.keyCode})",
                recognizedGesture = "按下",
                matchedScene = _config.value.scenes.firstOrNull { it.id == _config.value.activeSceneId }?.name.orEmpty(),
                matchedRuleTitle = null,
                executionResult = "${key.level.label} · ${key.reason}",
                dryRunOnly = true
            )
            _dryRunTraces.update { (listOf(trace) + it).take(40) }
        }
        return true
    }

    private fun handleBindableKey(event: KeyEvent, devId: String, devName: String, virtualReplayCandidate: Boolean): Boolean {
        if (recoveryVisible) return false
        val config = _config.value
        val runtime = _runtimeState.value
        if (!config.paused && (runtime.dryRunEnabled || config.masterEnabled) &&
            KeyMapperEngine.shouldAllowTriggerInForeground(config, runtime.foregroundPackage).allowed
        ) {
            val press = LayerPress(devId, event.keyCode)
            if (layerPress == press) {
                if (event.action == KeyEvent.ACTION_UP) exitLayer()
                return !runtime.dryRunEnabled
            }
            if (layerPress == null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val layer = config.scenes.filter {
                    it.enabled && it.holdLayerKeyCode == event.keyCode && !KeyProtection.layerBinding(event.keyCode).unsupported
                }
                    .maxByOrNull { it.priority }
                if (layer != null) {
                    inputPresses.invalidateHeld()
                    engine.reset()
                    layerPress = press
                    _runtimeState.update { it.copy(layerSceneId = layer.id) }
                    layerTimeout = scope.launch(Dispatchers.Main.immediate) {
                        delay(15_000)
                        exitLayer()
                    }
                    return !runtime.dryRunEnabled
                }
            }
        }
        return engine.onKeyEvent(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            deviceId = devId,
            deviceName = devName,
            virtual = virtualReplayCandidate
        )
    }

    /**
     * 通过 Shizuku 特权通道启动底层 `getevent -l` 手柄兜底监听，
     * 解决 Horizon OS 上无障碍服务漏掉后台手柄按键或模拟扳机（EV_ABS）的问题。
     */
    fun startPrivilegedGamepadMonitor() {
        if (privilegedGamepadJob?.isActive == true) return
        if (!shizuku.status.value.connected) return
        geteventParser.reset()
        privilegedGamepadJob = scope.launch(Dispatchers.IO) {
            _runtimeState.update { it.copy(privilegedGamepadMonitorActive = true) }
            try {
                // 先扫描一次各设备的名称与 ABS_Z/ABS_RZ 最大值
                val devNames = HashMap<String, String>()
                val probe = shizuku.runShell("getevent -p").getOrDefault("")
                var currentPath = ""
                for (line in probe.lineSequence()) {
                    val t = line.trim()
                    if (t.startsWith("add device")) {
                        currentPath = t.substringAfter(':').trim()
                    } else if (t.startsWith("name:") && currentPath.isNotBlank()) {
                        devNames[currentPath] = t.substringAfter('"').substringBeforeLast('"')
                    } else if ((t.startsWith("0002") || t.startsWith("0005")) && "max " in t && currentPath.isNotBlank()) {
                        val maxVal = t.substringAfter("max ").substringBefore(',').trim().toIntOrNull()
                        if (maxVal != null && maxVal > 1) {
                            geteventParser.registerTriggerMax(currentPath, maxVal)
                        }
                    }
                }
                Log.i("OmniKeyInput", "Starting privileged getevent gamepad monitor (${devNames.size} devices)")
                shizuku.streamShellLines("getevent -l") { line ->
                    val parsedList = geteventParser.parseLine(line)
                    for (ev in parsedList) {
                        if (ev.keyCode == KeyEvent.KEYCODE_VOLUME_UP || ev.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                            mainHandler.post { trackVolume(ev.devicePath, ev.keyCode, ev.action) }
                            continue
                        }
                        val now = SystemClock.elapsedRealtime()
                        val alreadySeenInA11y = synchronized(recentA11yEvents) {
                            val ts = recentA11yEvents[ev.keyCode to ev.action]
                            ts != null && (now - ts) < 90L
                        }
                        if (alreadySeenInA11y) continue

                        val devName = devNames[ev.devicePath].orEmpty().ifBlank { ev.devicePath }
                        val devId = "evdev:${ev.devicePath}"
                        mainHandler.post {
                            if (authorizationWindow.value) return@post
                            recordDetectedKeyCode(
                                keyCode = ev.keyCode,
                                action = ev.action,
                                isRepeat = false,
                                devId = devId,
                                devName = devName,
                                source = InputDevice.SOURCE_GAMEPAD,
                                scanCode = ev.scanCode,
                                eventSource = "InputEvent"
                            )
                            if (!captureRecordingKeyCode(ev.keyCode, ev.action, 0, now, devId, devName)) {
                                if (!recoveryVisible) {
                                    engine.onKeyEvent(ev.keyCode, ev.action, 0, devId, devName)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("OmniKeyInput", "Privileged gamepad monitor stopped: ${e.message}")
            } finally {
                _runtimeState.update { it.copy(privilegedGamepadMonitorActive = false) }
            }
        }
    }

    fun stopPrivilegedGamepadMonitor() {
        privilegedGamepadJob?.cancel()
        privilegedGamepadJob = null
        geteventParser.reset()
        _runtimeState.update { it.copy(privilegedGamepadMonitorActive = false) }
    }

    private fun resolveInputDevice(dev: InputDevice?, rawDeviceId: Int): Pair<String, String> {
        if (dev == null) {
            return if (rawDeviceId > 0) "dev_$rawDeviceId" to "输入设备 #$rawDeviceId"
            else "builtin" to "机身内置按键"
        }
        val id = dev.descriptor.ifBlank { "${dev.vendorId}:${dev.productId}:${dev.name}" }
        val alias = _config.value.devices.firstOrNull { it.id == id }?.displayName()
        return id to (alias ?: dev.name.ifBlank { "输入设备 #$rawDeviceId" })
    }

    private fun resolveEventDevice(event: KeyEvent): Pair<String, String> =
        resolveInputDevice(event.device, event.deviceId)

    private fun recordDetectedKey(event: KeyEvent, devId: String, devName: String, eventSource: String) {
        recordDetectedKeyCode(
            keyCode = event.keyCode,
            action = event.action,
            isRepeat = event.repeatCount > 0,
            devId = devId,
            devName = devName,
            source = event.source,
            scanCode = event.scanCode,
            eventSource = eventSource
        )
    }

    private fun recordDetectedKeyCode(
        keyCode: Int,
        action: Int,
        isRepeat: Boolean,
        devId: String,
        devName: String,
        source: Int,
        scanCode: Int,
        eventSource: String
    ) {
        if (keyCode <= 0) return
        val actionLabel = when (action) {
            KeyEvent.ACTION_DOWN -> "按下"
            KeyEvent.ACTION_UP -> "松开"
            else -> "事件 $action"
        }
        val item = DetectedKeyEvent(
            keyCode = keyCode,
            keyName = KeyCodeCatalog.displayName(keyCode),
            actionLabel = actionLabel,
            isRepeat = isRepeat,
            deviceId = devId,
            deviceName = devName,
            source = source,
            scanCode = scanCode,
            eventSource = eventSource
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
            ownPackage = context.packageName,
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
            val res = try {
                executeSingleActionWithPerm(spec)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Triple(false, e.message ?: "执行失败", null)
            }
            appendLog(
                keyCode = 0,
                detail = "试运行动作「${spec.summary()}」：${res.second}",
                rule = null,
                env = captureEnvironment("", "试运行"),
                sceneName = "动作库",
                missingPermissionKey = res.third,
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

    fun testRunRule(rule: KeyMappingRule) = executeRule(
        rule, 0, false, captureEnvironment("", "试运行"), "试运行"
    )

    fun finishOverlayAuthorization(useResult: Boolean) {
        overlayDecision?.complete(useResult && Settings.canDrawOverlays(context))
    }

    fun cancelRuleRun(ruleId: String) {
        runningRuleJobs.filterKeys { it.first == ruleId }.values.toList().forEach { it.cancel() }
    }

    private fun executeRule(
        rule: KeyMappingRule,
        triggerKeyCode: Int,
        isRelease: Boolean,
        env: KeyEnvironmentSnapshot,
        sceneName: String
    ) {
        if (authorizationWindow.value || KeyProtection.unsupportedReason(rule) != null || recoveryVisible) return
        if (triggerKeyCode > 0 && (_config.value.paused || !_config.value.masterEnabled)) return
        val specs = if (isRelease) rule.releaseActions else rule.actions
        if (specs.isEmpty()) return
        val runKey = rule.id to isRelease
        if (runKey in runningRuleJobs) return

        val cfg = _config.value
        if (cfg.hapticFeedback && !isRelease) performHapticFeedback()
        if (cfg.showTriggerToast && !isRelease) {
            mainHandler.post {
                Toast.makeText(context, "${context.getString(com.omniquest.app.R.string.omnikey_name)} · ${rule.displayTitle()}", Toast.LENGTH_SHORT).show()
            }
        }

        val job = scope.launch(Dispatchers.Main, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                _runningRuleIds.value = runningRuleJobs.keys.map { it.first }.toSet()
                runRuleSteps(rule, specs, triggerKeyCode, isRelease, env, sceneName)
            } finally {
                runningRuleJobs.remove(runKey)
                _runningRuleIds.value = runningRuleJobs.keys.map { it.first }.toSet()
            }
        }
        runningRuleJobs[runKey] = job
        job.start()
    }

    private suspend fun runRuleSteps(
        rule: KeyMappingRule,
        specs: List<KeyActionSpec>,
        triggerKeyCode: Int,
        isRelease: Boolean,
        env: KeyEnvironmentSnapshot,
        sceneName: String
    ) {
        val start = SystemClock.elapsedRealtime()
        val stepResults = mutableListOf<String>()
        var allOk = true
        var missingPerm: String? = null
        for ((index, spec) in specs.withIndex()) {
            val step = "${rule.displayTitle()} · ${index + 1}/${specs.size} · ${spec.summary()}"
            _ruleRunProgress.update { (listOf("$step · 执行中") + it).take(30) }
            val result = try {
                val first = executeSingleActionWithPerm(spec)
                if (first.third == "overlay" && overlayDecision == null) {
                    val decision = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    overlayDecision = decision
                    _waitingOverlayRule.value = rule.displayTitle()
                    _ruleRunProgress.update { (listOf("$step · 等待悬浮窗授权") + it).take(30) }
                    try {
                        if (decision.await()) executeSingleActionWithPerm(spec) else first
                    } finally {
                        overlayDecision = null
                        _waitingOverlayRule.value = null
                    }
                } else first
            } catch (e: kotlinx.coroutines.CancellationException) {
                _ruleRunProgress.update { (listOf("$step · 已取消") + it).take(30) }
                throw e
            } catch (e: Exception) {
                Triple(false, e.message ?: "执行失败", null)
            }
            val (ok, msg, perm) = result
            stepResults += "${spec.summary()} · $msg"
            _ruleRunProgress.update { (listOf("$step · $msg") + it).take(30) }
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

    private suspend fun executeSingleAction(spec: KeyActionSpec): Pair<Boolean, String> {
        val r = executeSingleActionWithPerm(spec)
        return r.first to r.second
    }

    private suspend fun executeSingleActionWithPerm(
        spec: KeyActionSpec, macroPath: Set<String> = emptySet()
    ): Triple<Boolean, String, String?> {
        shortcutRegistry.execute(spec)?.let { result ->
            val message = when (result.status) {
                ShortcutResult.Status.SUCCESS -> result.message
                ShortcutResult.Status.NEEDS_PERMISSION -> "需授权 · ${result.message}"
                ShortcutResult.Status.UNAVAILABLE -> "目标不可用 · ${result.message}"
                ShortcutResult.Status.FAILED -> "执行失败 · ${result.message}"
            }
            return Triple(result.status == ShortcutResult.Status.SUCCESS, message, result.permission)
        }
        val service = serviceRef?.get()
        return when (spec.actionType) {
            KeyActionType.OMNI_FEATURE -> {
                val feature = OmniFeatureRegistry.findById(spec.textOrUrl.trim())
                if (feature == null) {
                    Triple(false, "未找到功能 ${spec.textOrUrl}", null)
                } else {
                    val res = withContext(Dispatchers.Main.immediate) { feature.execute(context) }
                    if (res.isSuccess) Triple(true, res.getOrDefault(feature.title), null)
                    else Triple(false, res.exceptionOrNull()?.message ?: "执行失败", if (feature.requiresPrivilegedShell) "shizuku" else null)
                }
            }
            KeyActionType.LAUNCH_ACTIVITY -> {
                val pkg = spec.targetPackage.trim()
                val cls = spec.textOrUrl.trim()
                if (!KeyShortcutRegistry.packagePattern.matches(pkg) || cls.isBlank()) {
                    Triple(false, "应用页面参数无效", null)
                } else {
                    val intent = Intent().apply {
                        if (spec.intentAction.isNotBlank()) action = spec.intentAction.trim()
                        setClassName(pkg, cls)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val direct = withContext(Dispatchers.Main.immediate) {
                        runCatching { context.startActivity(intent); true }
                    }
                    if (direct.isSuccess) {
                        Triple(true, "已打开 ${spec.targetAppLabel.ifBlank { cls.substringAfterLast('.') }}", null)
                    } else {
                        val safeCls = cls.replace("'", "")
                        val res = runPrivileged("am start -n '$pkg/$safeCls'")
                        if (res.isSuccess) Triple(true, "已通过 Shizuku 打开 ${spec.targetAppLabel.ifBlank { cls.substringAfterLast('.') }}", null)
                        else Triple(false, "打开页面失败，可能需要 Shizuku 或页面已变更", "shizuku")
                    }
                }
            }
            KeyActionType.STOP_APP -> {
                val pkg = spec.targetPackage.trim()
                if (!KeyShortcutRegistry.packagePattern.matches(pkg)) {
                    Triple(false, "应用包名无效", null)
                } else {
                    val res = runPrivileged("am force-stop '$pkg'")
                    if (res.isSuccess) Triple(true, "已关闭 ${spec.targetAppLabel.ifBlank { pkg }}", null)
                    else Triple(false, "关闭应用需要 Shizuku 或本地 ADB", "shizuku")
                }
            }
            KeyActionType.CLEAN_BACKGROUND -> {
                val now = android.os.SystemClock.elapsedRealtime()
                if (shouldDebounceCleanBackground(now, lastCleanBackgroundAtMs)) {
                    Triple(true, "后台清理冷却中，请稍后再试", null)
                } else {
                    lastCleanBackgroundAtMs = now
                    val guard = com.omniquest.app.OmniContainer.get(context).omniGuard
                    val missingPriv = !guard.isPrivilegedConnected
                    val msg = if (missingPriv) {
                        "请先连接 Shizuku 或已授权的本地 ADB"
                    } else {
                        val summary = guard.cleanManagedNow("keymapper")
                        when {
                            summary.observationError != null -> "未执行：${summary.observationError}"
                            summary.processedCount == 0 -> "黑域名单内暂无可强停的后台应用"
                            else -> "已处理 ${summary.verifiedCount} 项，跳过 ${summary.skippedCount} 项，失败 ${summary.failedCount} 项" +
                                if (summary.memBeforeKb > 0 && summary.memAfterKb > 0)
                                    " · 可用内存 ${summary.memBeforeKb / 1024}→${summary.memAfterKb / 1024} MB" else ""
                        }
                    }
                    mainHandler.post {
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    if (missingPriv) Triple(false, msg, "shizuku")
                    else Triple(true, msg, null)
                }
            }
            KeyActionType.OPEN_HOME, KeyActionType.OPEN_LINK, KeyActionType.OPEN_BOOST, KeyActionType.OPEN_GUARD,
            KeyActionType.OPEN_CLEANER, KeyActionType.OPEN_SPACE_LENS,
            KeyActionType.OPEN_TOOL, KeyActionType.OPEN_SETTINGS, KeyActionType.STOP_CAST,
            KeyActionType.START_MONITOR, KeyActionType.STOP_MONITOR, KeyActionType.SWITCH_SCENE,
            KeyActionType.ACTIVITY_INTENT, KeyActionType.APP_SHORTCUT -> error("Shortcut catalog entry missing")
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
            KeyActionType.TOGGLE_HUD -> Triple(false, "性能悬浮窗 HUD 已移除", null)
            KeyActionType.TOGGLE_VOLUME_PANEL -> {
                mainHandler.post {
                    com.omniquest.app.appvolume.AppVolumePopupWindowActivity.toggle(context)
                }
                Triple(true, "已切换独立音量面板", null)
            }
            KeyActionType.LAUNCH_APP -> {
                val pkg = spec.targetPackage.trim()
                if (!KeyShortcutRegistry.packagePattern.matches(pkg)) Triple(false, "应用包名无效，请重新选择应用", null)
                else {
                    val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (launchIntent != null) {
                        withContext(Dispatchers.Main.immediate) {
                            try {
                                context.startActivity(launchIntent)
                                Triple(true, "已请求启动 $pkg", null)
                            } catch (e: SecurityException) {
                                Triple(false, e.message ?: "应用启动权限不足", "security")
                            } catch (_: android.content.ActivityNotFoundException) {
                                Triple(false, "应用不可用，请重新选择应用", null)
                            }
                        }
                    } else if (runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isFailure) {
                        Triple(false, "应用不可用，请重新选择应用", null)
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
                else if (macro.id in macroPath || macroPath.size >= 16) Triple(false, "宏调用循环或嵌套过深", null)
                else {
                    var failure: Triple<Boolean, String, String?>? = null
                    for (step in macro.steps) {
                        repeat(step.repeatCount.coerceIn(1, 20)) {
                            val result = executeSingleActionWithPerm(step.action, macroPath + macro.id)
                            if (!result.first) {
                                failure = result
                                if (!step.continueOnError) return result
                            }
                        }
                    }
                    failure ?: Triple(true, "宏「${macro.name}」执行完毕", null)
                }
            }
            KeyActionType.OPEN_ACTION_MENU -> {
                val menu = _config.value.actionMenus.firstOrNull { it.id == spec.menuId }
                    ?: _config.value.actionMenus.firstOrNull().takeIf { spec.menuId.isBlank() }
                if (menu == null) Triple(false, "快捷面板不可用，请重新选择", null)
                else {
                    withContext(Dispatchers.Main.immediate) {
                        try {
                            com.omniquest.app.ui.openToolWindow(context, "keymapper")
                            _activeActionMenu.value = menu
                            Triple(true, "已呼出动作菜单「${menu.name}」", null)
                        } catch (e: IllegalStateException) {
                            Triple(false, e.message ?: "无法打开快捷面板", null)
                        }
                    }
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
            KeyActionType.UNAVAILABLE -> Triple(false, "未知动作 ${spec.unknownActionId}，请重新配置", null)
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
        const val VOLUME_OVERLAY_HOTKEY_RULE_ID = "appvolume_global_overlay_hotkey"
        const val CLEAN_BACKGROUND_DEBOUNCE_MS = 3_000L

        internal fun shouldDebounceCleanBackground(
            nowElapsedMs: Long,
            lastRunElapsedMs: Long,
            windowMs: Long = CLEAN_BACKGROUND_DEBOUNCE_MS
        ): Boolean = lastRunElapsedMs > 0L && (nowElapsedMs - lastRunElapsedMs) in 0 until windowMs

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
