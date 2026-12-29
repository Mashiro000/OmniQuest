package com.omniquest.app.qgo

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.omniquest.app.appvolume.AppVolumeController
import com.omniquest.app.keymapper.KeyMapperController
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.model.DeviceTelemetry
import com.omniquest.core.model.QuestModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.omniquest.app.omniguard.GuardBatchSummary

/**
 * OmniQuest × QGO 核心优化控制器：
 * - 通过内置 Shizuku / ADB 写入并回读验证全部 `debug.oculus.*` 画质、性能与录屏属性
 * - 接入无障碍服务实现毫秒级 Auto-Detect（从 Horizon OS 桌面直接点开游戏即自动生效）
 * - 超融合联动：启动游戏时同步切换「画质性能配置 + 独立应用音量 + 按键映射场景 + 性能 HUD」
 * - 统一管理距离传感器、休眠超时、Private DNS、远程 JSON 配置库同步与完整备份恢复
 */
internal class QgoController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val commandGateway: QuestCommandGateway,
    private val httpClient: OkHttpClient,
    private val questModel: QuestModel,
    private val appVolume: AppVolumeController,
    private val keyMapper: KeyMapperController,
    private val telemetryProvider: suspend () -> DeviceTelemetry,
    private val windowProbe: suspend () -> String?,
    private val omniGuardCleaner: (suspend (targetPackage: String?) -> GuardBatchSummary)? = null
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<QgoConfig> = _config.asStateFlow()

    private val _runtime = MutableStateFlow(QgoRuntimeState())
    val runtime: StateFlow<QgoRuntimeState> = _runtime.asStateFlow()

    private val _applyLogs = MutableStateFlow<List<QgoApplyLog>>(emptyList())
    val applyLogs: StateFlow<List<QgoApplyLog>> = _applyLogs.asStateFlow()

    private var autoHudOpenedForPkg: String? = null
    private val transition = Mutex()
    private val properties = Mutex()
    private var gameCaptureActive = false
    private var sessionTargetHz: Int? = null
    @Volatile private var lastAutoAppliedPkg: String? = null
    private var lastGuardTriggeredMs: Long = 0L
    private var activeSessionJob: Job? = null
    private var activeSessionPkg: String? = null
    private var activeSessionLabel: String = ""
    private var activeSessionBadge: String = ""
    private var activeSessionStartMs: Long = 0L
    private var activeSessionStartBat: Int = 100
    private var activeSessionEndBat: Int = 100
    private val sessionFpsSamples = mutableListOf<Float>()
    private val sessionTempSamples = mutableListOf<Float>()
    private val sessionPowerSamples = mutableListOf<Float>()

    init {
        scope.launch {
            commandGateway.connectionState.collect {
                _runtime.update { it.copy(privilegedReady = commandGateway.isConnected) }
                if (commandGateway.isConnected) {
                    refreshLiveOculusProps()
                }
            }
        }
        scope.launch {
            keyMapper.runtimeState.collect { km ->
                _runtime.update { it.copy(accessibilityAutoDetectReady = km.fullyActive) }
            }
        }
        scope.launch {
            val user = android.os.Process.myUserHandle().hashCode()
            while (isActive) {
                val observing = config.value.autoDetectEnabled || lastAutoAppliedPkg != null ||
                    runtime.value.isRecordingSession
                val channel = when {
                    !observing -> "自动识别已关闭"
                    keyMapper.runtimeState.value.fullyActive -> "无障碍事件"
                    !commandGateway.isConnected -> "等待授权"
                    else -> {
                        val focused = kotlinx.coroutines.withTimeoutOrNull(1800L) {
                            windowProbe()?.let { QgoForeground.parse(it, user) }
                        }
                        when {
                            keyMapper.runtimeState.value.fullyActive -> "无障碍事件"
                            focused == null -> "窗口状态未知"
                            else -> {
                                onForegroundPackageChanged(focused)
                                "窗口检测"
                            }
                        }
                    }
                }
                _runtime.update { it.copy(detectionChannel = channel) }
                delay(if (observing) 1500L else 3000L)
            }
        }
        // 高温 / 低电自动降档守护循环（每 15 秒检查一次，仅在游戏优化生效时工作）
        scope.launch {
            while (isActive) {
                delay(15_000L)
                runCatching { transition.withLock { evaluateThermalAndBatteryGuard() } }
            }
        }
    }

    private fun loadConfig(): QgoConfig {
        val raw = prefs.getString(KEY_CONFIG, null) ?: return QgoConfig()
        return runCatching { json.decodeFromString<QgoConfig>(raw) }.getOrDefault(QgoConfig())
    }

    @Synchronized fun updateConfig(transform: (QgoConfig) -> QgoConfig) {
        val next = transform(_config.value)
        _config.value = next
        runCatching { json.encodeToString(next) }.getOrNull()?.let {
            prefs.edit().putString(KEY_CONFIG, it).apply()
        }
    }

    // region Instant Auto-Detect (毫秒级无障碍触发)

    fun onForegroundPackageChanged(packageName: String) {
        if (packageName.isBlank() || packageName == context.packageName) return
        _runtime.update { it.copy(currentForegroundPackage = packageName) }
        val home = packageName in setOf("com.oculus.vrshell", "com.oculus.launcher", "com.meta.shell.home")
        if (!home && packageName !in config.value.gameProfiles) return
        scope.launch {
            transition.withLock {
                if (runtime.value.currentForegroundPackage != packageName) return@withLock
                if (home) {
                    finishGame()
                } else if (config.value.autoDetectEnabled && commandGateway.isConnected && packageName != lastAutoAppliedPkg) {
                    val profile = config.value.gameProfiles[packageName] ?: return@withLock
                    startGame(packageName, resolveAppLabel(packageName), profile)
                }
            }
        }
    }

    private suspend fun finishGame() {
        stopSessionRecordingAndSave()
        if (lastAutoAppliedPkg == null) return
        if (autoHudOpenedForPkg != null) {
            toggleHud(false)
            autoHudOpenedForPkg = null
        }
        if (!commandGateway.isConnected) {
            _runtime.update { it.copy(verification = "等待授权恢复 Home 与录屏参数") }
            return
        }
        val cfg = config.value
        val homeOk = if (cfg.autoRestoreHome && cfg.homeProfile.tier != QgoTier.ORIGINAL)
            applyProfileInternal(cfg.homeProfile, "Horizon Home", "自动恢复 Home").isSuccess
        else resetOptimizationProps("返回主界面自动复位").isSuccess
        val captureOk = !gameCaptureActive || writeCapture(cfg.captureSettings).isSuccess
        if (captureOk) gameCaptureActive = false
        if (homeOk && captureOk) lastAutoAppliedPkg = null
        else _runtime.update { it.copy(verification = "Home 或录屏恢复未通过回读") }
    }

    private suspend fun startGame(pkg: String, label: String, profile: QgoGameProfile?): Boolean {
        if (lastAutoAppliedPkg != null && lastAutoAppliedPkg != pkg) finishGame()
        val cfg = config.value
        if (profile?.cleanOnLaunch ?: cfg.autoCleanRamOnLaunch) cleanBackgroundMemory(pkg)
        lastAutoAppliedPkg = pkg
        val graphicsOk = profile == null || applyProfileInternal(profile, label, "启动游戏").isSuccess
        val captureOk = if (profile?.capture != null) {
            gameCaptureActive = true
            writeCapture(profile.capture.copy(activeOverride = true)).isSuccess
        } else if (gameCaptureActive) {
            writeCapture(cfg.captureSettings).isSuccess.also { if (it) gameCaptureActive = false }
        } else true
        if (!captureOk) _runtime.update { it.copy(verification = "游戏录屏参数未通过回读") }
        if (cfg.autoRecordSession) {
            startSessionRecording(pkg, label, if (graphicsOk) profile?.tier?.badge ?: "默认" else "未验证")
        }
        return graphicsOk && captureOk
    }

    suspend fun applyGameProfile(
        profile: QgoGameProfile,
        appLabel: String,
        reason: String = "手动应用"
    ): Result<QgoApplyLog> = withContext(Dispatchers.IO) {
        transition.withLock { applyProfileInternal(profile, appLabel, reason) }
    }

    suspend fun launchGameWithProfile(packageName: String, appLabel: String): Result<String> = withContext(Dispatchers.IO) {
        if (!com.omniquest.app.omniguard.OmniGuardSafetyGuard.isValidPackageName(packageName))
            return@withContext Result.failure(IllegalArgumentException("无效包名"))
        transition.withLock {
            val profile = config.value.gameProfiles[packageName]
            val prepared = commandGateway.isConnected && startGame(packageName, appLabel, profile)
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launch = if (intent != null) runCatching { context.startActivity(intent) }
            else commandGateway.runShell("monkey -p $packageName -c android.intent.category.LAUNCHER 1", "QGO")
            if (launch.isFailure) {
                finishGame()
                Result.failure(launch.exceptionOrNull()!!)
            } else {
                Result.success(if (prepared) "已请求启动 $appLabel，画质变更需游戏冷启动"
                    else "已请求启动 $appLabel，未验证调校参数，请检查授权与回读")
            }
        }
    }

    private suspend fun applyProfileInternal(
        profile: QgoGameProfile,
        appLabel: String,
        reason: String
    ): Result<QgoApplyLog> = properties.withLock {
        if (!commandGateway.isConnected) {
            return Result.failure(IllegalStateException("内置 Shizuku 与本地 ADB 均未连接，无法写入画质参数"))
        }

        val applied = linkedMapOf<String, String>()
        val verified = linkedMapOf<String, String>()
        val warnings = mutableListOf<String>()

        if (profile.tier == QgoTier.ORIGINAL) {
            OCULUS_OPT_KEYS.forEach { applied[it] = "" }
        } else {
            if (profile.resolutionPercent != 100 || profile.customWidth != null || profile.customHeight != null) {
                applied["debug.oculus.textureWidth"] = profile.resolvedWidth(questModel).coerceIn(512, 4096).toString()
                applied["debug.oculus.textureHeight"] = profile.resolvedHeight(questModel).coerceIn(512, 4096).toString()
            } else {
                applied["debug.oculus.textureWidth"] = ""
                applied["debug.oculus.textureHeight"] = ""
            }

            profile.refreshRateHz?.let { hz ->
                if (hz in questModel.supportedRefreshRates) {
                    applied["debug.oculus.refreshRate"] = hz.toString()
                } else {
                    warnings += "${questModel.displayName} 不支持 ${hz}Hz，已跳过刷新率"
                    applied["debug.oculus.refreshRate"] = ""
                }
            } ?: run { applied["debug.oculus.refreshRate"] = "" }

            applied["debug.oculus.cpuLevel"] = profile.cpuLevel?.coerceIn(0, questModel.maxCpuLevel)?.toString().orEmpty()
            applied["debug.oculus.gpuLevel"] = profile.gpuLevel?.coerceIn(0, questModel.maxGpuLevel)?.toString().orEmpty()
            applied["debug.oculus.adrenoboost"] = if (profile.adrenoBoost) "1" else "0"
            applied["debug.oculus.foveation.level"] = profile.ffrLevel?.value?.toString().orEmpty()
            applied["debug.oculus.foveation.dynamic"] = profile.dynamicFfr?.let { if (it) "1" else "0" }.orEmpty()
            applied["debug.oculus.layerFilter"] = profile.sharpeningMode.propValue
            applied["debug.oculus.dynResScaler"] = if (profile.disableDrs) "1.0" else ""
            applied["debug.oculus.forceSpaceWarp"] = if (profile.disableAppSw) "0" else ""
            applied["debug.oculus.adaptiveSpaceWarp"] = if (profile.disableAppSw) "0" else ""
        }

        val cmd = applied.entries.joinToString(" && ") { (k, v) -> "setprop $k \"$v\"" }
        val exec = commandGateway.runShell(cmd, "QGO")
        if (exec.isFailure) {
            val errLog = QgoApplyLog(
                packageName = profile.packageName,
                appLabel = appLabel,
                profileBadge = profile.tier.badge,
                reason = "$reason 失败：${exec.exceptionOrNull()?.message}",
                appliedProps = applied,
                success = false
            )
            _runtime.update { it.copy(verification = "画质写入失败") }
            appendLog(errLog)
            return Result.failure(exec.exceptionOrNull() ?: IllegalStateException("写入失败"))
        }

        // 回读验证
        val readCmd = applied.keys.joinToString(" && ") { k -> "printf '$k=' && getprop $k" }
        val readOut = commandGateway.runShell(readCmd, "QGO").getOrDefault("")
        readOut.lines().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                verified[k] = v
                val exp = applied[k]
                if (exp != null && v != exp) {
                    warnings += "$k 回读不一致（期望「$exp」，实际「$v」）"
                }
            }
        }

        if (!verifiedProperties(applied, verified)) {
            val error = "画质回读未通过：" + applied.keys.filter { verified[it] != applied[it] }
                .joinToString { it.removePrefix("debug.oculus.") }
            appendLog(QgoApplyLog(packageName = profile.packageName, appLabel = appLabel,
                profileBadge = profile.tier.badge, reason = error, appliedProps = applied,
                verifiedProps = verified, warnings = warnings, success = false))
            _runtime.update { it.copy(verification = error, liveOculusProps = verified, activeAppliedPackage = null,
                activeAppliedBadge = "未验证") }
            return Result.failure(IllegalStateException(error))
        }

        // 模块 8：OmniQuest 三方超融合联动（音量 + 按键映射 + 性能 HUD）
        if (profile.packageName != QgoConfig.PACKAGE_HOME) {
            profile.linkedVolumeSceneId?.let { scId -> appVolume.activateScene(scId) }
            profile.linkedAppVolumePercent?.let { vol ->
                appVolume.setAppVolume(profile.packageName, appLabel, vol)
            }
            profile.linkedKeyMapperSceneId?.let { kmScene ->
                keyMapper.switchSceneManually(kmScene, temporary = true)
            }
            if (profile.autoShowHud) {
                toggleHud(show = true)
                autoHudOpenedForPkg = profile.packageName
            }
        }

        if (profile.tier != QgoTier.ORIGINAL && !reason.contains("冷启动")) {
            warnings += "系统属性已写入，需冷启动目标 VR 应用后在 VrApi / 合成器生效"
        }

        val log = QgoApplyLog(
            packageName = profile.packageName,
            appLabel = appLabel,
            profileBadge = profile.tier.badge,
            reason = reason,
            appliedProps = applied,
            verifiedProps = verified,
            warnings = warnings,
            success = true
        )
        appendLog(log)
        _runtime.update {
            it.copy(
                activeAppliedPackage = if (profile.tier == QgoTier.ORIGINAL) null else profile.packageName,
                activeAppliedBadge = if (profile.tier == QgoTier.ORIGINAL) "原始默认" else "$appLabel · ${profile.tier.badge}",
                verification = if (profile.tier == QgoTier.ORIGINAL) "系统默认 · 已回读" else
                    profile.copy(refreshRateHz = verified["debug.oculus.refreshRate"]?.toIntOrNull(),
                        cpuLevel = verified["debug.oculus.cpuLevel"]?.toIntOrNull(),
                        gpuLevel = verified["debug.oculus.gpuLevel"]?.toIntOrNull()).compactSummary() + " · 已回读",
                liveOculusProps = verified
            )
        }
        if (_config.value.showApplyToast) {
            showToast("OmniBoost 已写入属性：$appLabel · ${profile.tier.badge}（冷启动生效）")
        }
        return Result.success(log)
    }

    suspend fun resetOptimizationProps(reason: String = "一键恢复系统默认"): Result<String> = withContext(Dispatchers.IO) {
        applyProfileInternal(QgoGameProfile(QgoConfig.PACKAGE_HOME, QgoTier.ORIGINAL),
            "系统默认", reason).map { "已回读默认画质" }
    }

    suspend fun refreshLiveOculusProps(): Map<String, String> = withContext(Dispatchers.IO) {
        if (!commandGateway.isConnected) return@withContext emptyMap()
        val allKeys = OCULUS_OPT_KEYS + OCULUS_CAPTURE_KEYS
        val cmd = allKeys.joinToString(" && ") { k -> "printf '$k=' && getprop $k" }
        val raw = commandGateway.runShell(cmd, "QGO").getOrDefault("")
        val map = linkedMapOf<String, String>()
        raw.lines().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
        }
        _runtime.update { it.copy(liveOculusProps = map) }
        map
    }

    // endregion

    // region Recording & System Tweaks (模块 5 & 7)

    suspend fun applyCaptureSettings(settings: QgoCaptureSettings): Result<String> = withContext(Dispatchers.IO) {
        val active = settings.copy(activeOverride = true)
        writeCapture(active).onSuccess { updateConfig { it.copy(captureSettings = active) } }
    }

    suspend fun resetCaptureSettings(): Result<String> = withContext(Dispatchers.IO) {
        writeCapture(QgoCaptureSettings()).onSuccess { updateConfig { it.copy(captureSettings = QgoCaptureSettings()) } }
    }

    private suspend fun writeCapture(settings: QgoCaptureSettings): Result<String> = properties.withLock {
        if (!commandGateway.isConnected) return Result.failure(IllegalStateException("需要连接 Shizuku 或 ADB"))
        val values = if (settings.activeOverride) listOf(
            settings.width.coerceIn(480, 3840).toString(),
            settings.height.coerceIn(480, 2160).toString(),
            (settings.bitrateMbps.coerceIn(15, 100) * 1_000_000).toString(),
            if (settings.fullRateCapture) "1" else "0", settings.eyeMode.propValue.toString()
        ) else List(OCULUS_CAPTURE_KEYS.size) { "" }
        val expected = OCULUS_CAPTURE_KEYS.zip(values).toMap()
        val cmd = expected.entries.joinToString(" && ") { (k, v) -> "setprop $k '$v'" }
        val res = commandGateway.runShell(cmd, "QGO_CAPTURE")
        if (res.isFailure || !verifiedProperties(expected, refreshLiveOculusProps()))
            Result.failure(IllegalStateException("录屏属性写入或回读失败"))
        else Result.success("录屏参数已回读")
    }

    suspend fun setProximitySensorDisabled(disabled: Boolean): Result<String> = withContext(Dispatchers.IO) {
        val res = commandGateway.setProximitySensorEnabled(!disabled)
        if (res.isSuccess) updateConfig { it.copy(proximitySensorDisabled = disabled) }
        res
    }

    suspend fun setScreenOffTimeout(ms: Long): Result<String> = withContext(Dispatchers.IO) {
        val res = commandGateway.setScreenOffTimeout(ms)
        if (res.isSuccess) updateConfig { it.copy(screenOffTimeoutMs = ms) }
        res
    }

    suspend fun setPrivateDns(mode: QgoDnsMode, customHost: String = ""): Result<String> = withContext(Dispatchers.IO) {
        val host = if (mode == QgoDnsMode.CUSTOM) customHost.trim() else mode.defaultHost
        val cmd = if (mode == QgoDnsMode.SYSTEM) {
            "settings put global private_dns_mode off"
        } else {
            val safeHost = host.replace(Regex("[^a-zA-Z0-9.\\-]"), "")
            if (safeHost.isBlank()) return@withContext Result.failure(IllegalArgumentException("DNS 主机名不能为空"))
            "settings put global private_dns_mode hostname && settings put global private_dns_specifier '$safeHost'"
        }
        val res = commandGateway.runShell(cmd, "QGO_DNS")
        if (res.isSuccess) {
            updateConfig { it.copy(dnsMode = mode, customDnsHost = if (mode == QgoDnsMode.CUSTOM) host else it.customDnsHost) }
        }
        res
    }

    fun toggleHud(show: Boolean) {
        mainHandler.post {
            val action = if (show) SpatialOverlayService.ACTION_SHOW_HUD else SpatialOverlayService.ACTION_HIDE_HUD
            runCatching { SpatialOverlayService.request(context, action) }
        }
    }

    // endregion

    // region RAM Cleaner, Thermal/Low-Battery Guard & Session Report (纯 Shizuku 免 Root 增强)

    /** 一键清理后台进程释放内存（只经 OmniGuard 安全护栏，记录真实内存差值）。 */
    suspend fun cleanBackgroundMemory(targetPackage: String? = null): Result<RamCleanResult> = withContext(Dispatchers.IO) {
        if (!commandGateway.isConnected) {
            return@withContext Result.failure(IllegalStateException("需要连接内置 Shizuku 才能清理后台内存"))
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val beforeInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val beforeMb = (beforeInfo.availMem / (1024 * 1024)).toInt()

        val guard = omniGuardCleaner ?: return@withContext Result.failure(IllegalStateException("未接入后台守护"))
        val res = runCatching { guard(targetPackage) }
        delay(350L)
        val afterInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val afterMb = (afterInfo.availMem / (1024 * 1024)).toInt()
        val freed = (afterMb - beforeMb).coerceAtLeast(0)

        if (res.isSuccess) {
            Result.success(
                RamCleanResult(
                    freedMb = freed,
                    availAfterMb = afterMb,
                    killedHint = res.getOrThrow().let { batch ->
                        batch.observationError ?: if (batch.dryRun) "仅预览，未休眠" else
                            "已验证 ${batch.verifiedCount} · 跳过 ${batch.skippedCount} · 失败 ${batch.failedCount}"
                    } + " · 可用内存 ${beforeMb} → ${afterMb} MB"
                )
            )
        } else {
            Result.failure(res.exceptionOrNull() ?: IllegalStateException("清理后台失败"))
        }
    }

    /** 高温 / 低电自动降档守护。 */
    private suspend fun evaluateThermalAndBatteryGuard() {
        val cfg = _config.value
        val activePkg = _runtime.value.activeAppliedPackage ?: return
        if (activePkg == QgoConfig.PACKAGE_HOME) return
        if (!commandGateway.isConnected) return
        if (!cfg.thermalGuardEnabled && !cfg.lowBatteryGuardEnabled) return

        val now = System.currentTimeMillis()
        if (now - lastGuardTriggeredMs < 90_000L) return // 90 秒冷却防抖

        val t = telemetryProvider()
        val currentProfile = cfg.gameProfiles[activePkg]
        val currentTier = currentProfile?.tier ?: QgoTier.CUSTOM

        if (cfg.thermalGuardEnabled && t.socTempAvailable && t.socTempC >= cfg.thermalThresholdC && currentTier != QgoTier.BATTERY && currentTier != QgoTier.BALANCED) {
            lastGuardTriggeredMs = now
            val stepDown = QgoPresetCatalog.buildTierProfile(activePkg, QgoTier.BALANCED, questModel)
            val label = resolveAppLabel(activePkg)
            if (applyProfileInternal(stepDown, label, "高温自动降档 (SoC ${t.socTempC.toInt()}℃)").isSuccess)
                showToast("OmniBoost 温控保护：SoC ${t.socTempC.toInt()}℃ → 已平滑降档为均衡")
            return
        }

        if (cfg.lowBatteryGuardEnabled && !t.isCharging && t.batteryPercent in 1..cfg.lowBatteryThresholdPercent && currentTier != QgoTier.BATTERY) {
            lastGuardTriggeredMs = now
            val batteryProf = QgoPresetCatalog.buildTierProfile(activePkg, QgoTier.BATTERY, questModel)
            val label = resolveAppLabel(activePkg)
            if (applyProfileInternal(batteryProf, label, "低电量自动切换续航 (${t.batteryPercent}%)").isSuccess)
                showToast("OmniBoost 低电保护：电量 ${t.batteryPercent}% → 已切换续航档")
        }
    }

    /** 开始单局帧率与功耗录制。 */
    @Synchronized fun startSessionRecording(packageName: String, appLabel: String, profileBadge: String) {
        if (activeSessionPkg != null) stopSessionRecordingAndSave()
        sessionTargetHz = if (profileBadge != "未验证") config.value.gameProfiles[packageName]?.refreshRateHz
            ?.takeIf { it in questModel.supportedRefreshRates } else null
        activeSessionPkg = packageName
        activeSessionLabel = appLabel
        activeSessionBadge = profileBadge
        activeSessionStartMs = System.currentTimeMillis()
        sessionFpsSamples.clear()
        sessionTempSamples.clear()
        sessionPowerSamples.clear()
        _runtime.update { it.copy(isRecordingSession = true, recordingSessionLabel = "$appLabel ($profileBadge)") }

        activeSessionJob = scope.launch {
            var firstBatCaptured = false
            while (isActive) {
                val t = runCatching { telemetryProvider() }.getOrNull()
                if (t != null) synchronized(this@QgoController) {
                    if (!isActive) return@launch
                    if (sessionTargetHz == null) sessionTargetHz = t.currentRefreshRateHz.toInt().takeIf { it in questModel.supportedRefreshRates }
                    if (!firstBatCaptured) {
                        activeSessionStartBat = t.batteryPercent
                        activeSessionEndBat = t.batteryPercent
                        firstBatCaptured = true
                    } else if (t.batteryPercent > 0) {
                        activeSessionEndBat = t.batteryPercent
                    }
                    t.fps?.takeIf { it > 1f }?.let { sessionFpsSamples.add(it) }
                    if (t.socTempAvailable && t.socTempC > 0f) sessionTempSamples.add(t.socTempC)
                    val powerW = kotlin.math.abs(t.batteryVoltageMv.toFloat() * t.batteryCurrentMa.toFloat()) / 1_000_000f
                    if (powerW > 0.05f) sessionPowerSamples.add(powerW)
                }
                delay(2000L)
            }
        }
    }

    /** 结束单局录制并生成复盘报告（计算平均 FPS、1% Low 帧、最高温度与平均功耗）。 */
    @Synchronized fun stopSessionRecordingAndSave(): QgoSessionReport? {
        activeSessionJob?.cancel()
        activeSessionJob = null
        val pkg = activeSessionPkg ?: return null
        val label = activeSessionLabel
        val badge = activeSessionBadge
        val startMs = activeSessionStartMs
        val endMs = System.currentTimeMillis()
        activeSessionPkg = null
        _runtime.update { it.copy(isRecordingSession = false, recordingSessionLabel = "") }

        if (endMs - startMs < 4_000L && sessionFpsSamples.isEmpty()) return null

        val sortedFps = sessionFpsSamples.sorted()
        val avgFps = if (sortedFps.isNotEmpty()) sortedFps.average().toFloat() else 0f
        val onePercentLow = if (sortedFps.isNotEmpty()) {
            val idx = ((sortedFps.size * 0.01f).toInt()).coerceIn(0, sortedFps.lastIndex)
            sortedFps[idx]
        } else 0f
        val minFps = sortedFps.firstOrNull() ?: 0f
        val maxSoc = sessionTempSamples.maxOrNull() ?: 0f
        val avgPower = if (sessionPowerSamples.isNotEmpty()) sessionPowerSamples.average().toFloat() else 0f

        val report = QgoSessionReport(
            packageName = pkg,
            appLabel = label,
            profileBadge = badge,
            startTimeMs = startMs,
            endTimeMs = endMs,
            sampleCount = sortedFps.size,
            avgFps = avgFps,
            onePercentLowFps = onePercentLow,
            minFps = minFps,
            maxSocTempC = maxSoc,
            avgPowerWatts = avgPower,
            startBatteryPercent = activeSessionStartBat,
            targetHz = sessionTargetHz,
            endBatteryPercent = activeSessionEndBat
        )
        updateConfig { cfg ->
            cfg.copy(sessionReports = (listOf(report) + cfg.sessionReports).take(20))
        }
        return report
    }

    fun deleteSessionReport(reportId: String) {
        updateConfig { cfg -> cfg.copy(sessionReports = cfg.sessionReports.filterNot { it.id == reportId }) }
    }

    // endregion

    // region Profile / Folder / Cloud Sync / Backup CRUD

    fun saveGameProfile(profile: QgoGameProfile) = updateConfig { it.savePlan(profile) }

    fun applyRecommendations(packages: Collection<String>): Set<String> {
        val candidates = packages.distinct().mapNotNull { pkg ->
            val info = runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.getOrNull()
                ?: return@mapNotNull null
            if (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) return@mapNotNull null
            QgoPresetCatalog.recommendation(pkg, resolveAppLabel(pkg), questModel)
        }
        val added = mutableSetOf<String>()
        updateConfig { current ->
            candidates.fold(current) { cfg, profile ->
                if (profile.packageName in cfg.gameProfiles) cfg else cfg.savePlan(profile).also {
                    if (profile.packageName in it.gameProfiles) added += profile.packageName
                }
            }
        }
        return added
    }

    fun removeGameProfile(packageName: String) {
        updateConfig { cfg -> cfg.copy(gameProfiles = cfg.gameProfiles - packageName,
            savedPlans = cfg.savedPlans - packageName, activePlans = cfg.activePlans - packageName) }
    }

    fun createFolder(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        updateConfig { it.copy(folders = it.folders + QgoFolder(name = clean)) }
    }

    fun deleteFolder(folderId: String) {
        updateConfig { it.copy(folders = it.folders.filterNot { f -> f.id == folderId }) }
    }

    fun togglePackageInFolder(folderId: String, packageName: String) {
        updateConfig { cfg ->
            cfg.copy(folders = cfg.folders.map { f ->
                if (f.id != folderId) f
                else {
                    val next = if (packageName in f.packageNames) f.packageNames - packageName else f.packageNames + packageName
                    f.copy(packageNames = next)
                }
            })
        }
    }

    fun toggleFavorite(packageName: String) {
        updateConfig { cfg ->
            val next = if (packageName in cfg.favoritePackages) cfg.favoritePackages - packageName else cfg.favoritePackages + packageName
            cfg.copy(favoritePackages = next)
        }
    }

    suspend fun syncCloudProfiles(url: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            return@withContext Result.failure(IllegalArgumentException("请输入有效的 http/https JSON 配置源地址"))
        }
        runCatching {
            val req = Request.Builder().url(clean).build()
            val body = httpClient.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "HTTP ${resp.code}" }
                resp.body?.string().orEmpty()
            }
            val parsed = json.decodeFromString<List<QgoCatalogEntry>>(body)
            updateConfig { it.copy(cloudRepoUrl = clean, cloudCatalog = parsed) }
            val msg = "已同步 ${parsed.size} 款云端游戏优化配置"
            _runtime.update { it.copy(lastSyncMessage = msg) }
            msg
        }
    }

    fun exportBackupJson(): String = json.encodeToString(_config.value)

    fun importBackupJson(raw: String): Result<String> = runCatching {
        val incoming = json.decodeFromString<QgoConfig>(raw)
        require(incoming.gameProfiles.all { (pkg, profile) -> profile.packageName == pkg })
        require(incoming.savedPlans.all { (pkg, plans) ->
            plans.size in 1..4 && plans.all { (name, profile) -> name.isNotBlank() && name.length <= 24 && profile.packageName == pkg } &&
                plans[incoming.activePlans[pkg]] == incoming.gameProfiles[pkg]
        })
        updateConfig { cur ->
            cur.copy(
                gameProfiles = cur.gameProfiles + incoming.gameProfiles,
                savedPlans = (cur.savedPlans - incoming.gameProfiles.keys) + incoming.savedPlans,
                activePlans = (cur.activePlans - incoming.gameProfiles.keys) + incoming.activePlans.filterKeys { it in incoming.savedPlans },
                folders = (cur.folders + incoming.folders).distinctBy { it.id },
                homeProfile = incoming.homeProfile,
                captureSettings = incoming.captureSettings
            )
        }
        "已导入 ${incoming.gameProfiles.size} 个游戏优化配置与 ${incoming.folders.size} 个文件夹"
    }

    fun clearLogs() { _applyLogs.value = emptyList() }

    private fun appendLog(log: QgoApplyLog) {
        _applyLogs.update { (listOf(log) + it).take(80) }
    }

    private fun resolveAppLabel(pkg: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(pkg, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(pkg)

    private fun showToast(msg: String) {
        mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    // endregion

    companion object {
        private const val PREFS_NAME = "omniquest_qgo"
        private const val KEY_CONFIG = "qgo_config_v1"

        private val OCULUS_OPT_KEYS = listOf(
            "debug.oculus.textureWidth",
            "debug.oculus.textureHeight",
            "debug.oculus.refreshRate",
            "debug.oculus.cpuLevel",
            "debug.oculus.gpuLevel",
            "debug.oculus.adrenoboost",
            "debug.oculus.foveation.level",
            "debug.oculus.foveation.dynamic",
            "debug.oculus.layerFilter",
            "debug.oculus.dynResScaler",
            "debug.oculus.forceSpaceWarp",
            "debug.oculus.adaptiveSpaceWarp"
        )

        private val OCULUS_CAPTURE_KEYS = listOf(
            "debug.oculus.capture.width",
            "debug.oculus.capture.height",
            "debug.oculus.capture.bitrate",
            "debug.oculus.fullRateCapture",
            "debug.oculus.screenCaptureEye"
        )
    }
}
