package com.omniquest.app.appvolume

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.util.Calendar
import java.util.UUID

internal class AppVolumeController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway,
    private val foregroundPackageProvider: () -> String
) {
    private val store = AppVolumeStore(context)
    private val bridge = ShizukuAudioBridge(context, shizuku, commandGateway)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _config = MutableStateFlow(store.load())
    val config: StateFlow<AppVolumeConfig> = _config.asStateFlow()

    private val _runtime = MutableStateFlow(AppVolumeRuntimeState())
    val runtime: StateFlow<AppVolumeRuntimeState> = _runtime.asStateFlow()

    private val _outputDevices = MutableStateFlow<List<AudioOutputDeviceInfo>>(emptyList())
    val outputDevices: StateFlow<List<AudioOutputDeviceInfo>> = _outputDevices.asStateFlow()

    private val _activePlayers = MutableStateFlow<List<ActivePlayerInfo>>(emptyList())
    val activePlayers: StateFlow<List<ActivePlayerInfo>> = _activePlayers.asStateFlow()

    private val _effectiveVolumes = MutableStateFlow<Map<String, EffectiveAppVolume>>(emptyMap())
    val effectiveVolumes: StateFlow<Map<String, EffectiveAppVolume>> = _effectiveVolumes.asStateFlow()

    private val _changeLogs = MutableStateFlow<List<VolumeChangeLog>>(emptyList())
    val changeLogs: StateFlow<List<VolumeChangeLog>> = _changeLogs.asStateFlow()

    private val _conflicts = MutableStateFlow<List<VolumeConflictItem>>(emptyList())
    val conflicts: StateFlow<List<VolumeConflictItem>> = _conflicts.asStateFlow()

    // 临时手动覆盖（仅本次，不写入持久化）
    private val tempManualVolumes = LinkedHashMap<String, Pair<Int, Boolean>>() // pkg -> (vol, muted)

    // 自动化规则当前覆盖
    private val autoOverrideVolumes = LinkedHashMap<String, Pair<Int, String>>() // pkg -> (vol, ruleName)
    private val autoMutedApps = HashSet<String>()
    private var autoActiveSceneId: String? = null
    private val lastAppliedKeyByPkg = HashMap<String, Pair<Int, Set<Int>>>() // pkg -> (effectiveVol, piids)
    private val lastApplyStatusByPkg = HashMap<String, VolumeApplyStatus>()

    // 批量调节撤销快照
    private data class BatchUndoSnapshot(
        val config: AppVolumeConfig,
        val tempManual: Map<String, Pair<Int, Boolean>>
    )
    private var lastBatchUndo: BatchUndoSnapshot? = null
    val canUndoBatch: MutableStateFlow<Boolean> = MutableStateFlow(false)

    // 调节测试前快照（5.1）
    private var testBeforeSnapshot: Pair<Int, Boolean>? = null

    init {
        refreshAllOnce()
        recomputeConflicts()
        scope.launch {
            shizuku.status.collect { status ->
                val connected = status.connected || commandGateway.isConnected
                _runtime.update { it.copy(shizukuConnected = connected) }
                if (connected && _config.value.reapplyOnReconnect) {
                    refreshAndSyncLoopOnce(forceReapply = true)
                }
            }
        }
        scope.launch {
            while (isActive) {
                refreshAndSyncLoopOnce(forceReapply = false)
                delay(1800L)
            }
        }
    }

    fun refreshAllOnce() {
        scope.launch { refreshAndSyncLoopOnce(forceReapply = false) }
    }

    fun reapplyAllSavedVolumes() {
        scope.launch {
            lastAppliedKeyByPkg.clear()
            refreshAndSyncLoopOnce(forceReapply = true)
        }
    }

    private suspend fun refreshAndSyncLoopOnce(forceReapply: Boolean) {
        val cfg = _config.value
        val now = System.currentTimeMillis()

        // 1. 检查暂停自动恢复
        if (cfg.paused && cfg.pauseAutoResumeAtMs != null && now >= cfg.pauseAutoResumeAtMs) {
            updateConfig { it.copy(paused = false, pauseAutoResumeAtMs = null) }
        }
        // 2. 检查临时场景到期
        val ts = cfg.tempScene
        if (ts?.expiresAtMs != null && now >= ts.expiresAtMs) {
            updateConfig { it.copy(tempScene = null) }
            if (cfg.showSceneToast) showToast("临时音量场景已结束，已恢复当前规则音量")
        }

        // 3. 探测输出设备、系统媒体音量、活跃播放器
        val devices = bridge.queryOutputDevices()
        val activeDev = devices.firstOrNull { it.isActive }
            ?: devices.firstOrNull()
            ?: AudioOutputDeviceInfo("speaker", "本机扬声器", "本机扬声器", isActive = true)
        _outputDevices.value = devices

        val sysVol = bridge.getSystemMediaVolumePercent()
        val players = bridge.queryActivePlayers()
        _activePlayers.value = players

        // 4. 评估自动化规则
        val activeRuleIds = evaluateAutomationRules(players, activeDev)

        // 5. 计算所有相关应用的生效音量
        val allPkgs = buildSet {
            addAll(players.map { it.packageName })
            addAll(_config.value.profiles.keys)
            addAll(tempManualVolumes.keys)
            addAll(autoOverrideVolumes.keys)
            activeSceneOrNull()?.let { sc ->
                addAll(sc.appVolumes.keys)
                addAll(sc.mutedApps)
            }
        }

        val playersByPkg = players.groupBy { it.packageName }
        val resolvedMap = LinkedHashMap<String, EffectiveAppVolume>()
        val activeCfg = _config.value

        for (pkg in allPkgs) {
            val pkgPlayers = playersByPkg[pkg].orEmpty()
            val eff = resolveEffectiveVolume(pkg, activeCfg, activeDev, pkgPlayers)
            resolvedMap[pkg] = eff

            // 当服务开启、未暂停且该应用有活跃播放器时，下发真实音量
            if (activeCfg.serviceEnabled && !activeCfg.paused && pkgPlayers.isNotEmpty()) {
                val targetVol = eff.displayVolume
                val piids = pkgPlayers.map { it.piid }.toSet()
                val prev = lastAppliedKeyByPkg[pkg]
                if (forceReapply || prev == null || prev.first != targetVol || prev.second != piids) {
                    val (status, _) = bridge.applyVolumeForPackage(pkg, targetVol)
                    lastApplyStatusByPkg[pkg] = status
                    lastAppliedKeyByPkg[pkg] = targetVol to piids
                    resolvedMap[pkg] = eff.copy(applyStatus = status)
                }
            }
        }

        _effectiveVolumes.value = resolvedMap
        _runtime.update {
            it.copy(
                shizukuConnected = bridge.isShizukuConnected(),
                audioBinderReady = bridge.audioBinderReady,
                overlayGranted = Settings.canDrawOverlays(context),
                activeOutputDevice = activeDev,
                systemMediaVolumePercent = sysVol,
                activeRuleIds = activeRuleIds,
                lastDiagnosticMessage = when {
                    !bridge.isShizukuConnected() -> "Shizuku 服务未连接，请先启动内置 Shizuku"
                    bridge.audioBinderReady -> "IAudioService 直连正常，已识别 ${players.size} 个播放器"
                    else -> bridge.lastError ?: "已通过 dumpsys 识别 ${players.size} 个播放器（只读）"
                }
            )
        }
    }

    private fun activeSceneOrNull(): VolumeScene? {
        val cfg = _config.value
        val targetId = cfg.tempScene?.sceneId ?: autoActiveSceneId ?: cfg.activeSceneId ?: return null
        return cfg.scenes.firstOrNull { it.id == targetId }
    }

    /**
     * 统一音量来源优先级：
     * 临时手动调整 ＞ 当前场景 / 自动化覆盖 ＞ 输出设备配置 ＞ 应用默认音量 ＞ 系统默认 (100%)
     */
    fun resolveEffectiveVolume(
        packageName: String,
        cfg: AppVolumeConfig = _config.value,
        activeDevice: AudioOutputDeviceInfo = _runtime.value.activeOutputDevice,
        pkgPlayers: List<ActivePlayerInfo> = _activePlayers.value.filter { it.packageName == packageName }
    ): EffectiveAppVolume {
        val profile = cfg.profiles[packageName]
        val savedDefault = profile?.defaultVolume ?: 100
        val scene = activeSceneOrNull()

        var effVol = 100
        var effMuted = false
        var sourceType = VolumeSourceType.SYSTEM_DEFAULT
        var sourceDetail = "系统默认 100%"

        // 1. 应用默认
        if (profile != null) {
            effVol = profile.defaultVolume
            effMuted = profile.defaultMuted
            sourceType = VolumeSourceType.APP_DEFAULT
            sourceDetail = "应用默认 ${profile.defaultVolume}%"
        }
        // 2. 输出设备配置
        val devVol = profile?.deviceVolumes?.get(activeDevice.id)
        if (devVol != null) {
            effVol = devVol
            effMuted = devVol == 0
            sourceType = VolumeSourceType.OUTPUT_DEVICE
            sourceDetail = "${activeDevice.name} 配置 ${devVol}%"
        }
        // 3. 自动化覆盖
        val autoVol = autoOverrideVolumes[packageName]
        if (autoVol != null) {
            effVol = autoVol.first
            effMuted = packageName in autoMutedApps || effVol == 0
            sourceType = VolumeSourceType.AUTOMATION_OVERRIDE
            sourceDetail = "自动化「${autoVol.second}」"
        } else if (packageName in autoMutedApps) {
            effMuted = true
            sourceType = VolumeSourceType.AUTOMATION_OVERRIDE
            sourceDetail = "自动化静音"
        }
        // 4. 当前场景覆盖
        if (scene != null) {
            if (packageName in scene.mutedApps) {
                effMuted = true
                sourceType = VolumeSourceType.SCENE_OVERRIDE
                sourceDetail = "场景「${scene.name}」静音"
            } else if (packageName in scene.appVolumes) {
                effVol = scene.appVolumes[packageName]!!
                effMuted = effVol == 0
                sourceType = VolumeSourceType.SCENE_OVERRIDE
                sourceDetail = "场景「${scene.name}」${effVol}%"
            }
        }
        // 5. 临时手动调整（最高优先级）
        val temp = tempManualVolumes[packageName]
        if (temp != null) {
            effVol = temp.first
            effMuted = temp.second
            sourceType = VolumeSourceType.TEMP_MANUAL
            sourceDetail = "混音台临时调节"
        }

        val status = when {
            !bridge.isShizukuConnected() -> VolumeApplyStatus.WAITING_SERVICE
            pkgPlayers.isEmpty() -> VolumeApplyStatus.ON_PLAYBACK
            else -> lastApplyStatusByPkg[packageName] ?: if (pkgPlayers.any { it.hasControlProxy }) VolumeApplyStatus.APPLIED else VolumeApplyStatus.UNAVAILABLE
        }

        return EffectiveAppVolume(
            packageName = packageName,
            effectiveVolume = effVol.coerceIn(0, 100),
            effectiveMuted = effMuted,
            savedDefaultVolume = savedDefault,
            sourceType = sourceType,
            sourceDetail = sourceDetail,
            applyStatus = status,
            players = pkgPlayers,
            pinned = profile?.pinned == true,
            hasCustomConfig = profile != null && (profile.defaultVolume != 100 || profile.defaultMuted || profile.deviceVolumes.isNotEmpty() || profile.pinned)
        )
    }

    // region User Adjustments & Save Target (全局交互规则)

    fun setSystemMediaVolume(percent: Int) {
        bridge.setSystemMediaVolumePercent(percent)
        _runtime.update { it.copy(systemMediaVolumePercent = bridge.getSystemMediaVolumePercent()) }
    }

    fun setSaveTarget(target: VolumeSaveTarget) {
        updateConfig { it.copy(saveTarget = target) }
    }

    fun setAppVolume(
        packageName: String,
        appLabel: String,
        volumePercent: Int,
        saveTarget: VolumeSaveTarget = _config.value.saveTarget
    ) {
        val clamped = volumePercent.coerceIn(0, 100)
        val before = resolveEffectiveVolume(packageName)
        val beforeStr = if (before.effectiveMuted) "静音" else "${before.effectiveVolume}%"

        when (saveTarget) {
            VolumeSaveTarget.SESSION_ONLY -> {
                tempManualVolumes[packageName] = clamped to (clamped == 0)
            }
            VolumeSaveTarget.APP_DEFAULT -> {
                tempManualVolumes.remove(packageName)
                updateProfile(packageName) { p ->
                    p.copy(defaultVolume = clamped, defaultMuted = clamped == 0, lastActiveMs = System.currentTimeMillis())
                }
            }
            VolumeSaveTarget.CURRENT_SCENE -> {
                tempManualVolumes.remove(packageName)
                val targetSceneId = _config.value.tempScene?.sceneId ?: _config.value.activeSceneId ?: _config.value.scenes.firstOrNull()?.id
                if (targetSceneId != null) {
                    updateConfig { cfg ->
                        cfg.copy(scenes = cfg.scenes.map { sc ->
                            if (sc.id == targetSceneId) {
                                sc.copy(
                                    appVolumes = sc.appVolumes + (packageName to clamped),
                                    mutedApps = if (clamped == 0) sc.mutedApps + packageName else sc.mutedApps - packageName
                                )
                            } else sc
                        })
                    }
                }
            }
        }

        scope.launch {
            val (status, _) = bridge.applyVolumeForPackage(packageName, clamped)
            lastApplyStatusByPkg[packageName] = status
            val after = resolveEffectiveVolume(packageName).copy(applyStatus = status)
            _effectiveVolumes.update { it + (packageName to after) }
            recordChangeLog(
                packageName = packageName,
                appLabel = appLabel,
                oldSummary = beforeStr,
                newSummary = "${clamped}% (${saveTarget.label})",
                reason = "混音台调节（${saveTarget.label}）",
                sourceType = after.sourceType,
                applyStatus = status
            )
        }
    }

    fun toggleAppMute(packageName: String, appLabel: String) {
        val cur = resolveEffectiveVolume(packageName)
        val profile = _config.value.profiles[packageName] ?: AppAudioProfile(packageName)
        if (!cur.effectiveMuted) {
            // 执行静音，记录静音前音量
            updateProfile(packageName) { it.copy(preMuteVolume = cur.effectiveVolume.coerceAtLeast(10)) }
            setAppVolume(packageName, appLabel, 0, _config.value.saveTarget)
        } else {
            val restoreVol = when (profile.muteRestorePolicy) {
                MuteRestorePolicy.PRE_MUTE -> profile.preMuteVolume.coerceIn(10, 100)
                MuteRestorePolicy.APP_DEFAULT -> profile.defaultVolume.coerceIn(10, 100)
            }
            setAppVolume(packageName, appLabel, restoreVol, _config.value.saveTarget)
        }
    }

    fun resetAppVolume(packageName: String, appLabel: String) {
        val before = resolveEffectiveVolume(packageName)
        tempManualVolumes.remove(packageName)
        updateProfile(packageName) { it.copy(defaultVolume = 100, defaultMuted = false) }
        scope.launch {
            val (status, _) = bridge.applyVolumeForPackage(packageName, 100)
            lastApplyStatusByPkg[packageName] = status
            _effectiveVolumes.update { it + (packageName to resolveEffectiveVolume(packageName).copy(applyStatus = status)) }
            recordChangeLog(
                packageName = packageName,
                appLabel = appLabel,
                oldSummary = "${before.displayVolume}%",
                newSummary = "100% (默认)",
                reason = "恢复默认音量",
                sourceType = VolumeSourceType.APP_DEFAULT,
                applyStatus = status
            )
        }
    }

    fun toggleAppPinned(packageName: String) {
        val maxOrder = _config.value.profiles.values.maxOfOrNull { it.pinOrder } ?: 0
        updateProfile(packageName) { p ->
            p.copy(pinned = !p.pinned, pinOrder = if (!p.pinned) maxOrder + 1 else p.pinOrder)
        }
    }

    fun movePinnedApp(packageName: String, moveUp: Boolean) {
        val pinned = _config.value.profiles.values.filter { it.pinned }.sortedBy { it.pinOrder }.toMutableList()
        val idx = pinned.indexOfFirst { it.packageName == packageName }
        if (idx < 0) return
        val swapIdx = if (moveUp) idx - 1 else idx + 1
        if (swapIdx !in pinned.indices) return
        val tmp = pinned[idx]; pinned[idx] = pinned[swapIdx]; pinned[swapIdx] = tmp
        updateConfig { cfg ->
            val next = cfg.profiles.toMutableMap()
            pinned.forEachIndexed { i, p -> next[p.packageName] = p.copy(pinOrder = i) }
            cfg.copy(profiles = next)
        }
    }

    fun setAppDeviceVolume(packageName: String, deviceId: String, volumePercent: Int?) {
        updateProfile(packageName) { p ->
            val next = if (volumePercent == null) p.deviceVolumes - deviceId else p.deviceVolumes + (deviceId to volumePercent.coerceIn(0, 100))
            p.copy(deviceVolumes = next)
        }
        reapplyAllSavedVolumes()
    }

    fun clearAppProfile(packageName: String) {
        tempManualVolumes.remove(packageName)
        updateConfig { cfg -> cfg.copy(profiles = cfg.profiles - packageName) }
        reapplyAllSavedVolumes()
    }

    /** 1.3 批量调节 + 支持一键撤销。 */
    fun batchAdjustApps(
        packages: Set<String>,
        volumePercent: Int? = null,
        mute: Boolean? = null,
        resetDefault: Boolean = false
    ) {
        if (packages.isEmpty()) return
        lastBatchUndo = BatchUndoSnapshot(_config.value, tempManualVolumes.toMap())
        canUndoBatch.value = true

        for (pkg in packages) {
            when {
                resetDefault -> {
                    tempManualVolumes.remove(pkg)
                    updateProfile(pkg) { it.copy(defaultVolume = 100, defaultMuted = false) }
                }
                mute != null -> {
                    tempManualVolumes[pkg] = (if (mute) 0 else (_config.value.profiles[pkg]?.defaultVolume ?: 100)) to mute
                }
                volumePercent != null -> {
                    val v = volumePercent.coerceIn(0, 100)
                    tempManualVolumes[pkg] = v to (v == 0)
                }
            }
        }
        reapplyAllSavedVolumes()
    }

    fun undoLastBatch(): Boolean {
        val snap = lastBatchUndo ?: return false
        tempManualVolumes.clear()
        tempManualVolumes.putAll(snap.tempManual)
        _config.value = snap.config
        store.save(snap.config)
        lastBatchUndo = null
        canUndoBatch.value = false
        reapplyAllSavedVolumes()
        return true
    }

    // endregion

    // region Scenes (3. 场景)

    fun activateScene(sceneId: String?, tempDurationMinutes: Int? = null) {
        val scene = _config.value.scenes.firstOrNull { it.id == sceneId }
        if (tempDurationMinutes != null && scene != null) {
            val exp = if (tempDurationMinutes > 0) System.currentTimeMillis() + tempDurationMinutes * 60_000L else null
            updateConfig { it.copy(tempScene = TempSceneState(scene.id, exp)) }
        } else {
            updateConfig { it.copy(activeSceneId = sceneId, tempScene = null) }
        }
        scene?.systemMediaVolume?.let { setSystemMediaVolume(it) }
        if (_config.value.showSceneToast && scene != null) {
            showToast("已切换音量场景：${scene.name}")
        }
        reapplyAllSavedVolumes()
    }

    fun endTempScene() {
        updateConfig { it.copy(tempScene = null) }
        if (_config.value.showSceneToast) showToast("已结束临时场景，重新计算生效音量")
        reapplyAllSavedVolumes()
    }

    fun restoreDailyVolume() {
        tempManualVolumes.clear()
        updateConfig { it.copy(activeSceneId = null, tempScene = null) }
        reapplyAllSavedVolumes()
    }

    fun upsertScene(scene: VolumeScene) {
        updateConfig { cfg ->
            val exists = cfg.scenes.any { it.id == scene.id }
            val next = if (exists) cfg.scenes.map { if (it.id == scene.id) scene else it } else cfg.scenes + scene
            cfg.copy(scenes = next)
        }
        reapplyAllSavedVolumes()
    }

    fun deleteScene(sceneId: String) {
        updateConfig { cfg ->
            cfg.copy(
                scenes = cfg.scenes.filterNot { it.id == sceneId },
                activeSceneId = if (cfg.activeSceneId == sceneId) null else cfg.activeSceneId,
                tempScene = if (cfg.tempScene?.sceneId == sceneId) null else cfg.tempScene
            )
        }
        reapplyAllSavedVolumes()
    }

    // endregion

    // region Automation (4. 自动化)

    fun upsertRule(rule: VolumeAutoRule) {
        updateConfig { cfg ->
            val exists = cfg.rules.any { it.id == rule.id }
            val next = if (exists) cfg.rules.map { if (it.id == rule.id) rule else it } else listOf(rule) + cfg.rules
            cfg.copy(rules = next)
        }
        reapplyAllSavedVolumes()
    }

    fun deleteRule(ruleId: String) {
        updateConfig { cfg -> cfg.copy(rules = cfg.rules.filterNot { it.id == ruleId }) }
        reapplyAllSavedVolumes()
    }

    private fun evaluateAutomationRules(
        players: List<ActivePlayerInfo>,
        activeDevice: AudioOutputDeviceInfo
    ): Set<String> {
        val cfg = _config.value
        autoOverrideVolumes.clear()
        autoMutedApps.clear()
        autoActiveSceneId = null
        if (!cfg.serviceEnabled || cfg.paused) return emptySet()

        val fgPkg = foregroundPackageProvider()
        val playingPkgs = players.filter { it.isPlaying }.map { it.packageName }.toSet()
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val dow = ((cal.get(Calendar.DAY_OF_WEEK) + 5) % 7) + 1 // 1=Mon..7=Sun

        val matched = cfg.rules
            .filter { it.enabled && matchesAutoRule(it, fgPkg, playingPkgs, activeDevice.id, hour, dow) }
            .sortedByDescending { it.priority }

        for (rule in matched) {
            if (autoActiveSceneId == null && rule.actionSceneId != null) {
                autoActiveSceneId = rule.actionSceneId
            }
            rule.actionAppVolumes.forEach { (pkg, vol) ->
                if (pkg !in autoOverrideVolumes) autoOverrideVolumes[pkg] = vol to rule.name
            }
            autoMutedApps.addAll(rule.actionMuteApps)
        }
        return matched.map { it.id }.toSet()
    }

    private fun matchesAutoRule(
        rule: VolumeAutoRule,
        fgPkg: String,
        playingPkgs: Set<String>,
        deviceId: String,
        hour: Int,
        dayOfWeek: Int
    ): Boolean {
        val checks = mutableListOf<Boolean>()
        if (rule.foregroundPackages.isNotEmpty()) checks += (fgPkg in rule.foregroundPackages)
        if (rule.playingPackages.isNotEmpty()) checks += rule.playingPackages.any { it in playingPkgs }
        if (rule.deviceIds.isNotEmpty()) checks += (deviceId in rule.deviceIds)
        if (rule.timeEnabled) {
            val inHour = if (rule.startHour <= rule.endHour) hour in rule.startHour..rule.endHour else hour >= rule.startHour || hour <= rule.endHour
            val inDay = rule.daysOfWeek.isEmpty() || dayOfWeek in rule.daysOfWeek
            checks += (inHour && inDay)
        }
        if (checks.isEmpty()) return false
        return if (rule.matchAll) checks.all { it } else checks.any { it }
    }

    /** 4.4 规则预览模拟器。 */
    fun simulateAutomation(hour: Int, deviceId: String, foregroundPkg: String): VolumeSimulationResult {
        val cfg = _config.value
        val playingSet = if (foregroundPkg.isNotBlank()) setOf(foregroundPkg) else emptySet()
        val matched = cfg.rules
            .filter { it.enabled && matchesAutoRule(it, foregroundPkg, playingSet, deviceId, hour, 1) }
            .sortedByDescending { it.priority }

        val sceneId = matched.firstNotNullOfOrNull { it.actionSceneId } ?: cfg.activeSceneId
        val scene = cfg.scenes.firstOrNull { it.id == sceneId }
        val results = LinkedHashMap<String, Pair<Int, String>>()

        val sampleApps = buildSet {
            if (foregroundPkg.isNotBlank()) add(foregroundPkg)
            addAll(cfg.profiles.keys)
            matched.forEach { addAll(it.actionAppVolumes.keys); addAll(it.actionMuteApps) }
            scene?.let { addAll(it.appVolumes.keys); addAll(it.mutedApps) }
        }
        for (pkg in sampleApps) {
            var vol = cfg.profiles[pkg]?.defaultVolume ?: 100
            var reason = "应用默认"
            cfg.profiles[pkg]?.deviceVolumes?.get(deviceId)?.let { vol = it; reason = "设备配置" }
            matched.firstOrNull { pkg in it.actionAppVolumes || pkg in it.actionMuteApps }?.let { r ->
                vol = if (pkg in r.actionMuteApps) 0 else (r.actionAppVolumes[pkg] ?: vol)
                reason = "自动化「${r.name}」"
            }
            scene?.let { sc ->
                if (pkg in sc.mutedApps) { vol = 0; reason = "场景「${sc.name}」静音" }
                else if (pkg in sc.appVolumes) { vol = sc.appVolumes[pkg]!!; reason = "场景「${sc.name}」" }
            }
            results[pkg] = vol to reason
        }
        return VolumeSimulationResult(matched, scene?.name, results)
    }

    // endregion

    // region Testing, Conflicts & Backup (5. & 6.)

    /** 5.1 调节测试：记录测试前设置并下发 100% / 50% / 0% / 恢复。 */
    suspend fun runVolumeTestStep(packageName: String, targetPercent: Int?): Pair<VolumeApplyStatus, String> {
        if (testBeforeSnapshot == null) {
            val cur = resolveEffectiveVolume(packageName)
            testBeforeSnapshot = cur.effectiveVolume to cur.effectiveMuted
        }
        val effectiveTarget = targetPercent ?: (testBeforeSnapshot?.let { if (it.second) 0 else it.first } ?: 100)
        if (targetPercent == null) testBeforeSnapshot = null
        val res = bridge.applyVolumeForPackage(packageName, effectiveTarget)
        lastApplyStatusByPkg[packageName] = res.first
        _effectiveVolumes.update { it + (packageName to resolveEffectiveVolume(packageName).copy(applyStatus = res.first)) }
        return res
    }

    fun recomputeConflicts() {
        val rules = _config.value.rules.filter { it.enabled }
        val items = mutableListOf<VolumeConflictItem>()
        // 检查同时改动同一个 App 音量的多条自动化规则
        val byApp = LinkedHashMap<String, MutableList<VolumeAutoRule>>()
        for (r in rules) {
            (r.actionAppVolumes.keys + r.actionMuteApps).forEach { pkg ->
                byApp.getOrPut(pkg) { mutableListOf() }.add(r)
            }
        }
        for ((pkg, list) in byApp) {
            if (list.size >= 2) {
                val sorted = list.sortedByDescending { it.priority }
                val winner = sorted.first()
                items += VolumeConflictItem(
                    id = "vol_cf_$pkg",
                    title = "多条自动化规则同时控制 $pkg",
                    detail = "共有 ${list.size} 条启用规则指向同一应用，同时命中时由高优先级（P${winner.priority}）「${winner.name}」胜出。",
                    ruleIds = sorted.map { it.id },
                    winningRuleId = winner.id
                )
            }
        }
        _conflicts.value = items
    }

    fun exportBackupJson(): String = store.json.encodeToString(_config.value)

    fun previewBackupImport(rawJson: String, installedPackages: Set<String>): Result<VolumeBackupPreview> = runCatching {
        val incoming = store.json.decodeFromString<AppVolumeConfig>(rawJson)
        val existingPkgs = _config.value.profiles.keys
        VolumeBackupPreview(
            profilesCount = incoming.profiles.size,
            scenesCount = incoming.scenes.size,
            rulesCount = incoming.rules.size,
            overwriteApps = incoming.profiles.keys.filter { it in existingPkgs },
            uninstalledApps = incoming.profiles.keys.filter { it !in installedPackages },
            rawJson = rawJson
        )
    }

    fun importBackupJson(rawJson: String, replaceAll: Boolean): Result<String> = runCatching {
        val incoming = store.json.decodeFromString<AppVolumeConfig>(rawJson)
        updateConfig { cur ->
            if (replaceAll) incoming
            else cur.copy(
                profiles = cur.profiles + incoming.profiles,
                scenes = (cur.scenes + incoming.scenes).distinctBy { it.id },
                rules = (incoming.rules + cur.rules).distinctBy { it.id }
            )
        }
        reapplyAllSavedVolumes()
        "已导入 ${incoming.profiles.size} 个应用音量、${incoming.scenes.size} 个场景、${incoming.rules.size} 条规则"
    }

    fun clearLogs() { _changeLogs.value = emptyList() }

    fun resetAllConfigs() {
        tempManualVolumes.clear()
        store.clearAll()
        _config.value = AppVolumeConfig()
        _changeLogs.value = emptyList()
        recomputeConflicts()
        reapplyAllSavedVolumes()
    }

    fun setPaused(paused: Boolean, autoResumeMinutes: Int? = null) {
        val resumeAt = if (paused && autoResumeMinutes != null && autoResumeMinutes > 0) {
            System.currentTimeMillis() + autoResumeMinutes * 60_000L
        } else null
        updateConfig { it.copy(paused = paused, pauseAutoResumeAtMs = resumeAt) }
        if (!paused) reapplyAllSavedVolumes()
    }

    fun updateConfig(transform: (AppVolumeConfig) -> AppVolumeConfig) {
        val next = transform(_config.value)
        _config.value = next
        store.save(next)
        recomputeConflicts()
    }

    fun updateProfile(packageName: String, transform: (AppAudioProfile) -> AppAudioProfile) {
        updateConfig { cfg ->
            val cur = cfg.profiles[packageName] ?: AppAudioProfile(packageName)
            cfg.copy(profiles = cfg.profiles + (packageName to transform(cur)))
        }
    }

    private fun recordChangeLog(
        packageName: String,
        appLabel: String,
        oldSummary: String,
        newSummary: String,
        reason: String,
        sourceType: VolumeSourceType,
        applyStatus: VolumeApplyStatus,
        sceneId: String? = null,
        ruleId: String? = null
    ) {
        val entry = VolumeChangeLog(
            packageName = packageName,
            appLabel = appLabel,
            oldSummary = oldSummary,
            newSummary = newSummary,
            reason = reason,
            sourceType = sourceType,
            applyStatus = applyStatus,
            sceneId = sceneId,
            ruleId = ruleId
        )
        _changeLogs.update { (listOf(entry) + it).take(120) }
    }

    private fun showToast(msg: String) {
        mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    // endregion
}
