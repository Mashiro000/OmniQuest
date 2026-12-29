package com.omniquest.core.system

import android.app.ActivityManager
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.provider.Settings
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.model.CapabilityItem
import com.omniquest.core.model.CapabilityStatus
import com.omniquest.core.model.DeviceStaticInfo
import com.omniquest.core.model.PermissionStatusItem
import com.omniquest.core.model.QuestModel

class DeviceCapabilityAndPermissionService(
    private val context: Context,
    private val gateway: QuestCommandGateway
) {
    fun detectStaticInfo(customName: String = ""): DeviceStaticInfo {
        val questModel = QuestModel.fromDeviceCode(Build.DEVICE, Build.MODEL)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val statFs = StatFs(Environment.getDataDirectory().path)
        val sysName = runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull().orEmpty().ifBlank { Build.MODEL }

        return DeviceStaticInfo(
            questModel = questModel,
            customDeviceName = customName.ifBlank { sysName },
            systemDeviceName = sysName,
            androidVersion = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            firmwareBuild = Build.DISPLAY,
            incrementalVersion = Build.VERSION.INCREMENTAL,
            securityPatch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH else "",
            hardwareBoard = "${Build.BOARD} / ${Build.HARDWARE}",
            socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE,
            totalRamBytes = memInfo.totalMem,
            totalStorageBytes = statFs.totalBytes
        )
    }

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

    fun hasUsageStatsPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(context)

    fun hasInstallPackagesPermission(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun hasWriteSettingsPermission(): Boolean = Settings.System.canWrite(context)

    fun hasWriteSecureSettingsPermission(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun hasDumpPermission(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.DUMP) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun getPermissionChecklist(): List<PermissionStatusItem> = listOf(
        PermissionStatusItem(
            key = "adb_local",
            title = "本地无线 ADB 授权",
            description = "解锁游戏画质优化、刷新率/CPU/GPU调节、手柄电量、温控、静默安装、录屏参数与终端",
            granted = gateway.isConnected,
            category = "ADB"
        ),
        PermissionStatusItem(
            key = "manage_storage",
            title = "所有文件访问权限",
            description = "用于文件管理器、APK/XAPK/OBB 安装、备份恢复与截图录屏媒体库管理",
            granted = hasAllFilesAccess(),
            category = "Special"
        ),
        PermissionStatusItem(
            key = "usage_stats",
            title = "应用使用情况访问",
            description = "用于设备使用时长统计、游戏排行榜以及自动检测前台应用切换优化方案",
            granted = hasUsageStatsPermission(),
            category = "Special"
        ),
        PermissionStatusItem(
            key = "overlay",
            title = "跨应用悬浮窗权限",
            description = "用于实时性能悬浮监控 HUD、空间控制中心与独立空间小组件",
            granted = hasOverlayPermission(),
            category = "Special"
        ),
        PermissionStatusItem(
            key = "install_packages",
            title = "安装未知应用权限",
            description = "用于本地安装包（APK/APKS/XAPK）与下载完成后一键安装",
            granted = hasInstallPackagesPermission(),
            category = "Special"
        ),
        PermissionStatusItem(
            key = "write_settings",
            title = "修改系统设置权限",
            description = "用于快速调节屏幕亮度、自动休眠时间与系统音量",
            granted = hasWriteSettingsPermission(),
            category = "Special"
        ),
        PermissionStatusItem(
            key = "write_secure_settings",
            title = "写入安全设置 (WRITE_SECURE_SETTINGS)",
            description = "用于无障碍管理、按键映射自动保活与自动启停，可通过 Shizuku/ADB 一键授予",
            granted = hasWriteSecureSettingsPermission(),
            category = "ADB"
        ),
        PermissionStatusItem(
            key = "dump",
            title = "系统诊断转储 (DUMP)",
            description = "用于无障碍服务状态实时检测、手柄遥测与高级性能诊断，可通过 Shizuku/ADB 一键授予",
            granted = hasDumpPermission(),
            category = "ADB"
        )
    )

    fun buildCapabilityMatrix(): List<CapabilityItem> {
        val adbOk = gateway.isConnected
        return listOf(
            CapabilityItem(
                id = "telemetry_native",
                title = "电量 / CPU / GPU 频率 / 内存 / 存储 / 网络遥测",
                status = CapabilityStatus.AVAILABLE,
                reason = "通过 Android 原生与 Quest sysfs 节点直接采集真实数据"
            ),
            CapabilityItem(
                id = "optimizer_adb",
                title = "游戏分辨率 / 刷新率 / CPU & GPU 等级 / FFR 优化",
                status = if (adbOk) CapabilityStatus.AVAILABLE else CapabilityStatus.REQUIRES_ADB,
                reason = if (adbOk) "已连接本地 ADB，可执行 debug.oculus.* 写入并回读验证" else "需要连接本地无线 ADB 才能写入 debug.oculus.* 系统属性",
                requiredAction = if (adbOk) null else "连接本地 ADB"
            ),
            CapabilityItem(
                id = "controller_telemetry",
                title = "左右手柄电量 / 固件 / 追踪状态",
                status = if (adbOk) CapabilityStatus.AVAILABLE else CapabilityStatus.REQUIRES_ADB,
                reason = if (adbOk) "通过 dumpsys OVRRemoteService 实时解析" else "需要本地 ADB 读取 OVRRemoteService",
                requiredAction = if (adbOk) null else "连接本地 ADB"
            ),
            CapabilityItem(
                id = "overlay_hud",
                title = "跨应用性能悬浮监控 / 空间控制中心 / 小组件",
                status = if (hasOverlayPermission()) CapabilityStatus.AVAILABLE else CapabilityStatus.REQUIRES_PERMISSION,
                reason = if (hasOverlayPermission()) "已获得 SYSTEM_ALERT_WINDOW 权限" else "需授予“显示在其他应用上层”权限",
                requiredAction = if (hasOverlayPermission()) null else "授予悬浮窗权限"
            ),
            CapabilityItem(
                id = "usage_stats",
                title = "应用使用时长统计与自动游戏识别",
                status = if (hasUsageStatsPermission()) CapabilityStatus.AVAILABLE else CapabilityStatus.REQUIRES_PERMISSION,
                reason = if (hasUsageStatsPermission()) "已获得使用情况访问权限" else "需在系统设置中授予使用情况访问权限",
                requiredAction = if (hasUsageStatsPermission()) null else "授予使用统计权限"
            ),
            CapabilityItem(
                id = "private_save_backup",
                title = "游戏 /data/data 私有存档直接备份",
                status = CapabilityStatus.UNSUPPORTED,
                reason = "受 Android 14 安全沙盒限制，非 Root 设备禁止读取其他应用私有目录；支持真实备份 APK / OBB / 外部数据与优化配置"
            ),
            CapabilityItem(
                id = "drm_cast",
                title = "受 DRM / FLAG_SECURE 保护内容投屏",
                status = CapabilityStatus.UNSUPPORTED,
                reason = "遵守 Android 与 Horizon OS 内容保护规范，受保护窗口无法被 MediaProjection 捕获"
            )
        )
    }

    fun permissionTitle(key: String): String = when (key) {
        "manage_storage" -> "所有文件访问权限"
        "usage_stats" -> "应用使用情况访问"
        "overlay" -> "跨应用悬浮窗权限"
        "install_packages" -> "安装未知应用权限"
        "write_settings" -> "修改系统设置权限"
        "write_secure_settings" -> "写入安全设置"
        "dump" -> "系统诊断转储"
        else -> key
    }

    fun isPermissionGranted(key: String): Boolean = when (key) {
        "manage_storage" -> hasAllFilesAccess()
        "usage_stats" -> hasUsageStatsPermission()
        "overlay" -> hasOverlayPermission()
        "install_packages" -> hasInstallPackagesPermission()
        "write_settings" -> hasWriteSettingsPermission()
        "write_secure_settings" -> hasWriteSecureSettingsPermission()
        "dump" -> hasDumpPermission()
        else -> false
    }

    private fun appOpForKey(key: String): String? = when (key) {
        "manage_storage" -> "MANAGE_EXTERNAL_STORAGE"
        "usage_stats" -> "GET_USAGE_STATS"
        "overlay" -> "SYSTEM_ALERT_WINDOW"
        "install_packages" -> "REQUEST_INSTALL_PACKAGES"
        "write_settings" -> "WRITE_SETTINGS"
        else -> null
    }

    private fun runtimeGrantPermissionForKey(key: String): String? = when (key) {
        "write_secure_settings" -> android.Manifest.permission.WRITE_SECURE_SETTINGS
        "dump" -> android.Manifest.permission.DUMP
        else -> null
    }

    private suspend fun runPrivilegedCommand(
        command: String,
        shizukuRunner: (suspend (String) -> Result<String>)?
    ): Result<String> {
        if (shizukuRunner != null) {
            val shizukuResult = runCatching { shizukuRunner(command) }.getOrElse { Result.failure(it) }
            if (shizukuResult.isSuccess) return shizukuResult
        }
        if (gateway.isConnected) {
            return gateway.runShell(command, source = "AUTO_GRANT")
        }
        return Result.failure(IllegalStateException("Shizuku 与本地 ADB 均未连接"))
    }

    suspend fun autoGrantPermission(
        key: String,
        shizukuRunner: (suspend (String) -> Result<String>)? = null
    ): Boolean {
        if (isPermissionGranted(key)) return true
        val pkg = context.packageName
        if (!pkg.matches(Regex("[a-zA-Z0-9._]+"))) return false
        val cmd = appOpForKey(key)?.let { "appops set $pkg $it allow" }
            ?: runtimeGrantPermissionForKey(key)?.let { "pm grant $pkg $it" }
            ?: return false
        val res = runPrivilegedCommand(cmd, shizukuRunner)
        return res.isSuccess && isPermissionGranted(key)
    }

    suspend fun autoGrantAllSelfPermissions(
        includeOverlay: Boolean,
        shizukuRunner: (suspend (String) -> Result<String>)? = null
    ): Boolean {
        val pkg = context.packageName
        if (!pkg.matches(Regex("[a-zA-Z0-9._]+"))) return false
        val cmds = buildList {
            if (!hasAllFilesAccess()) add("appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
            if (!hasUsageStatsPermission()) add("appops set $pkg GET_USAGE_STATS allow")
            if (includeOverlay && !hasOverlayPermission()) add("appops set $pkg SYSTEM_ALERT_WINDOW allow")
            if (!hasInstallPackagesPermission()) add("appops set $pkg REQUEST_INSTALL_PACKAGES allow")
            if (!hasWriteSettingsPermission()) add("appops set $pkg WRITE_SETTINGS allow")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add("pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true")
            }
            add("pm grant $pkg android.permission.RECORD_AUDIO 2>/dev/null || true")
            add("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || true")
            add("pm grant $pkg android.permission.DUMP 2>/dev/null || true")
        }
        if (cmds.isEmpty()) return true
        val res = runPrivilegedCommand(cmds.joinToString(" && "), shizukuRunner)
        return res.isSuccess
    }

    fun openPermissionIntent(key: String) {
        val intent = when (key) {
            "manage_storage" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            }
            "usage_stats" -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            "install_packages" -> Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            "write_settings" -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
            else -> Intent(Settings.ACTION_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
