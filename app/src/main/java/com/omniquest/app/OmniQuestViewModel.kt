package com.omniquest.app

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.omniquest.app.service.OmniDaemonService
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.core.database.AppCustomMetaEntity
import com.omniquest.core.database.AutomationRuleEntity
import com.omniquest.core.database.NetworkBookmarkEntity
import com.omniquest.core.database.SavedAdbCommandEntity
import com.omniquest.core.database.toEntity
import com.omniquest.core.database.toModel
import com.omniquest.core.model.AdbCommandLog
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.AiChatMessage
import com.omniquest.core.model.AiPendingConfirmation
import com.omniquest.core.model.AppRepoSource
import com.omniquest.core.model.AppSettingsState
import com.omniquest.core.model.AutomationActionStep
import com.omniquest.core.model.AutomationRule
import com.omniquest.core.model.AutomationTriggerType
import com.omniquest.core.model.BackupRecord
import com.omniquest.core.model.CapabilityItem
import com.omniquest.core.model.CaptureConfig
import com.omniquest.core.model.ConnectedRemoteDevice
import com.omniquest.core.model.DeviceStaticInfo
import com.omniquest.core.model.DeviceTelemetry
import com.omniquest.core.model.DownloadTaskItem
import com.omniquest.core.model.FileItem
import com.omniquest.core.model.InstallTaskItem
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.NetworkStorageBookmark
import com.omniquest.core.model.NetworkStorageProtocol
import com.omniquest.core.model.OptimizationProfile
import com.omniquest.core.model.PerformanceOverlayConfig
import com.omniquest.core.model.PermissionStatusItem
import com.omniquest.core.model.ProfileApplyResult
import com.omniquest.core.model.SpatialWidgetConfig
import com.omniquest.core.model.TelemetrySample
import com.omniquest.core.model.UsageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

class OmniQuestViewModel(application: Application) : AndroidViewModel(application) {
    val container: OmniContainer = (application as OmniQuestApplication).container
    internal val updateChecker = com.omniquest.app.update.GitHubUpdateChecker(
        container.httpClient,
        viewModelScope,
        application.getSharedPreferences("github_updates", android.content.Context.MODE_PRIVATE)
    )
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val staticInfo: DeviceStaticInfo = container.staticInfo
    val telemetry: StateFlow<DeviceTelemetry> = container.latestTelemetry
    val adbState: StateFlow<AdbConnectionState> = container.commandGateway.connectionState
    val directAdbState: StateFlow<AdbConnectionState> = container.adbClient.connectionState
    val adbError: StateFlow<String?> = container.commandGateway.lastError
    val adbLogs: StateFlow<List<AdbCommandLog>> = container.commandGateway.commandLogs
    val installQueue: StateFlow<List<InstallTaskItem>> = container.appService.installQueue
    val downloadTasks: StateFlow<List<DownloadTaskItem>> = container.downloadService.tasks
    val remoteServerRunning: StateFlow<Boolean> = container.companionServer.isRunning
    val connectedRemoteDevices: StateFlow<List<ConnectedRemoteDevice>> = container.companionServer.connectedDevices

    val settings: StateFlow<AppSettingsState> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettingsState())

    val captureConfig: StateFlow<CaptureConfig> = container.settingsRepository.captureConfigFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, CaptureConfig())

    val overlayConfig: StateFlow<PerformanceOverlayConfig> = container.settingsRepository.overlayConfigFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, PerformanceOverlayConfig())

    val spatialWidgets: StateFlow<List<SpatialWidgetConfig>> = container.settingsRepository.widgetsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, container.settingsRepository.defaultWidgets())

    val repoSources: StateFlow<List<AppRepoSource>> = container.settingsRepository.repoSourcesFlow
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val profiles: StateFlow<List<OptimizationProfile>> = container.database.optimizationProfileDao()
        .observeAll()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val telemetryHistory: StateFlow<List<TelemetrySample>> = container.database.telemetrySampleDao()
        .observeRecent(120)
        .map { list ->
            list.reversed().map {
                fun measured(value: Float) = value.takeIf { metric -> it.measuredMetrics && metric >= 0f }
                TelemetrySample(
                    it.timestampMs, it.packageName, measured(it.fps), measured(it.frameTimeMs),
                    measured(it.cpuUsage), measured(it.gpuUsage), it.ramUsedMb, it.batteryPercent,
                    it.batteryTempC, it.socTempC, it.refreshRateHz
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val backupRecords: StateFlow<List<BackupRecord>> = container.database.backupRecordDao()
        .observeAll()
        .map { list ->
            list.map {
                BackupRecord(
                    id = it.id, packageName = it.packageName, appLabel = it.appLabel,
                    versionName = it.versionName, backupDirPath = it.backupDirPath,
                    createdAtMs = it.createdAtMs, totalSizeBytes = it.totalSizeBytes,
                    sha256 = it.sha256, backedUpApk = it.backedUpApk, backedUpObb = it.backedUpObb,
                    backedUpExternalData = it.backedUpExternalData, backedUpProfile = it.backedUpProfile
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val automationRules: StateFlow<List<AutomationRule>> = container.database.automationRuleDao()
        .observeAll()
        .map { list ->
            list.map { e ->
                AutomationRule(
                    id = e.id, name = e.name, enabled = e.enabled,
                    triggerType = runCatching { AutomationTriggerType.valueOf(e.triggerType) }.getOrDefault(AutomationTriggerType.MANUAL),
                    triggerParam = e.triggerParam, conditionExpr = e.conditionExpr,
                    actions = runCatching { json.decodeFromString<List<AutomationActionStep>>(e.actionsJson) }.getOrDefault(emptyList()),
                    lastRunMs = e.lastRunMs, lastRunResult = e.lastRunResult
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val networkBookmarks: StateFlow<List<NetworkStorageBookmark>> = container.database.networkBookmarkDao()
        .observeAll()
        .map { list ->
            list.map {
                NetworkStorageBookmark(
                    it.id, it.name,
                    runCatching { NetworkStorageProtocol.valueOf(it.protocol) }.getOrDefault(NetworkStorageProtocol.SMB),
                    it.host, it.port, it.shareOrPath, it.username, it.password
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val savedCommands: StateFlow<List<SavedAdbCommandEntity>> = container.database.savedAdbCommandDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _apps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val apps: StateFlow<List<InstalledAppInfo>> = _apps.asStateFlow()

    private val _appsLoading = MutableStateFlow(false)
    val appsLoading: StateFlow<Boolean> = _appsLoading.asStateFlow()

    private val _permissions = MutableStateFlow<List<PermissionStatusItem>>(emptyList())
    val permissions: StateFlow<List<PermissionStatusItem>> = _permissions.asStateFlow()

    private val _capabilities = MutableStateFlow<List<CapabilityItem>>(emptyList())
    val capabilities: StateFlow<List<CapabilityItem>> = _capabilities.asStateFlow()

    private val _usageSummary = MutableStateFlow(UsageSummary("近 7 天", 0L, emptyList()))
    val usageSummary: StateFlow<UsageSummary> = _usageSummary.asStateFlow()

    private val _currentPath = MutableStateFlow(Environment.getExternalStorageDirectory().absolutePath)
    val currentPath: StateFlow<String> = _currentPath.asStateFlow()

    private val _fileItems = MutableStateFlow<List<FileItem>>(emptyList())
    val fileItems: StateFlow<List<FileItem>> = _fileItems.asStateFlow()

    private val _mediaFiles = MutableStateFlow<List<FileItem>>(emptyList())
    val mediaFiles: StateFlow<List<FileItem>> = _mediaFiles.asStateFlow()

    private val _aiMessages = MutableStateFlow<List<AiChatMessage>>(
        listOf(
            AiChatMessage(
                id = "welcome",
                role = "assistant",
                content = "你好，我是 OmniQuest 空间智能助手。你可以用自然语言让我分析帧率卡顿、推荐游戏画质配置、启动应用、查找文件或生成 ADB 命令。高风险操作前我都会向你确认。"
            )
        )
    )
    val aiMessages: StateFlow<List<AiChatMessage>> = _aiMessages.asStateFlow()

    private val _aiBusy = MutableStateFlow(false)
    val aiBusy: StateFlow<Boolean> = _aiBusy.asStateFlow()

    private val _toastBanner = MutableStateFlow<String?>(null)
    val toastBanner: StateFlow<String?> = _toastBanner.asStateFlow()

    private val _lastApplyResult = MutableStateFlow<ProfileApplyResult?>(null)
    val lastApplyResult: StateFlow<ProfileApplyResult?> = _lastApplyResult.asStateFlow()

    val isCasting: StateFlow<Boolean> = container.castActive.asStateFlow()

    init {
        viewModelScope.launch {
            container.castError.collect { message ->
                if (message != null) {
                    showNotice(message)
                    container.castError.value = null
                }
            }
        }
    }

    init {
        startForegroundPolling()
        // Each tool window owns a ViewModel. Only load datasets its UI observes.
        onFirstSubscriber(_apps) { if (_apps.value.isEmpty() && !_appsLoading.value) refreshApps() }
        onFirstSubscriber(_fileItems) { loadDirectory(_currentPath.value) }
        onFirstSubscriber(_mediaFiles) { refreshMediaLibrary() }
        onFirstSubscriber(_usageSummary) { loadUsageStats(7, "近 7 天") }
        startDaemonIfEnabled()
    }

    private fun onFirstSubscriber(flow: MutableStateFlow<*>, load: () -> Unit) {
        viewModelScope.launch {
            flow.subscriptionCount.first { it > 0 }
            load()
        }
    }

    private fun startForegroundPolling() {
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                container.shizuku.activating.first { !it }
                runCatching { container.refreshTelemetryOnce() }
                delay(settings.value.telemetryIntervalMs.coerceIn(1200L, 5000L))
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            combine(_permissions.subscriptionCount, _capabilities.subscriptionCount) { p, c ->
                p + c > 0
            }.distinctUntilChanged().collectLatest { visible ->
                if (visible) while (isActive) {
                    refreshPermissionsAndCapabilities()
                    delay(settings.value.telemetryIntervalMs.coerceIn(1200L, 5000L))
                }
            }
        }
    }

    fun startDaemonIfEnabled() {
        val ctx = getApplication<Application>()
        val svc = Intent(ctx, OmniDaemonService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svc)
            else ctx.startService(svc)
        }
    }

    fun showNotice(msg: String) {
        _toastBanner.value = msg
        viewModelScope.launch {
            delay(3600L)
            if (_toastBanner.value == msg) _toastBanner.value = null
        }
    }

    fun dismissNotice() {
        _toastBanner.value = null
    }

    fun refreshPermissionsAndCapabilities() {
        _permissions.value = container.capabilityService.getPermissionChecklist()
        _capabilities.value = container.capabilityService.buildCapabilityMatrix()
    }

    fun openPermission(key: String) {
        viewModelScope.launch {
            val granted = container.capabilityService.autoGrantPermission(key) {
                container.shizuku.runShell(it)
            }
            if (granted) {
                refreshPermissionsAndCapabilities()
                if (key == "usage_stats") loadUsageStats(7, "近 7 天")
                showNotice("已自动授予「${container.capabilityService.permissionTitle(key)}」")
            } else {
                container.capabilityService.openPermissionIntent(key)
            }
        }
    }

    // --- ADB ---
    fun connectAdb(host: String = settings.value.adbHost, port: Int = settings.value.adbPort) {
        viewModelScope.launch {
            val res = container.commandGateway.connect(host, port)
            if (res.isSuccess) {
                runCatching {
                    container.grantConnectionPermissions()
                }
            }
            refreshPermissionsAndCapabilities()
            showNotice(res.fold({ "本地 ADB 已连接 ($host:$port)" }, { "ADB 连接失败: ${it.message}" }))
        }
    }

    fun disconnectAdb() {
        viewModelScope.launch {
            container.commandGateway.disconnect()
            refreshPermissionsAndCapabilities()
            showNotice("已断开本地 ADB 连接")
        }
    }

    fun runAdbCommand(cmd: String, source: String = "MANUAL", onOutput: ((String) -> Unit)? = null) {
        viewModelScope.launch {
            val res = container.commandGateway.runShell(cmd, source)
            val text = res.getOrElse { "执行失败: ${it.message}" }
            onOutput?.invoke(text)
            if (res.isFailure) showNotice("命令失败: ${res.exceptionOrNull()?.message}")
        }
    }

    // --- Apps & Launcher ---
    fun refreshApps() {
        viewModelScope.launch {
            _appsLoading.value = true
            try {
                val metaList = container.database.appCustomMetaDao().observeAll().first()
                val metaMap = metaList.associateBy { it.packageName }
                _apps.value = container.appService.loadInstalledApps(metaMap)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showNotice("读取已安装应用失败")
            } finally {
                _appsLoading.value = false
            }
        }
    }

    fun launchApp(app: InstalledAppInfo) {
        viewModelScope.launch {
            // Auto-apply bound optimization profile & cold-restart VR/MR app so debug.oculus.* takes effect
            if (app.boundProfileId != null && container.commandGateway.isConnected) {
                val p = container.database.optimizationProfileDao().findById(app.boundProfileId!!)?.toModel()
                if (p != null) {
                    val result = container.commandGateway.applyOptimizationProfile(p, staticInfo.questModel)
                    _lastApplyResult.value = result
                    if (!result.success) {
                        showNotice(result.error ?: "性能配置未通过回读校验")
                    } else if (app.displayType != com.omniquest.core.model.AppDisplayType.FLAT_2D) {
                        // VR/MR games only read debug.oculus.* during cold startup
                        container.commandGateway.runShell("am force-stop ${app.packageName}", "OPTIMIZER")
                        kotlinx.coroutines.delay(250)
                    }
                }
            }
            val res = container.appService.launchApp(app.packageName)
            if (res.isFailure) {
                showNotice("启动失败: ${res.exceptionOrNull()?.message}")
                return@launch
            }
            val dao = container.database.appCustomMetaDao()
            dao.recordLaunch(app.packageName, System.currentTimeMillis())
            refreshApps()
        }
    }

    fun toggleAppFavorite(app: InstalledAppInfo) {
        viewModelScope.launch {
            val prev = container.database.appCustomMetaDao().find(app.packageName) ?: AppCustomMetaEntity(app.packageName)
            container.database.appCustomMetaDao().upsert(prev.copy(isFavorite = !app.isFavorite))
            refreshApps()
        }
    }

    fun toggleAppDock(app: InstalledAppInfo) {
        viewModelScope.launch {
            val prev = container.database.appCustomMetaDao().find(app.packageName) ?: AppCustomMetaEntity(app.packageName)
            container.database.appCustomMetaDao().upsert(prev.copy(inDock = !app.inDock))
            refreshApps()
        }
    }

    fun updateAppCustomMeta(pkg: String, customLabel: String?, group: String, boundProfileId: String?) {
        viewModelScope.launch {
            val prev = container.database.appCustomMetaDao().find(pkg) ?: AppCustomMetaEntity(pkg)
            container.database.appCustomMetaDao().upsert(
                prev.copy(customLabel = customLabel?.takeIf { it.isNotBlank() }, groupName = group, boundProfileId = boundProfileId)
            )
            refreshApps()
            showNotice("应用元数据与优化绑定已保存")
        }
    }

    fun forceStopApp(pkg: String) {
        viewModelScope.launch {
            val res = container.commandGateway.forceStopPackage(pkg)
            showNotice(res.fold({ "已强制停止 $pkg" }, { "需要 ADB 授权: ${it.message}" }))
        }
    }

    fun uninstallApp(pkg: String) {
        viewModelScope.launch {
            if (container.commandGateway.isConnected) {
                val res = container.commandGateway.uninstallPackage(pkg)
                showNotice(res.fold({ "卸载结果: ${it.trim()}" }, { "卸载失败: ${it.message}" }))
                refreshApps()
            } else {
                container.appService.requestUninstallViaSystem(pkg)
            }
        }
    }

    fun extractApk(app: InstalledAppInfo) {
        viewModelScope.launch {
            val res = container.appService.extractApk(app)
            showNotice(res.fold({ "APK 已提取至: ${it.absolutePath}" }, { "提取失败: ${it.message}" }))
        }
    }

    fun installPackage(path: String, allowDowngrade: Boolean = false, deleteAfter: Boolean = false) {
        viewModelScope.launch {
            val result = container.appService.enqueueInstall(
                filePath = path,
                silentViaAdb = container.commandGateway.isConnected,
                allowDowngrade = allowDowngrade,
                deleteAfterInstall = deleteAfter
            )
            showNotice("${result.fileName}: ${result.message}")
            refreshApps()
        }
    }

    // --- Optimizer ---
    fun applyProfile(profile: OptimizationProfile) {
        viewModelScope.launch {
            val res = container.commandGateway.applyOptimizationProfile(profile, staticInfo.questModel)
            _lastApplyResult.value = res
            val targetPkg = profile.packageName?.takeIf { it.isNotBlank() }
            if (res.success && targetPkg != null) {
                container.commandGateway.runShell("am force-stop $targetPkg", "OPTIMIZER")
                kotlinx.coroutines.delay(250)
                container.appService.launchApp(targetPkg)
                showNotice("已应用「${profile.name}」并冷启动目标游戏")
            } else {
                showNotice(
                    if (res.success) "已写入「${profile.name}」并校验通过（需冷启动 VR 游戏生效）"
                    else "应用失败: ${res.error}"
                )
            }
        }
    }

    fun resetOptimization() {
        viewModelScope.launch {
            val res = container.commandGateway.resetOptimizationProps()
            showNotice(res.fold({ "已一键恢复系统默认画质与性能参数" }, { "恢复失败: ${it.message}" }))
        }
    }

    fun saveProfile(profile: OptimizationProfile) {
        viewModelScope.launch {
            container.database.optimizationProfileDao().upsert(profile.toEntity())
            showNotice("已保存优化方案「${profile.name}」")
        }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch {
            container.database.optimizationProfileDao().deleteById(id)
            showNotice("已删除优化配置")
        }
    }

    // --- Monitor & Usage ---
    fun loadUsageStats(days: Int, label: String) {
        viewModelScope.launch {
            _usageSummary.value = container.appService.queryUsageSummary(days, label)
        }
    }

    fun updateOverlayConfig(cfg: PerformanceOverlayConfig) {
        viewModelScope.launch {
            container.settingsRepository.updateOverlayConfig(cfg)
        }
    }

    fun setPerformanceHudVisible(visible: Boolean) {
        val context = getApplication<Application>()
        if (visible && !com.omniquest.app.nav.QuestNavState.isXrHeadset() &&
            !container.capabilityService.hasOverlayPermission()
        ) {
            showNotice("请先授予“显示在其他应用上层”权限")
            openPermission("overlay")
            return
        }
        val action = if (visible) SpatialOverlayService.ACTION_SHOW_HUD else SpatialOverlayService.ACTION_HIDE_HUD
        runCatching { SpatialOverlayService.request(context, action) }
            .onFailure { showNotice("无法切换性能监控 HUD") }
    }

    // --- Files, Downloads, Backup ---
    fun loadDirectory(path: String, showHidden: Boolean = false) {
        viewModelScope.launch {
            _currentPath.value = path
            _fileItems.value = container.fileBackupService.listDirectory(path, showHidden)
        }
    }

    fun deleteFileItem(item: FileItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching { File(item.path).deleteRecursively() }.getOrDefault(false)
            if (!ok && container.commandGateway.isConnected) {
                container.commandGateway.runShell("rm -rf '${item.path.replace("'", "")}'", "FILES")
            }
            loadDirectory(_currentPath.value)
            showNotice("已删除 ${item.name}")
        }
    }

    fun createFolder(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = File(_currentPath.value, name)
            dir.mkdirs()
            loadDirectory(_currentPath.value)
        }
    }

    fun enqueueDownload(url: String, autoExtract: Boolean, autoInstall: Boolean, expectedSha256: String? = null) {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OmniQuest")
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { container.downloadService.enqueue(url, dir, autoExtract = autoExtract, autoInstall = autoInstall, expectedSha256 = expectedSha256) }
            }
            showNotice(result.fold({ "已加入下载队列" }, { "无法加入下载队列：${it.message}" }))
        }
    }

    fun restoreBackupPackage(record: BackupRecord) {
        viewModelScope.launch {
            val archive = try {
                container.fileBackupService.verifiedBackupArchive(record)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showNotice("无法恢复备份：${e.message}")
                return@launch
            }
            installPackage(archive.absolutePath)
        }
    }

    fun backupApp(app: InstalledAppInfo) {
        viewModelScope.launch {
            showNotice("正在备份 ${app.effectiveLabel}…")
            val res = container.fileBackupService.backupApp(app)
            showNotice(res.fold({ "备份完成 (${it.totalSizeBytes / 1024} KB)，已如实标注沙盒限制" }, { "备份失败: ${it.message}" }))
        }
    }

    fun saveNetworkBookmark(b: NetworkStorageBookmark) {
        viewModelScope.launch {
            container.database.networkBookmarkDao().upsert(
                NetworkBookmarkEntity(b.id, b.name, b.protocol.name, b.host, b.port, b.shareOrPath, b.username, b.password)
            )
            showNotice("已保存网络存储书签 ${b.name}")
        }
    }

    // --- Media & Capture ---
    fun applyCaptureConfig(cfg: CaptureConfig) {
        viewModelScope.launch {
            container.settingsRepository.updateCaptureConfig(cfg)
            val res = container.commandGateway.applyCaptureConfig(cfg)
            showNotice(res.fold({ "录屏参数已生效 (${cfg.width}×${cfg.height} · ${cfg.bitrateMbps}Mbps)" }, { "已保存设置，生效需连接 ADB: ${it.message}" }))
        }
    }

    fun resetCaptureConfig() {
        viewModelScope.launch {
            val def = CaptureConfig()
            container.settingsRepository.updateCaptureConfig(def)
            container.commandGateway.resetCaptureConfig()
            showNotice("已恢复系统默认录屏配置")
        }
    }

    fun takeScreenshot(delaySec: Int = 0) {
        viewModelScope.launch {
            if (delaySec > 0) {
                showNotice("${delaySec} 秒后自动截图…")
                delay(delaySec * 1000L)
            }
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "OmniQuest")
            dir.mkdirs()
            val out = File(dir, "Shot_${System.currentTimeMillis()}.png")
            val res = container.commandGateway.takeScreenshot(out.absolutePath)
            refreshMediaLibrary()
            showNotice(res.fold({ "截图已保存: ${out.name}" }, { "截图需要 ADB 授权: ${it.message}" }))
        }
    }

    fun refreshMediaLibrary() {
        viewModelScope.launch(Dispatchers.IO) {
            val dirs = listOf(
                File(Environment.getExternalStorageDirectory(), "Oculus/Screenshots"),
                File(Environment.getExternalStorageDirectory(), "Oculus/VideoShots"),
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "OmniQuest")
            )
            val all = dirs.flatMap { d ->
                d.listFiles()?.filter { it.isFile }?.map {
                    FileItem(it.name, it.absolutePath, false, it.length(), it.lastModified())
                }.orEmpty()
            }.sortedByDescending { it.lastModifiedMs }
            _mediaFiles.value = all
        }
    }



    // --- Companion Server ---
    fun toggleCompanionServer() {
        viewModelScope.launch {
            val server = container.companionServer
            val s = settings.value
            if (server.isRunning.value) {
                kotlinx.coroutines.withContext(Dispatchers.IO) { server.stop() }
                showNotice("已关闭跨设备互联服务")
            } else {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    server.start(s.remoteServerPort, s.remotePinCode)
                }
                showNotice(result.fold(
                    { "跨设备服务已启动：https://${telemetry.value.ipAddress}:${server.port}" },
                    { "启动失败: ${it.message}" }
                ))
            }
        }
    }

    fun revokeRemoteDevice(token: String) {
        container.companionServer.revokeDevice(token)
        showNotice("已断开并撤销该远程设备授权")
    }

    // --- Automation ---
    fun saveAutomationRule(rule: AutomationRule) {
        viewModelScope.launch {
            container.database.automationRuleDao().upsert(
                AutomationRuleEntity(
                    id = rule.id,
                    name = rule.name,
                    enabled = rule.enabled,
                    triggerType = rule.triggerType.name,
                    triggerParam = rule.triggerParam,
                    conditionExpr = rule.conditionExpr,
                    actionsJson = json.encodeToString(rule.actions),
                    lastRunMs = rule.lastRunMs,
                    lastRunResult = rule.lastRunResult
                )
            )
            showNotice("已保存自动化任务「${rule.name}」")
        }
    }

    fun runAutomationRuleNow(rule: AutomationRule) {
        viewModelScope.launch {
            val out = container.automationEngine.runRule(rule)
            showNotice("自动化执行完成：$out")
        }
    }

    fun deleteAutomationRule(id: String) {
        viewModelScope.launch {
            container.database.automationRuleDao().deleteById(id)
        }
    }

    // --- Spatial Widgets & Volume ---
    fun updateSpatialWidgets(list: List<SpatialWidgetConfig>) {
        viewModelScope.launch { container.settingsRepository.updateWidgets(list) }
    }

    fun setMediaVolumePercent(pct: Int) {
        val am = getApplication<Application>().getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * pct.coerceIn(0, 100) / 100), 0)
    }

    fun getMediaVolumePercent(): Int {
        val am = getApplication<Application>().getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    // --- AI ---
    fun sendAiMessage(text: String) {
        if (text.isBlank() || _aiBusy.value) return
        val userMsg = AiChatMessage(UUID.randomUUID().toString(), "user", text)
        _aiMessages.value = _aiMessages.value + userMsg
        viewModelScope.launch {
            _aiBusy.value = true
            val s = settings.value
            val reply = container.aiAssistantService.sendPrompt(
                userMessage = text,
                history = _aiMessages.value,
                baseUrl = s.aiBaseUrl,
                model = s.aiModel,
                apiKey = s.aiApiKey
            )
            _aiMessages.value = _aiMessages.value + reply
            _aiBusy.value = false
        }
    }

    fun approveAiTool(confirm: AiPendingConfirmation) {
        viewModelScope.launch {
            val result = container.aiAssistantService.executeApprovedTool(confirm.toolName, confirm.argumentsJson)
            _aiMessages.value = _aiMessages.value.map {
                if (it.pendingConfirmation?.id == confirm.id) it.copy(pendingConfirmation = null) else it
            } + AiChatMessage(UUID.randomUUID().toString(), "assistant", "已确认执行 `${confirm.toolName}`：\n$result")
        }
    }

    fun rejectAiTool(confirm: AiPendingConfirmation) {
        _aiMessages.value = _aiMessages.value.map {
            if (it.pendingConfirmation?.id == confirm.id) it.copy(pendingConfirmation = null) else it
        } + AiChatMessage(UUID.randomUUID().toString(), "assistant", "已取消执行 `${confirm.toolName}`。")
    }

    // --- Key Mapper ---
    internal val keyMapperConfig = container.keyMapper.config
    internal val keyMapperRuntime = container.keyMapper.runtimeState
    internal val keyMapperLogs = container.keyMapper.eventLogs
    internal val keyMapperDetectedKeys = container.keyMapper.detectedKeys
    internal val keyMapperDryRunTraces = container.keyMapper.dryRunTraces
    internal val keyMapperConflicts = container.keyMapper.conflicts
    internal val keyMapperActiveMenu = container.keyMapper.activeActionMenu
    internal val keyMapperMacroProgress = container.keyMapper.macroRunProgress

    fun refreshKeyMapperStatus() {
        container.keyMapper.refreshServiceState()
        container.keyMapper.refreshInputDevices()
    }

    fun setKeyMapperEnabled(enabled: Boolean) {
        container.keyMapper.setMasterEnabled(enabled)
        showNotice(if (enabled) "已开启按键映射" else "已关闭按键映射")
    }

    fun setKeyMapperPaused(paused: Boolean) {
        container.keyMapper.setPaused(paused)
        showNotice(if (paused) "已临时暂停全部按键映射" else "已恢复按键映射")
    }

    fun enableKeyMapperServiceViaShizuku() {
        viewModelScope.launch {
            val res = container.keyMapper.enableAccessibilityViaPrivilegedBridge(silent = false)
            showNotice(res.getOrElse { it.message ?: "授权失败" })
        }
    }

    fun disableKeyMapperServiceViaShizuku() {
        viewModelScope.launch {
            val res = container.keyMapper.disableAccessibilityViaPrivilegedBridge()
            showNotice(res.getOrElse { it.message ?: "停用失败" })
        }
    }

    fun openAccessibilitySettings() = container.keyMapper.openAccessibilitySettingsFallback()

    internal fun updateKeyMapperConfig(transform: (com.omniquest.app.keymapper.KeyMapperConfig) -> com.omniquest.app.keymapper.KeyMapperConfig) {
        container.keyMapper.updateConfig(transform)
    }

    internal fun saveKeyMappingRule(rule: com.omniquest.app.keymapper.KeyMappingRule) {
        container.keyMapper.upsertRule(rule)
        showNotice("已保存映射规则：${rule.displayTitle()}")
    }

    fun toggleKeyMappingRule(ruleId: String, enabled: Boolean) = container.keyMapper.toggleRule(ruleId, enabled)
    fun duplicateKeyMappingRule(ruleId: String) {
        container.keyMapper.duplicateRule(ruleId)
        showNotice("已复制映射规则")
    }
    fun deleteKeyMappingRule(ruleId: String) {
        container.keyMapper.deleteRule(ruleId)
        showNotice("已删除映射规则")
    }
    fun clearKeyMapperLogs() = container.keyMapper.clearLogs()

    // --- Settings ---
    fun updateSettings(transform: (AppSettingsState) -> AppSettingsState) {
        viewModelScope.launch {
            container.settingsRepository.updateSettings(transform)
            val latest = container.settingsRepository.settingsFlow.first()
            if (container.qgo.config.value.autoDetectEnabled != latest.autoApplyGameProfiles) {
                container.qgo.updateConfig { it.copy(autoDetectEnabled = latest.autoApplyGameProfiles) }
            }
        }
    }

    fun resetAllSettings() {
        viewModelScope.launch {
            container.settingsRepository.resetAllDefaults()
            showNotice("已恢复全部软件默认设置")
        }
    }
}
