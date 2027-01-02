package com.omniquest.app

import android.app.Application
import android.content.Context
import com.omniquest.app.nav.QuestNavState
import com.omniquest.core.adb.LocalAdbClient
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.database.OmniDatabase
import com.omniquest.core.database.OmniSeedData
import com.omniquest.core.database.SettingsRepository
import com.omniquest.core.model.DeviceStaticInfo
import com.omniquest.core.model.DeviceTelemetry
import com.omniquest.core.system.AiAssistantService
import com.omniquest.core.system.AppInventoryAndInstallerService
import com.omniquest.core.system.ArchiveService
import com.omniquest.core.system.AutomationEngine
import com.omniquest.core.system.CompanionRemoteServer
import com.omniquest.core.system.DeviceCapabilityAndPermissionService
import com.omniquest.core.system.DownloadManagerService
import com.omniquest.core.system.FileAndBackupService
import com.omniquest.core.system.RealTelemetryCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class OmniContainer(private val appContext: Context) {
    companion object {
        fun get(context: Context): OmniContainer =
            (context.applicationContext as OmniQuestApplication).container
    }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    val database: OmniDatabase = OmniDatabase.getInstance(appContext)
    val settingsRepository: SettingsRepository = SettingsRepository(appContext)
    val adbClient: LocalAdbClient = LocalAdbClient(File(appContext.filesDir, "adb_keys"))
    internal val shizuku = com.omniquest.app.shizuku.ShizukuController(appContext, adbClient)
    private val shellBackend: com.omniquest.core.adb.PrivilegedShellBackend =
        ShizukuBackedShellBackend(adbClient, shizuku, appScope)
    val commandGateway: QuestCommandGateway = QuestCommandGateway(shellBackend)
    internal val installerX = com.omniquest.app.installerx.InstallerXController(appContext, shizuku, commandGateway)
    internal val keyMapper = com.omniquest.app.keymapper.KeyMapperController(appContext, appScope, shizuku, commandGateway)
    internal val accessibilityManager = com.omniquest.app.accessibility.AccessibilityManagerController(
        context = appContext,
        scope = appScope,
        shizuku = shizuku,
        commandGateway = commandGateway
    )
    internal val omniGuard = com.omniquest.app.omniguard.OmniGuardController(
        context = appContext,
        scope = appScope,
        shizuku = shizuku,
        commandGateway = commandGateway
    )

    // AppVolumeController polls this state from its initializer.
    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    internal val appVolume = com.omniquest.app.appvolume.AppVolumeController(
        context = appContext,
        scope = appScope,
        shizuku = shizuku,
        commandGateway = commandGateway,
        foregroundPackageProvider = {
            _foregroundPackage.value.ifBlank { keyMapper.runtimeState.value.foregroundPackage }
        }
    )
    val capabilityService: DeviceCapabilityAndPermissionService =
        DeviceCapabilityAndPermissionService(appContext, commandGateway)
    val telemetryCollector: RealTelemetryCollector =
        RealTelemetryCollector(appContext, commandGateway)
    val archiveService: ArchiveService = ArchiveService()
    val appService: AppInventoryAndInstallerService =
        AppInventoryAndInstallerService(appContext, commandGateway, database, archiveService)
    val fileBackupService: FileAndBackupService =
        FileAndBackupService(appContext, commandGateway, database, archiveService, httpClient)
    val downloadService: DownloadManagerService =
        DownloadManagerService(httpClient, database, appService, archiveService)

    val staticInfo: DeviceStaticInfo = capabilityService.detectStaticInfo()

    internal val qgo = com.omniquest.app.qgo.QgoController(
        context = appContext,
        scope = appScope,
        commandGateway = commandGateway,
        httpClient = httpClient,
        questModel = staticInfo.questModel,
        appVolume = appVolume,
        keyMapper = keyMapper,
        telemetryProvider = { refreshTelemetryOnce() },
        windowProbe = {
            val query = com.omniquest.app.qgo.QgoForeground.QUERY
            if (shizuku.status.value.connected) shizuku.runShell(query).getOrNull()
            else commandGateway.runShell(query, "QGO_WINDOW", timeoutMs = 1500, localOnly = true).getOrNull()
        },
        omniGuardCleaner = { targetPkg -> omniGuard.enforceForLaunch(targetPkg) }
    )

    val phoneCast: com.omniquest.app.phonecast.PhoneCastController =
        com.omniquest.app.phonecast.PhoneCastController(appContext) { !shizuku.activating.value }

    val protocolHub by lazy {
        com.omniquest.app.phonecast.protocol.ProtocolHubManager(
            context = appContext,
            adapterFactories = listOf(
                { ctx -> com.omniquest.app.phonecast.protocol.adapters.OmniCarPlayAdapter(ctx) },
                { ctx -> com.omniquest.app.phonecast.protocol.adapters.OmniAndroidAutoAdapter(ctx) },
                { ctx -> com.omniquest.app.phonecast.protocol.adapters.OmniHiCarAdapter(ctx) },
                { ctx -> com.omniquest.app.phonecast.protocol.adapters.OmniCarLinkAdapter(ctx) },
                { ctx -> com.omniquest.app.phonecast.protocol.adapters.OmniCarLifeAdapter(ctx) }
            )
        )
    }

    private val _latestTelemetry = MutableStateFlow(DeviceTelemetry())
    val latestTelemetry: StateFlow<DeviceTelemetry> = _latestTelemetry.asStateFlow()

    fun publishForegroundPackage(packageName: String, fromAccessibility: Boolean = false) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return
        _foregroundPackage.value = pkg
        keyMapper.onForegroundPackageChanged(pkg)
        if (fromAccessibility) qgo.onForegroundPackageChanged(pkg)
        accessibilityManager.onForegroundPackageChanged(pkg)
        omniGuard.onForegroundPackageChanged(pkg)
    }

    val castActive = MutableStateFlow(false)
    val castError = MutableStateFlow<String?>(null)

    @Volatile
    var latestCastFrameJpeg: ByteArray? = null

    val companionServer: CompanionRemoteServer = CompanionRemoteServer(
        context = appContext,
        gateway = commandGateway,
        telemetryProvider = { _latestTelemetry.value },
        appLauncher = { appService.launchApp(it) },
        latestCastJpegProvider = { latestCastFrameJpeg }
    )

    val automationEngine: AutomationEngine = AutomationEngine(
        context = appContext,
        gateway = commandGateway,
        db = database,
        appService = appService,
        questModelProvider = { staticInfo.questModel }
    )

    val aiAssistantService: AiAssistantService = AiAssistantService(
        httpClient = httpClient,
        gateway = commandGateway,
        telemetryProvider = { _latestTelemetry.value },
        appLauncher = { appService.launchApp(it) }
    )

    // Loading rule packs and history reads storage and serializes the rule manifest.
    internal val cleaner by lazy {
        com.omniquest.app.cleaner.CleanerManager(
            context = appContext,
            scope = appScope,
            shizuku = shizuku,
            httpClient = httpClient,
            settingsRepository = settingsRepository,
            completedTransfers = {
                downloadService.tasks.value.filter { it.status == com.omniquest.core.model.DownloadStatus.COMPLETED }
                    .map { it.destinationPath }.toSet()
            },
            activePaths = {
                buildSet {
                    val live = omniGuard.dynamicSnapshot.value
                    (live.visiblePackages + live.activeCastOrRecordPackages + omniGuard.foregroundPackage.value)
                        .filter { it.isNotBlank() }.forEach { add("/sdcard/Android/data/$it") }
                    downloadService.tasks.value.filter { it.status.name in setOf("RUNNING","QUEUED","PAUSED") }
                        .forEach { add(it.destinationPath) }
                    appService.installQueue.value.filter { it.status.name !in setOf("FAILED","CANCELLED","SUCCEEDED") }
                        .forEach { add(it.sourcePath) }
                    if (com.omniquest.app.phonecast.hasActivePhoneTransfer() ||
                        installerX.backgroundJobs.value > 0 || installerX.sessions.value.isNotEmpty()) {
                        add("/sdcard/Download")
                    }
                }
            }
        )
    }

    private val telemetryLock = Mutex()
    private var lastCollectionMs: Long? = null

    init {
        appScope.launch {
            runCatching { settingsRepository.migrateAiKey() }
            OmniSeedData.seedIfEmpty(database, staticInfo.questModel)
            refreshTelemetryOnce()
        }
        // 不在进程启动时后台自动连本地 ADB，所有 ADB 授权与激活仅由用户手动触发
        // Keep scheduled maintenance initialized even for a service-only process.
        appScope.launch { cleaner }
        appScope.launch {
            shizuku.status.collect { status ->
                if (status.connected) {
                    runCatching {
                        grantConnectionPermissions()
                    }
                    phoneCast.ensureAutoConnect()
                }
                (appContext as? dev.izumi.appopsnext.AppOpsNextApplication)
                    ?.privilegedServiceClient?.syncEmbeddedBridgeState()
            }
        }
        appScope.launch {
            commandGateway.connectionState.collect { state ->
                if (state == com.omniquest.core.model.AdbConnectionState.CONNECTED) {
                    runCatching {
                        grantConnectionPermissions()
                    }
                }
                (appContext as? dev.izumi.appopsnext.AppOpsNextApplication)
                    ?.privilegedServiceClient?.syncEmbeddedBridgeState()
            }
        }
        dev.izumi.appopsnext.shizuku.EmbeddedShellBridgeHolder.bridge =
            object : dev.izumi.appopsnext.shizuku.EmbeddedShellBridge {
                override val isConnected: Boolean
                    get() = shellBackend.isConnected

                override suspend fun execute(command: String): Result<String> =
                    shellBackend.executeShell(command, 15_000)
            }
        (appContext as? dev.izumi.appopsnext.AppOpsNextApplication)
            ?.privilegedServiceClient?.syncEmbeddedBridgeState()
    }

    // Quest renders the HUD inside the app. Connecting ADB never needs an overlay.
    suspend fun grantConnectionPermissions() {
        if (com.omniquest.app.shizuku.OmniShizukuProvider.externalSession) return
        // Desktop activation grants only DUMP and WRITE_SECURE_SETTINGS through the authorized USB host.
        if (com.omniquest.app.shizuku.OmniShizukuProvider.desktopSession && shizuku.status.value.connected) return
        capabilityService.autoGrantAllSelfPermissions(
            includeOverlay = !com.omniquest.app.nav.QuestNavState.isXrHeadset()
        ) { shizuku.runShell(it) }
    }

    suspend fun refreshTelemetryOnce(forceFresh: Boolean = false): DeviceTelemetry = telemetryLock.withLock {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!forceFresh && lastCollectionMs?.let { now - it < 750 } == true) return@withLock _latestTelemetry.value
        val t = telemetryCollector.collect()
        lastCollectionMs = android.os.SystemClock.elapsedRealtime()
        _latestTelemetry.value = t
        t
    }
}

internal class ShizukuBackedShellBackend(
    private val adbClient: LocalAdbClient,
    private val shizuku: com.omniquest.app.shizuku.ShizukuController,
    scope: CoroutineScope
) : com.omniquest.core.adb.PrivilegedShellBackend {
    private val _state = MutableStateFlow(computeState())
    override val connectionState: StateFlow<com.omniquest.core.model.AdbConnectionState> = _state.asStateFlow()
    override val lastError: StateFlow<String?> = adbClient.lastError
    override val isConnected: Boolean
        get() = adbClient.isConnected || shizuku.status.value.connected

    init {
        scope.launch {
            adbClient.connectionState.collect { _state.value = computeState() }
        }
        scope.launch {
            shizuku.status.collect { _state.value = computeState() }
        }
    }

    private fun computeState(): com.omniquest.core.model.AdbConnectionState =
        if (adbClient.isConnected || shizuku.status.value.connected) {
            com.omniquest.core.model.AdbConnectionState.CONNECTED
        } else {
            adbClient.connectionState.value
        }

    override suspend fun connect(host: String, port: Int, timeoutMs: Int): Result<String> =
        adbClient.connect(host, port, timeoutMs)

    override suspend fun disconnect() = adbClient.disconnect()

    override suspend fun executeShell(command: String, timeoutMs: Int): Result<String> {
        if (adbClient.isConnected) {
            return adbClient.executeShell(command, timeoutMs)
        }
        if (shizuku.status.value.connected) {
            return shizuku.runShell(command)
        }
        return Result.failure(IllegalStateException("未连接内置 Shizuku 或本地 ADB"))
    }
}

class OmniQuestApplication : dev.izumi.appopsnext.AppOpsNextApplication() {
    lateinit var container: OmniContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            runCatching { org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("") }
        }
        container = OmniContainer(this)
        // 外部导航窗口的 XR 能力判定需要 Context（system feature 查询），
        // 它跑在另一个 Activity 里拿不到 ViewModel，只能从这里注入。
        QuestNavState.appContext = applicationContext
        val selectedIme = android.provider.Settings.Secure.getString(
            contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD
        )
        if (selectedIme?.substringBefore('/') == packageName) {
            container.appScope.launch { dev.questui.QuestInputMethodService.warmUpChineseInput(applicationContext) }
        }
        // 低优先级预热主屏幕应用目录与图标缓存，避免首次打开主屏幕时等待加载
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            com.omniquest.app.homescreen.HomeAppCatalog.start(applicationContext)
        }, 350L)
    }
}
