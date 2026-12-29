package com.omniquest.app.accessibility

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import com.omniquest.app.keymapper.OmniKeyMapperAccessibilityService
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 无障碍管理器核心控制器：
 * - 实时同步系统已安装/已启用无障碍服务列表（含已冻结锁定服务占位）
 * - 支持 WRITE_SECURE_SETTINGS 直写 + Shizuku/本地ADB Shell 兜底读写
 * - 支持加锁保活、解冻自动补回、dumpsys 崩溃检测与自动修复（关开重建 / 强杀重启）
 * - 支持局部关闭（按前台应用临时停用/离开恢复）与一键暂停/恢复
 */
internal class AccessibilityManagerController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway
) {
    private val store = AccessibilityStore(context)
    private val logStore = AccessibilityLogStore(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val writeMutex = Mutex()
    private val crashCheckMutex = Mutex()

    private val _config = MutableStateFlow(store.load())
    val config: StateFlow<AccessibilityManagerConfig> = _config.asStateFlow()

    private val _services = MutableStateFlow<List<AccessibilityServiceEntry>>(emptyList())
    val services: StateFlow<List<AccessibilityServiceEntry>> = _services.asStateFlow()

    private val _permissions = MutableStateFlow(AccessibilityPermissionSnapshot())
    val permissions: StateFlow<AccessibilityPermissionSnapshot> = _permissions.asStateFlow()

    private val _crashedServices = MutableStateFlow<Set<String>>(emptySet())
    val crashedServices: StateFlow<Set<String>> = _crashedServices.asStateFlow()

    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    private val _isCheckingCrash = MutableStateFlow(false)
    val isCheckingCrash: StateFlow<Boolean> = _isCheckingCrash.asStateFlow()

    val logs: StateFlow<List<AccessibilityLogItem>> = logStore.logs

    @Volatile
    private var lastKnownSettingValue: String = ""

    @Volatile
    private var isSelfWriting: Boolean = false

    @Volatile
    private var isFixingCrash: Boolean = false

    @Volatile
    private var lastFixStartMs: Long = 0L

    @Volatile
    private var lastDumpsysMs: Long = 0L

    @Volatile
    private var daemonRunning: Boolean = false

    private val lastFixTimeByService = ConcurrentHashMap<String, Long>()
    private val recentlyUnfrozenAt = ConcurrentHashMap<String, Long>()
    private val frozenSkipLogAt = ConcurrentHashMap<String, Long>()

    private val selfA11yComponentId: String =
        ComponentName(context, OmniKeyMapperAccessibilityService::class.java).flattenToString()

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            scope.launch(Dispatchers.IO) {
                handleSystemSettingChanged()
            }
        }
    }

    init {
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                true,
                settingsObserver
            )
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                false,
                settingsObserver
            )
        }
        scope.launch(Dispatchers.IO) {
            lastKnownSettingValue = readEnabledServicesRaw()
            refreshAll()
            syncDaemonLifecycle()
        }
        scope.launch(Dispatchers.IO) {
            shizuku.status.collect {
                refreshPermissionsOnly()
            }
        }
        scope.launch(Dispatchers.IO) {
            commandGateway.connectionState.collect {
                refreshPermissionsOnly()
            }
        }
    }

    fun markDaemonRunning(running: Boolean) {
        daemonRunning = running
        refreshPermissionsOnly()
    }

    fun hasWriteSecureSettings(): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun hasDumpPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED

    fun buildAdbGrantCommand(): String {
        val pkg = context.packageName
        return "adb shell \"pm grant $pkg android.permission.WRITE_SECURE_SETTINGS; pm grant $pkg android.permission.DUMP\""
    }

    fun refreshPermissionsOnly() {
        val writeSecure = hasWriteSecureSettings()
        val dump = hasDumpPermission()
        val shizukuOk = shizuku.status.value.connected
        val adbOk = commandGateway.isConnected
        val shellOk = shizukuOk || adbOk
        val shellLabel = when {
            shizukuOk && adbOk -> "Shizuku + 本地 ADB"
            shizukuOk -> "内置 Shizuku"
            adbOk -> "本地 ADB"
            else -> "未连接"
        }
        val enabledRaw = readEnabledServicesRaw()
        val enabledSet = ComponentIdHelper.parseColonList(enabledRaw)
        val masterEnabled = runCatching {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
        }.getOrDefault(false)

        _permissions.value = AccessibilityPermissionSnapshot(
            hasWriteSecureSettings = writeSecure,
            hasDumpPermission = dump,
            shellConnected = shellOk,
            shellBackendLabel = shellLabel,
            accessibilityMasterEnabled = masterEnabled,
            keyMapperServiceActive = enabledSet.any { ComponentIdHelper.matches(it, selfA11yComponentId) },
            daemonRunning = daemonRunning
        )
    }

    suspend fun refreshAll() = withContext(Dispatchers.IO) {
        refreshPermissionsOnly()
        val cfg = _config.value
        val enabledRaw = readEnabledServicesRaw()
        lastKnownSettingValue = enabledRaw
        val enabledSet = ComponentIdHelper.parseColonList(enabledRaw)
        val crashedSet = _crashedServices.value

        val pm = context.packageManager
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val installedList: List<AccessibilityServiceInfo> = runCatching {
            am?.installedAccessibilityServiceList.orEmpty()
        }.getOrDefault(emptyList())

        val seenIds = HashSet<String>()
        val entries = ArrayList<AccessibilityServiceEntry>(installedList.size + 4)

        for (info in installedList) {
            val normId = ComponentIdHelper.normalize(info.id)
            if (normId.isBlank() || !seenIds.add(normId)) continue
            val cn = ComponentName.unflattenFromString(normId) ?: continue
            val pkg = cn.packageName
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val appLabel = runCatching {
                appInfo?.loadLabel(pm)?.toString()
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
            val svcLabel = runCatching {
                info.resolveInfo?.loadLabel(pm)?.toString()
                    ?: pm.getServiceInfo(cn, PackageManager.MATCH_DEFAULT_ONLY).loadLabel(pm).toString()
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: cn.shortClassName.removePrefix(".")
            val desc = runCatching { info.loadDescription(pm)?.toString() }.getOrNull().orEmpty()
            val isEnabled = enabledSet.any { ComponentIdHelper.matches(it, normId) }
            val isLocked = cfg.lockedServices.any { ComponentIdHelper.matches(it, normId) }
            val isPinned = cfg.pinnedServices.any { ComponentIdHelper.matches(it, normId) }
            val isFav = cfg.favoriteServices.any { ComponentIdHelper.matches(it, normId) }
            val isCrashed = crashedSet.any { ComponentIdHelper.matches(it, normId) }
            val inLocalDisable = cfg.localDisableServices.any { ComponentIdHelper.matches(it, normId) }
            val localApps = cfg.localDisableAppRules[normId].orEmpty()
            val forceStopExcluded = cfg.forceStopExcludedServices.any { ComponentIdHelper.matches(it, normId) }

            entries.add(
                AccessibilityServiceEntry(
                    componentId = normId,
                    shortComponentId = ComponentIdHelper.shorten(normId),
                    packageName = pkg,
                    serviceClassName = cn.className,
                    appLabel = appLabel,
                    serviceLabel = svcLabel,
                    usesGestures = WindowCompatibility.usesGestures(info.capabilities),
                    description = desc,
                    isSystemApp = isSystem,
                    isEnabled = isEnabled,
                    isLocked = isLocked,
                    isPinned = isPinned,
                    isFavorite = isFav,
                    isFrozen = false,
                    isCrashed = isCrashed,
                    isSelfService = ComponentIdHelper.matches(normId, selfA11yComponentId),
                    inLocalDisable = inLocalDisable,
                    localDisableApps = localApps,
                    forceStopExcluded = forceStopExcluded
                )
            )
        }

        // 补回“锁定中但已被冻结/禁用”的服务，避免从列表中消失无法解锁
        for (lockedId in cfg.lockedServices) {
            val normId = ComponentIdHelper.normalize(lockedId)
            if (normId.isBlank() || normId in seenIds) continue
            val cn = ComponentName.unflattenFromString(normId) ?: continue
            val pkg = cn.packageName
            if (getPackageState(pkg) != PkgState.DISABLED) continue
            seenIds.add(normId)
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val appLabel = runCatching { appInfo?.loadLabel(pm)?.toString() }.getOrNull()?.ifBlank { pkg } ?: pkg
            entries.add(
                AccessibilityServiceEntry(
                    componentId = normId,
                    shortComponentId = ComponentIdHelper.shorten(normId),
                    packageName = pkg,
                    serviceClassName = cn.className,
                    appLabel = appLabel,
                    serviceLabel = cn.shortClassName.removePrefix("."),
                    description = "目标应用当前已冻结或被系统禁用，解冻后将自动恢复保活。",
                    isSystemApp = isSystem,
                    isEnabled = false,
                    isLocked = true,
                    isPinned = cfg.pinnedServices.any { ComponentIdHelper.matches(it, normId) },
                    isFavorite = cfg.favoriteServices.any { ComponentIdHelper.matches(it, normId) },
                    isFrozen = true,
                    isCrashed = false,
                    isSelfService = false,
                    inLocalDisable = cfg.localDisableServices.any { ComponentIdHelper.matches(it, normId) },
                    localDisableApps = cfg.localDisableAppRules[normId].orEmpty(),
                    forceStopExcluded = cfg.forceStopExcludedServices.any { ComponentIdHelper.matches(it, normId) }
                )
            )
        }

        // 排序：置顶 > 已启用/已锁定 > 本应用服务 > 名称字母序
        entries.sortWith(
            compareByDescending<AccessibilityServiceEntry> { it.isPinned }
                .thenByDescending { it.isEnabled || it.isLocked }
                .thenByDescending { it.isSelfService }
                .thenBy { it.appLabel.lowercase() }
                .thenBy { it.serviceLabel.lowercase() }
        )

        _services.value = entries
    }

    /**
     * 通过内置 Shizuku 或本地 ADB 一键授予 WRITE_SECURE_SETTINGS 与 DUMP 权限。
     */
    suspend fun grantPermissionsViaShell(): Result<String> = withContext(Dispatchers.IO) {
        val pkg = context.packageName
        val cmd = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS && pm grant $pkg android.permission.DUMP"
        val res = runPrivilegedShell(cmd)
        refreshPermissionsOnly()
        if (res.isSuccess && hasWriteSecureSettings()) {
            val dumpText = if (hasDumpPermission()) "WRITE_SECURE_SETTINGS + DUMP" else "WRITE_SECURE_SETTINGS"
            logStore.log("权限", "已通过特权通道授予 $dumpText 权限", AccessibilityLogLevel.SUCCESS)
            Result.success("已成功授予 $dumpText 权限")
        } else {
            val err = res.exceptionOrNull()?.message ?: "未能授予权限，请先连接 Shizuku 或本地 ADB"
            logStore.log("权限", "一键授权失败：$err", AccessibilityLogLevel.ERROR)
            Result.failure(IllegalStateException(err))
        }
    }

    /**
     * 直接开启或关闭某个无障碍服务。
     */
    private fun gestureIds(): Set<String> =
        context.getSystemService(AccessibilityManager::class.java).installedAccessibilityServiceList
            .filter { WindowCompatibility.usesGestures(it.capabilities) }
            .mapTo(mutableSetOf()) { ComponentIdHelper.normalize(it.id) }

    suspend fun setWindowCompatibility(enable: Boolean): Result<String> = withContext(Dispatchers.IO) {
        val result = writeMutex.withLock {
            val cfg = _config.value
            val active = ComponentIdHelper.parseColonList(readEnabledServicesRaw())
            val gestures = gestureIds()
            val restore = cfg.gestureSnapshot.filterTo(mutableSetOf()) {
                it in gestures && getPackageState(ComponentIdHelper.packageOf(it)) == PkgState.ENABLED
            }
            val plan = WindowCompatibility.plan(active, if (enable) cfg.gestureSnapshot else restore, gestures, enable)
            val paused = cfg.oneKeyPaused && active.isEmpty()
            val target = if (paused) active else plan.enabled
            val written = writeEnabledServices(ComponentIdHelper.joinColonList(target), target.isNotEmpty())
            if (written.isFailure) return@withLock Result.failure<String>(written.exceptionOrNull()!!)
            updateConfig { current ->
                current.copy(windowCompatibility = enable, gestureSnapshot = plan.suspended,
                    oneKeyPaused = paused, oneKeySnapshot = if (paused) (current.oneKeySnapshot + plan.enabled).distinct() else emptyList())
            }
            Result.success(if (enable) "窗口兼容模式已开启，已暂停 ${plan.suspended.size} 项手势服务" else "窗口兼容模式已关闭")
        }
        if (result.isSuccess) {
            syncDaemonLifecycle()
            refreshAll()
        }
        result
    }

    suspend fun setServiceEnabled(componentId: String, enable: Boolean): Result<String> = withContext(Dispatchers.IO) {
        val norm = ComponentIdHelper.normalize(componentId)
        if (norm.isBlank()) return@withContext Result.failure(IllegalArgumentException("无效服务标识"))
        val pkg = ComponentIdHelper.packageOf(norm)
        if (enable && getPackageState(pkg) == PkgState.DISABLED) {
            return@withContext Result.failure(IllegalStateException("应用已冻结，请先解冻后再开启"))
        }

        val cfg = _config.value
        val isLocked = cfg.lockedServices.any { ComponentIdHelper.matches(it, norm) }
        if (!enable && isLocked && !cfg.manualCloseKeepAlive) {
            // 手动关闭已锁定服务时自动解除锁定，避免保活立即重新拉起（对齐原项目体验）
            updateConfig {
                it.copy(lockedServices = it.lockedServices.filterNot { id -> ComponentIdHelper.matches(id, norm) }.toSet())
            }
            logStore.log("服务", "手动关闭已锁定服务，自动解锁：$norm")
        }

        val writeRes = writeMutex.withLock {
            if (enable && _config.value.windowCompatibility && norm in gestureIds()) {
                return@withContext Result.failure(IllegalStateException("此服务可能影响窗口按钮，请先关闭窗口兼容模式"))
            }
            val current = ComponentIdHelper.parseColonList(readEnabledServicesRaw())
            if (enable) {
                current.add(norm)
            } else {
                current.removeAll { ComponentIdHelper.matches(it, norm) }
            }
            writeEnabledServices(ComponentIdHelper.joinColonList(current), ensureMasterEnabled = enable)
        }

        if (writeRes.isSuccess) {
            if (enable && _config.value.oneKeyPaused) {
                updateConfig { it.copy(oneKeyPaused = false, oneKeySnapshot = emptyList()) }
                syncDaemonLifecycle()
            }
            if (!enable) {
                _crashedServices.value = _crashedServices.value.filterNot { ComponentIdHelper.matches(it, norm) }.toSet()
            }
            val label = resolveAppLabel(pkg)
            logStore.log(
                "服务",
                "${if (enable) "开启" else "关闭"}服务：$label ($norm)",
                AccessibilityLogLevel.SUCCESS
            )
            refreshAll()
            Result.success(if (enable) "已开启 $label" else "已关闭 $label")
        } else {
            val err = writeRes.exceptionOrNull()?.message ?: "写入系统无障碍配置失败"
            logStore.log("服务", "切换服务失败 ($norm)：$err", AccessibilityLogLevel.ERROR)
            Result.failure(IllegalStateException(err))
        }
    }

    /**
     * 加锁或解锁保活。
     */
    suspend fun setServiceLocked(componentId: String, locked: Boolean): Result<String> = withContext(Dispatchers.IO) {
        val norm = ComponentIdHelper.normalize(componentId)
        if (norm.isBlank()) return@withContext Result.failure(IllegalArgumentException("无效服务标识"))
        val label = resolveAppLabel(ComponentIdHelper.packageOf(norm))

        updateConfig { cfg ->
            val next = cfg.lockedServices.filterNot { ComponentIdHelper.matches(it, norm) }.toMutableSet()
            if (locked) next.add(norm)
            cfg.copy(lockedServices = next)
        }

        if (locked && _config.value.windowCompatibility && norm in gestureIds()) {
            syncDaemonLifecycle()
            refreshAll()
            return@withContext Result.success("已保留锁定，窗口兼容模式下暂停手势服务")
        }
        // 加锁时如果服务未开启且应用未冻结，顺带自动开启
        if (locked && getPackageState(ComponentIdHelper.packageOf(norm)) == PkgState.ENABLED) {
            val enabledSet = ComponentIdHelper.parseColonList(readEnabledServicesRaw())
            if (enabledSet.none { ComponentIdHelper.matches(it, norm) }) {
                setServiceEnabled(norm, true)
            }
        }

        logStore.log("保活", "${if (locked) "已加锁保活" else "已取消锁定"}：$label ($norm)", AccessibilityLogLevel.INFO)
        syncDaemonLifecycle()
        refreshAll()
        Result.success(if (locked) "已锁定保活 $label" else "已取消锁定 $label")
    }

    fun togglePinned(componentId: String) {
        val norm = ComponentIdHelper.normalize(componentId)
        if (norm.isBlank()) return
        updateConfig { cfg ->
            val exists = cfg.pinnedServices.any { ComponentIdHelper.matches(it, norm) }
            val next = cfg.pinnedServices.filterNot { ComponentIdHelper.matches(it, norm) }.toMutableSet()
            if (!exists) next.add(norm)
            cfg.copy(pinnedServices = next)
        }
        scope.launch(Dispatchers.IO) { refreshAll() }
    }

    fun toggleFavorite(componentId: String) {
        val norm = ComponentIdHelper.normalize(componentId)
        if (norm.isBlank()) return
        updateConfig { cfg ->
            val exists = cfg.favoriteServices.any { ComponentIdHelper.matches(it, norm) }
            val next = cfg.favoriteServices.filterNot { ComponentIdHelper.matches(it, norm) }.toMutableSet()
            if (!exists) next.add(norm)
            cfg.copy(favoriteServices = next)
        }
        scope.launch(Dispatchers.IO) { refreshAll() }
    }

    fun toggleForceStopExcluded(componentId: String) {
        val norm = ComponentIdHelper.normalize(componentId)
        if (norm.isBlank()) return
        updateConfig { cfg ->
            val exists = cfg.forceStopExcludedServices.any { ComponentIdHelper.matches(it, norm) }
            val next = cfg.forceStopExcludedServices.filterNot { ComponentIdHelper.matches(it, norm) }.toMutableSet()
            if (!exists) next.add(norm)
            cfg.copy(forceStopExcludedServices = next)
        }
        scope.launch(Dispatchers.IO) { refreshAll() }
    }

    fun setLocalDisableService(componentId: String, included: Boolean) {
        val norm = ComponentIdHelper.normalize(componentId)
        if (norm.isBlank()) return
        updateConfig { cfg ->
            val next = cfg.localDisableServices.filterNot { ComponentIdHelper.matches(it, norm) }.toMutableSet()
            if (included) next.add(norm)
            cfg.copy(localDisableServices = next)
        }
        syncDaemonLifecycle()
        scope.launch(Dispatchers.IO) { refreshAll() }
    }

    fun setLocalDisableAppsForService(componentId: String, packages: Set<String>) {
        val norm = ComponentIdHelper.normalize(componentId)
        if (norm.isBlank()) return
        updateConfig { cfg ->
            val nextMap = cfg.localDisableAppRules.toMutableMap()
            if (packages.isEmpty()) {
                nextMap.remove(norm)
            } else {
                nextMap[norm] = packages.filter { it.isNotBlank() }.toSet()
            }
            val nextServices = cfg.localDisableServices.toMutableSet()
            if (packages.isNotEmpty()) nextServices.add(norm)
            cfg.copy(localDisableServices = nextServices, localDisableAppRules = nextMap)
        }
        syncDaemonLifecycle()
        scope.launch(Dispatchers.IO) {
            reconcileKeepAlive(source = "规则更新", isWhitelistSwitch = true)
            refreshAll()
        }
    }

    fun updateSettings(transform: (AccessibilityManagerConfig) -> AccessibilityManagerConfig) {
        updateConfig(transform)
        syncDaemonLifecycle()
        scope.launch(Dispatchers.IO) { refreshAll() }
    }

    /**
     * 一键暂停 / 恢复全部已启用的无障碍服务。
     */
    suspend fun toggleOneKeyPause(): Result<String> = withContext(Dispatchers.IO) {
        val result = writeMutex.withLock {
            val cfg = _config.value
            val active = ComponentIdHelper.parseColonList(readEnabledServicesRaw())
            val pause = active.isNotEmpty()
            if (!pause && !cfg.oneKeyPaused) return@withLock Result.failure<String>(IllegalStateException("当前没有正在运行的无障碍服务"))
            val requested = if (pause) emptySet() else cfg.oneKeySnapshot.filterTo(mutableSetOf()) {
                getPackageState(ComponentIdHelper.packageOf(it)) == PkgState.ENABLED
            }
            val plan = WindowCompatibility.plan(requested, cfg.gestureSnapshot,
                if (cfg.windowCompatibility) gestureIds() else emptySet(), true)
            val write = writeEnabledServices(ComponentIdHelper.joinColonList(plan.enabled), plan.enabled.isNotEmpty())
            if (write.isFailure) return@withLock Result.failure<String>(write.exceptionOrNull()!!)
            updateConfig { it.copy(oneKeyPaused = pause, oneKeySnapshot = active.toList(), gestureSnapshot = plan.suspended) }
            Result.success(if (pause) "已暂停 ${active.size} 个服务" else "已恢复 ${plan.enabled.size} 个服务")
        }
        result.onSuccess {
            logStore.log("一键暂停", it, AccessibilityLogLevel.SUCCESS)
            syncDaemonLifecycle()
            refreshAll()
        }
        result
    }

    /**
     * 前台应用变化回调（由 OmniKeyMapperAccessibilityService 或 OmniDaemonService 推送）。
     */
    fun onForegroundPackageChanged(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isBlank() || pkg == "com.android.systemui" || pkg == "com.miui.systemui") return
        if (_foregroundPackage.value == pkg) return
        _foregroundPackage.value = pkg

        val cfg = _config.value
        if (cfg.oneKeyPaused || !cfg.localDisableGlobalEnabled || cfg.localDisableServices.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            reconcileKeepAlive(source = "前台切换($pkg)", isWhitelistSwitch = true)
        }
    }

    /**
     * 解锁 / 亮屏事件触发保活对账与崩溃检测。
     */
    fun onDeviceUnlocked(source: String = "解锁广播") {
        scope.launch(Dispatchers.IO) {
            reconcileKeepAlive(source = source, isWhitelistSwitch = false)
            val cfg = _config.value
            if (cfg.crashCheckEnabled && cfg.unlockCrashCheck) {
                val now = System.currentTimeMillis()
                if (now - lastDumpsysMs >= 15_000L) {
                    checkAndRepairCrashedServices(source = source, forceRepairAll = false)
                }
            }
        }
    }

    /**
     * 应用包状态变化（冻结 / 解冻 / 卸载）。
     */
    fun onPackageStateChanged(action: String, packageName: String) {
        if (packageName.isBlank()) return
        val cfg = _config.value
        val managed = cfg.lockedServices.any { ComponentIdHelper.packageOf(it) == packageName } ||
            (cfg.localDisableGlobalEnabled && cfg.localDisableServices.any { ComponentIdHelper.packageOf(it) == packageName })
        if (!managed) return

        val state = getPackageState(packageName)
        val stateLabel = when (state) {
            PkgState.DISABLED -> "冻结/禁用"
            PkgState.UNINSTALLED -> "未安装"
            PkgState.ENABLED -> "正常"
        }
        logStore.log("包状态", "$action pkg=$packageName state=$stateLabel")

        if (action == Intent.ACTION_PACKAGE_CHANGED && state == PkgState.ENABLED) {
            recentlyUnfrozenAt[packageName] = System.currentTimeMillis()
            logStore.log("包状态", "检测到已锁定应用解冻：$packageName，准备补回无障碍服务", AccessibilityLogLevel.SUCCESS)
            scope.launch(Dispatchers.IO) {
                delay(1200L)
                reconcileKeepAlive(source = "解冻恢复($packageName)", isWhitelistSwitch = false)
                refreshAll()
            }
        } else {
            scope.launch(Dispatchers.IO) { refreshAll() }
        }
    }

    /**
     * 手动或定时触发崩溃检测与自动修复。
     */
    suspend fun checkAndRepairCrashedServices(
        source: String,
        forceRepairAll: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        if (_config.value.oneKeyPaused) {
            return@withContext Result.success("当前处于一键暂停状态，跳过检测")
        }
        crashCheckMutex.withLock {
            _isCheckingCrash.value = true
            try {
                lastDumpsysMs = System.currentTimeMillis()
                val dumpOutput = runDumpsysAccessibility()
                    .getOrElse { err ->
                        logStore.log("崩溃检测", "触发来源：$source，无法执行 dumpsys：${err.message}", AccessibilityLogLevel.WARN)
                        return@withContext Result.failure(err)
                    }

                val crashedLine = CRASHED_LINE_REGEX.find(dumpOutput)?.value?.trim()
                    ?: "Crashed services: (未找到此行)"
                val parsedCrashed = BRACE_ITEM_REGEX.findAll(crashedLine)
                    .map { ComponentIdHelper.normalize(it.groupValues[1]) }
                    .filter { it.isNotBlank() && it.contains('/') }
                    .toSet()

                _crashedServices.value = parsedCrashed
                logStore.log(
                    "崩溃检测",
                    "来源：$source · 发现 ${parsedCrashed.size} 个崩溃服务${if (parsedCrashed.isNotEmpty()) "：${parsedCrashed.joinToString(", ")}" else ""}",
                    if (parsedCrashed.isEmpty()) AccessibilityLogLevel.INFO else AccessibilityLogLevel.WARN
                )

                if (parsedCrashed.isEmpty()) {
                    refreshAll()
                    return@withContext Result.success("未检测到崩溃的无障碍服务")
                }

                val cfg = _config.value
                val tracked = LinkedHashSet<String>().apply {
                    addAll(cfg.lockedServices)
                    if (cfg.localDisableGlobalEnabled) addAll(cfg.localDisableServices)
                }

                val blocked = if (cfg.windowCompatibility) gestureIds() else emptySet()
                val toRepair = (parsedCrashed - blocked).filter { crashedId ->
                    forceRepairAll || tracked.any { ComponentIdHelper.matches(it, crashedId) }
                }

                if (toRepair.isEmpty()) {
                    refreshAll()
                    return@withContext Result.success("检测到 ${parsedCrashed.size} 个未加锁服务崩溃，未自动修复")
                }

                var repairedCount = 0
                for (svcId in toRepair) {
                    if (repairSingleCrashedService(svcId, retryCount = 0)) {
                        repairedCount++
                    }
                }
                refreshAll()
                Result.success("已修复 $repairedCount / ${toRepair.size} 个崩溃服务")
            } finally {
                _isCheckingCrash.value = false
            }
        }
    }

    /**
     * 对单个服务执行手动强杀/重启恢复。
     */
    suspend fun restartServiceNow(componentId: String, useForceStop: Boolean): Result<String> = withContext(Dispatchers.IO) {
        val norm = ComponentIdHelper.normalize(componentId)
        val pkg = ComponentIdHelper.packageOf(norm)
        val label = resolveAppLabel(pkg)
        if (useForceStop && pkg != context.packageName) {
            val stopRes = runPrivilegedShell("am force-stop $pkg")
            if (stopRes.isFailure) {
                logStore.log("崩溃修复", "强杀 $label 失败，降级为关开重建", AccessibilityLogLevel.WARN)
            } else {
                logStore.log("崩溃修复", "已强杀进程：$label ($pkg)", AccessibilityLogLevel.INFO)
                delay(500L)
            }
        }
        val toggled = toggleBounceService(norm)
        refreshAll()
        if (toggled.isSuccess) {
            logStore.log("崩溃修复", "已重建连接：$label ($norm)", AccessibilityLogLevel.SUCCESS)
            Result.success("已重启服务：$label")
        } else {
            Result.failure(toggled.exceptionOrNull() ?: IllegalStateException("重启失败"))
        }
    }

    /**
     * 核心保活与局部关闭对账逻辑（移植自 daemonService.doDaemonImpl）。
     */
    suspend fun reconcileKeepAlive(source: String, isWhitelistSwitch: Boolean = false) = withContext(Dispatchers.IO) {
        val cfg = _config.value
        if (cfg.oneKeyPaused) return@withContext
        if (cfg.lockedServices.isEmpty() && (!cfg.localDisableGlobalEnabled || cfg.localDisableServices.isEmpty())) {
            return@withContext
        }
        if (cfg.delayKeepAlive && !isWhitelistSwitch) {
            delay(1000L)
        }

        val currentRaw = readEnabledServicesRaw()
        val currentServices = ComponentIdHelper.parseColonList(currentRaw)
        val installedIds = runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            am?.installedAccessibilityServiceList.orEmpty().map { ComponentIdHelper.normalize(it.id) }.toSet()
        }.getOrDefault(emptySet())

        val managed = LinkedHashSet<String>().apply {
            addAll(cfg.lockedServices)
            if (cfg.localDisableGlobalEnabled) addAll(cfg.localDisableServices)
        }

        if (cfg.windowCompatibility) managed.removeAll(gestureIds())
        val fgPkg = _foregroundPackage.value
        val addedForKeepAlive = ArrayList<String>()
        val addedForWhitelist = ArrayList<String>()
        val removedForWhitelist = ArrayList<String>()
        val staleLocked = HashSet<String>()
        val staleWhitelist = HashSet<String>()

        for (svcId in managed) {
            val norm = ComponentIdHelper.normalize(svcId)
            if (norm.isBlank() || !norm.contains('/')) continue
            val pkg = ComponentIdHelper.packageOf(norm)

            if (installedIds.isNotEmpty() && installedIds.none { ComponentIdHelper.matches(it, norm) }) {
                val pkgState = getPackageState(pkg)
                if (pkgState == PkgState.DISABLED) {
                    logFrozenSkip(norm, pkg)
                    continue
                }
                if (pkgState == PkgState.ENABLED && isServiceComponentInstalled(norm)) {
                    // AMS 列表滞后，保留锁
                    continue
                }
                if (cfg.lockedServices.any { ComponentIdHelper.matches(it, norm) }) staleLocked.add(norm)
                if (cfg.localDisableServices.any { ComponentIdHelper.matches(it, norm) }) staleWhitelist.add(norm)
                continue
            }

            val isLocked = cfg.lockedServices.any { ComponentIdHelper.matches(it, norm) }
            val isWhitelisted = cfg.localDisableGlobalEnabled &&
                cfg.localDisableServices.any { ComponentIdHelper.matches(it, norm) }

            val desiredEnabled = if (isWhitelisted) {
                val blockedApps = cfg.localDisableAppRules[norm].orEmpty()
                if (blockedApps.isEmpty() || fgPkg.isBlank() || fgPkg == context.packageName) {
                    true
                } else {
                    fgPkg !in blockedApps
                }
            } else {
                isLocked
            }

            val currentlyEnabled = currentServices.any { ComponentIdHelper.matches(it, norm) }
            if (desiredEnabled && !currentlyEnabled) {
                currentServices.add(norm)
                if (isLocked && !(isWhitelistSwitch && isWhitelisted)) {
                    addedForKeepAlive.add(resolveAppLabel(pkg))
                } else {
                    addedForWhitelist.add(norm)
                }
            } else if (!desiredEnabled && currentlyEnabled) {
                currentServices.removeAll { ComponentIdHelper.matches(it, norm) }
                removedForWhitelist.add(norm)
            }
        }

        if (staleLocked.isNotEmpty() || staleWhitelist.isNotEmpty()) {
            updateConfig { current ->
                current.copy(
                    lockedServices = current.lockedServices.filterNot { id ->
                        staleLocked.any { ComponentIdHelper.matches(it, id) }
                    }.toSet(),
                    localDisableServices = current.localDisableServices.filterNot { id ->
                        staleWhitelist.any { ComponentIdHelper.matches(it, id) }
                    }.toSet()
                )
            }
        }

        val newRaw = ComponentIdHelper.joinColonList(currentServices)
        if (currentServices != ComponentIdHelper.parseColonList(currentRaw)) {
            val writeRes = writeMutex.withLock {
                if (_config.value != cfg || readEnabledServicesRaw() != currentRaw) return@withContext
                writeEnabledServices(newRaw, ensureMasterEnabled = currentServices.isNotEmpty())
            }
            if (writeRes.isSuccess) {
                if (addedForKeepAlive.isNotEmpty()) {
                    val labels = addedForKeepAlive.joinToString("、")
                    logStore.log("保活", "($source) 已重新拉起被关闭的服务：$labels", AccessibilityLogLevel.SUCCESS)
                    if (cfg.showToast) {
                        showToast("已保活：$labels")
                    }
                }
                if (addedForWhitelist.isNotEmpty()) {
                    logStore.log("状态同步", "离开局部关闭应用，已恢复：${addedForWhitelist.joinToString(", ")}")
                }
                if (removedForWhitelist.isNotEmpty()) {
                    logStore.log("状态同步", "前台进入 $fgPkg，已临时关闭：${removedForWhitelist.joinToString(", ")}")
                }
                refreshAll()
            }
        }
    }

    fun clearLogs() {
        logStore.clear()
    }

    fun exportLogsText(): String = logStore.exportPlainText()

    private suspend fun handleSystemSettingChanged() {
        val currentRaw = readEnabledServicesRaw()
        if (isSelfWriting) {
            lastKnownSettingValue = currentRaw
            refreshAll()
            return
        }
        val oldRaw = lastKnownSettingValue
        val changed = oldRaw != currentRaw
        lastKnownSettingValue = currentRaw

        if (changed) {
            reconcileKeepAlive(source = "系统设置变化", isWhitelistSwitch = false)
            refreshAll()

            val cfg = _config.value
            if (cfg.crashCheckEnabled && !cfg.oneKeyPaused) {
                if (isFixingCrash && System.currentTimeMillis() - lastFixStartMs <= 5_000L) {
                    return
                }
                if (cfg.ignoreSystemCrashTrigger && isChangedServiceSystemApp(oldRaw, currentRaw)) {
                    return
                }
                checkAndRepairCrashedServices(source = "服务变化", forceRepairAll = false)
            }
        } else {
            refreshAll()
        }
    }

    private suspend fun repairSingleCrashedService(serviceId: String, retryCount: Int): Boolean {
        val norm = ComponentIdHelper.normalize(serviceId)
        val pkg = ComponentIdHelper.packageOf(norm)
        if (getPackageState(pkg) == PkgState.DISABLED) {
            logFrozenSkip(norm, pkg)
            return false
        }
        val unfrozenAt = recentlyUnfrozenAt[pkg]
        if (unfrozenAt != null && System.currentTimeMillis() - unfrozenAt < 60_000L) {
            logStore.log("包状态", "解冻保护期内跳过崩溃修复：$norm")
            return false
        }
        val lastFix = lastFixTimeByService[norm]
        if (retryCount == 0 && lastFix != null && System.currentTimeMillis() - lastFix < 8_000L) {
            return false
        }

        lastFixTimeByService[norm] = System.currentTimeMillis()
        isFixingCrash = true
        lastFixStartMs = System.currentTimeMillis()
        val cfg = _config.value
        val label = resolveAppLabel(pkg)

        try {
            val excludedFromKill = cfg.forceStopExcludedServices.any { ComponentIdHelper.matches(it, norm) }
            val useForceStop = cfg.forceStopOnFix && pkg != context.packageName && !excludedFromKill &&
                (shizuku.status.value.connected || commandGateway.isConnected)

            if (useForceStop) {
                logStore.log("崩溃修复", "强杀进程并重启：$label ($pkg)", AccessibilityLogLevel.WARN)
                val res = runPrivilegedShell("am force-stop $pkg")
                if (res.isFailure) {
                    logStore.log("崩溃修复", "强杀失败，降级为关开重建：$label", AccessibilityLogLevel.WARN)
                }
                delay(500L)
            } else {
                logStore.log("崩溃修复", "关开重建服务：$label ($norm)", AccessibilityLogLevel.INFO)
            }

            val bounced = toggleBounceService(norm)
            if (bounced.isSuccess) {
                _crashedServices.value = _crashedServices.value.filterNot { ComponentIdHelper.matches(it, norm) }.toSet()
                if (cfg.showToast) {
                    showToast("已恢复崩溃服务：$label")
                }
                // 5 秒后复查是否仍崩溃（最多重试 2 次）
                if (retryCount < 2) {
                    scope.launch(Dispatchers.IO) {
                        delay(5_000L)
                        val dump = runDumpsysAccessibility().getOrNull().orEmpty()
                        val crashedLine = CRASHED_LINE_REGEX.find(dump)?.value.orEmpty()
                        val stillCrashed = BRACE_ITEM_REGEX.findAll(crashedLine)
                            .any { ComponentIdHelper.matches(it.groupValues[1], norm) }
                        if (stillCrashed) {
                            logStore.log("崩溃修复", "复查仍崩溃，重试 (${retryCount + 1}/2)：$label", AccessibilityLogLevel.WARN)
                            repairSingleCrashedService(norm, retryCount + 1)
                        }
                    }
                }
                return true
            }
            return false
        } finally {
            isFixingCrash = false
        }
    }

    private suspend fun toggleBounceService(normId: String): Result<Unit> = writeMutex.withLock {
        val current = ComponentIdHelper.parseColonList(readEnabledServicesRaw())
        val without = LinkedHashSet(current).apply {
            removeAll { ComponentIdHelper.matches(it, normId) }
        }
        val offRes = writeEnabledServices(ComponentIdHelper.joinColonList(without), ensureMasterEnabled = without.isNotEmpty())
        if (offRes.isFailure) return@withLock offRes
        delay(350L)
        val restored = ComponentIdHelper.parseColonList(readEnabledServicesRaw()).apply {
            add(normId)
        }
        writeEnabledServices(ComponentIdHelper.joinColonList(restored), ensureMasterEnabled = true)
    }

    private suspend fun runDumpsysAccessibility(): Result<String> {
        if (hasDumpPermission()) {
            val local = runCatching {
                val p = Runtime.getRuntime().exec("dumpsys accessibility")
                val out = BufferedReader(InputStreamReader(p.inputStream)).use { it.readText() }
                if (!p.waitFor(10, TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    error("dumpsys 超时")
                }
                out
            }
            if (local.isSuccess && local.getOrNull()?.isNotBlank() == true) {
                return local
            }
        }
        if (shizuku.status.value.connected || commandGateway.isConnected) {
            return runPrivilegedShell("dumpsys accessibility")
        }
        return Result.failure(IllegalStateException("未授予 DUMP 权限且未连接 Shizuku/本地 ADB"))
    }

    private suspend fun writeEnabledServices(value: String, ensureMasterEnabled: Boolean): Result<Unit> {
        if (ComponentIdHelper.parseColonList(value) == ComponentIdHelper.parseColonList(readEnabledServicesRaw())) {
            return Result.success(Unit)
        }
        isSelfWriting = true
        return try {
            if (hasWriteSecureSettings()) {
                val direct = runCatching {
                    check(Settings.Secure.putString(context.contentResolver,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value))
                    if (ensureMasterEnabled) {
                        Settings.Secure.putString(
                            context.contentResolver,
                            Settings.Secure.ACCESSIBILITY_ENABLED,
                            "1"
                        )
                    }
                }
                if (direct.isSuccess) {
                    lastKnownSettingValue = value
                    return Result.success(Unit)
                }
            }

            if (shizuku.status.value.connected || commandGateway.isConnected) {
                val escaped = value.replace("'", "'\\''")
                val cmd = buildString {
                    if (escaped.isEmpty()) {
                        append("settings delete secure enabled_accessibility_services")
                    } else {
                        append("settings put secure enabled_accessibility_services '").append(escaped).append("'")
                    }
                    if (ensureMasterEnabled) {
                        append(" && settings put secure accessibility_enabled 1")
                    }
                }
                val shellRes = runPrivilegedShell(cmd)
                if (shellRes.isSuccess) {
                    lastKnownSettingValue = value
                    return Result.success(Unit)
                }
                return Result.failure(shellRes.exceptionOrNull() ?: IllegalStateException("特权写入失败"))
            }

            Result.failure(IllegalStateException("缺少 WRITE_SECURE_SETTINGS 权限，请点击一键授权或连接 Shizuku"))
        } finally {
            mainHandler.postDelayed({ isSelfWriting = false }, 250L)
        }
    }

    private suspend fun runPrivilegedShell(command: String): Result<String> {
        if (shizuku.status.value.connected) {
            val res = runCatching { shizuku.runShell(command) }.getOrElse { Result.failure(it) }
            if (res.isSuccess) return res
        }
        if (commandGateway.isConnected) {
            return commandGateway.runShell(command, source = "A11Y_MGR")
        }
        return Result.failure(IllegalStateException("未连接内置 Shizuku 或本地 ADB"))
    }

    private fun readEnabledServicesRaw(): String =
        runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
        }.getOrDefault("")

    @Synchronized
    private fun updateConfig(transform: (AccessibilityManagerConfig) -> AccessibilityManagerConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        store.save(updated)
    }

    fun syncDaemonLifecycle() {
        val cfg = _config.value
        val needsDaemon = !cfg.oneKeyPaused && (
            cfg.lockedServices.isNotEmpty() ||
                (cfg.localDisableGlobalEnabled && cfg.localDisableServices.isNotEmpty())
            )
        val intent = Intent(context, AccessibilityKeepAliveService::class.java)
        runCatching {
            if (needsDaemon) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                AccessibilityTimerReceiver.scheduleNext(context, cfg)
            } else {
                AccessibilityTimerReceiver.cancel(context)
                context.stopService(intent)
            }
        }
    }

    private fun isChangedServiceSystemApp(oldRaw: String, newRaw: String): Boolean {
        val oldSet = ComponentIdHelper.parseColonList(oldRaw)
        val newSet = ComponentIdHelper.parseColonList(newRaw)
        val diff = (newSet - oldSet) + (oldSet - newSet)
        val first = diff.firstOrNull() ?: return false
        val pkg = ComponentIdHelper.packageOf(first)
        return runCatching {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        }.getOrDefault(false)
    }

    private fun resolveAppLabel(pkg: String): String {
        if (pkg.isBlank()) return ""
        return runCatching {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            info.loadLabel(context.packageManager).toString().ifBlank { pkg }
        }.getOrDefault(pkg)
    }

    private fun isServiceComponentInstalled(componentId: String): Boolean {
        val cn = ComponentName.unflattenFromString(componentId) ?: return false
        return runCatching {
            context.packageManager.getServiceInfo(cn, 0)
            true
        }.getOrDefault(false)
    }

    private fun getPackageState(pkg: String): PkgState {
        if (pkg.isBlank()) return PkgState.UNINSTALLED
        val pm = context.packageManager
        try {
            pm.getApplicationInfo(pkg, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return PkgState.UNINSTALLED
        } catch (_: Throwable) {
            return PkgState.ENABLED
        }
        return runCatching {
            when (pm.getApplicationEnabledSetting(pkg)) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> PkgState.DISABLED
                else -> PkgState.ENABLED
            }
        }.getOrDefault(PkgState.ENABLED)
    }

    private fun logFrozenSkip(componentId: String, pkg: String) {
        val now = System.currentTimeMillis()
        val last = frozenSkipLogAt[componentId]
        if (last != null && now - last < 10 * 60_000L) return
        frozenSkipLogAt[componentId] = now
        logStore.log("保活", "跳过已冻结应用（保留锁等待解冻恢复）：$pkg")
    }

    private fun showToast(text: String) {
        mainHandler.post {
            runCatching { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
        }
    }

    private enum class PkgState { UNINSTALLED, ENABLED, DISABLED }

    companion object {
        private val CRASHED_LINE_REGEX = Regex("Crashed services:.*")
        private val BRACE_ITEM_REGEX = Regex("\\{([^{}]+)\\}")
    }
}
