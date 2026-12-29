package com.omniquest.core.system

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.view.Display
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.model.AlertSeverity
import com.omniquest.core.model.ControllerStatus
import com.omniquest.core.model.DeviceAlert
import com.omniquest.core.model.DeviceTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.abs

/**
 * Collects 100% real hardware & OS telemetry from Android APIs, Quest sysfs nodes, and local ADB.
 */
class RealTelemetryCollector(
    private val context: Context,
    private val gateway: QuestCommandGateway
) {
    private var lastTrafficTimeMs = 0L
    private var lastRxBytes = 0L
    private var lastTxBytes = 0L

    private var cachedControllers: Pair<ControllerStatus, ControllerStatus> =
        ControllerStatus("Left") to ControllerStatus("Right")
    private var lastAdbHeavyPollMs = 0L
    private var cachedThermal: Triple<Int, Float, Float> = Triple(0, 0f, 0f)
    private var cachedRenderW = 0
    private var cachedRenderH = 0
    private var cachedCpuLevel: Int? = null
    private var cachedGpuLevel: Int? = null
    private var cachedForegroundPkg = ""

    suspend fun collect(): DeviceTelemetry = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()

        // 1. Battery
        val battIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: 0
        val scale = battIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val batteryPct = (level * 100 / scale).coerceIn(0, 100)
        val status = battIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val plugged = battIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargeSource = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC 电源"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB 供电"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线底座"
            else -> "电池供电"
        }
        val batteryTempC = (battIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val voltageMv = battIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val currentUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val currentMa = currentUa / 1000
        val chargeCounterUah = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val estMinutes = if (!isCharging && abs(currentMa) > 50 && chargeCounterUah > 0) {
            ((chargeCounterUah / 1000.0) / abs(currentMa) * 60.0).toInt().coerceIn(5, 600)
        } else null

        // 2. Memory & Storage
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val ramUsed = (memInfo.totalMem - memInfo.availMem).coerceAtLeast(0L)
        val statFs = StatFs(Environment.getDataDirectory().path)
        val storageTotal = statFs.totalBytes
        val storageUsed = (storageTotal - statFs.availableBytes).coerceAtLeast(0L)

        // 3. CPU & GPU sysfs (verified readable on Quest 3)
        val cpuFreqMhz = readCpuFreqMhz()
        val cpuUsage = readCpuUsage()
        val gpuUsage = readGpuUsagePercent()
        val gpuFreqMhz = readGpuFreqMhz()

        // 4. Display refresh rate
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val refreshRate = display?.refreshRate ?: 0f

        // 5. Network
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNet = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(activeNet)
        val wifiConnected = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val wifiInfo = runCatching { wifiMgr.connectionInfo }.getOrNull()
        val ssid = wifiInfo?.ssid?.trim('"')?.takeIf { it != "<unknown ssid>" } ?: if (wifiConnected) "Wi-Fi 已连接" else "未连接"
        val linkSpeed = wifiInfo?.linkSpeed ?: 0
        val ip = getLocalIpv4Address()

        val curRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val curTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        var rxRate = 0L
        var txRate = 0L
        if (lastTrafficTimeMs > 0 && now > lastTrafficTimeMs) {
            val dtSec = (now - lastTrafficTimeMs) / 1000.0
            rxRate = ((curRx - lastRxBytes).coerceAtLeast(0L) / dtSec).toLong()
            txRate = ((curTx - lastTxBytes).coerceAtLeast(0L) / dtSec).toLong()
        }
        lastTrafficTimeMs = now
        lastRxBytes = curRx
        lastTxBytes = curTx

        // 6. Foreground app (UsageStats fallback + ADB exact)
        var fgPkg = cachedForegroundPkg
        if (gateway.isConnected && now - lastAdbHeavyPollMs >= 4000L) {
            lastAdbHeavyPollMs = now
            cachedControllers = runCatching { gateway.queryControllers() }.getOrDefault(cachedControllers)
            cachedThermal = runCatching { gateway.queryThermal() }.getOrDefault(cachedThermal)
            cachedRenderW = gateway.getProp("debug.oculus.textureWidth").toIntOrNull() ?: 0
            cachedRenderH = gateway.getProp("debug.oculus.textureHeight").toIntOrNull() ?: 0
            cachedCpuLevel = gateway.getProp("debug.oculus.cpuLevel").toIntOrNull()
            cachedGpuLevel = gateway.getProp("debug.oculus.gpuLevel").toIntOrNull()
            fgPkg = gateway.queryForegroundPackage().ifBlank { queryForegroundViaUsageStats() }
            cachedForegroundPkg = fgPkg
        } else if (fgPkg.isBlank()) {
            fgPkg = queryForegroundViaUsageStats()
            cachedForegroundPkg = fgPkg
        }

        val fgLabel = if (fgPkg.isNotBlank()) {
            runCatching {
                val ai = context.packageManager.getApplicationInfo(fgPkg, 0)
                context.packageManager.getApplicationLabel(ai).toString()
            }.getOrDefault(fgPkg)
        } else "Horizon OS 主界面"

        val thermalLabel = when (cachedThermal.first) {
            0 -> "正常"
            1 -> "轻微发热"
            2 -> "中度发热"
            3 -> "高热降频"
            else -> "过热警告"
        }

        // 7. Anomaly Alerts
        val alerts = mutableListOf<DeviceAlert>()
        if (batteryPct in 1..15 && !isCharging) {
            alerts += DeviceAlert("low_battery", AlertSeverity.WARNING, "头显电量低 ($batteryPct%)", "建议连接电源或切换至续航优先模式")
        }
        if (batteryTempC >= 43f || cachedThermal.first >= 3) {
            alerts += DeviceAlert("high_temp", AlertSeverity.CRITICAL, "设备温度偏高 (${"%.1f".format(batteryTempC)}°C)", "系统已触发温控保护，建议降低分辨率或刷新率")
        }
        if (storageTotal > 0 && (storageTotal - storageUsed) < 4L * 1024 * 1024 * 1024) {
            alerts += DeviceAlert("low_storage", AlertSeverity.WARNING, "存储空间不足 4 GB", "前往文件管理或系统工具箱清理缓存与无用安装包")
        }
        if (!gateway.isConnected) {
            alerts += DeviceAlert("adb_off", AlertSeverity.INFO, "本地无线 ADB 未连接", "连接后可解锁画质优化、手柄电量、温控、静默安装等完整系统能力")
        }

        DeviceTelemetry(
            timestampMs = now,
            uptimeSeconds = SystemClock.elapsedRealtime() / 1000L,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            chargeSource = chargeSource,
            batteryTempC = batteryTempC,
            batteryVoltageMv = voltageMv,
            batteryCurrentMa = currentMa,
            estimatedRemainingMinutes = estMinutes,
            socTempC = cachedThermal.second.takeIf { it > 0f } ?: batteryTempC,
            socTempAvailable = cachedThermal.second > 0f,
            thermalStatusCode = cachedThermal.first,
            thermalStatusLabel = thermalLabel,
            cpuUsagePercent = cpuUsage,
            cpuFreqMhz = cpuFreqMhz,
            cpuLevel = cachedCpuLevel,
            gpuUsagePercent = gpuUsage,
            gpuFreqMhz = gpuFreqMhz,
            gpuLevel = cachedGpuLevel,
            ramUsedBytes = ramUsed,
            ramTotalBytes = memInfo.totalMem,
            storageUsedBytes = storageUsed,
            storageTotalBytes = storageTotal,
            currentRefreshRateHz = refreshRate,
            renderWidth = cachedRenderW,
            renderHeight = cachedRenderH,
            fps = null,
            frameTimeMs = null,
            wifiConnected = wifiConnected,
            wifiSsid = ssid,
            ipAddress = ip,
            linkSpeedMbps = linkSpeed,
            rxBytesPerSec = rxRate,
            txBytesPerSec = txRate,
            leftController = cachedControllers.first,
            rightController = cachedControllers.second,
            foregroundPackage = fgPkg,
            foregroundAppLabel = fgLabel,
            adbState = gateway.connectionState.value,
            alerts = alerts
        )
    }

    private fun readCpuFreqMhz(): Int {
        var maxKhz = 0
        for (core in 0..7) {
            val f = File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq")
            if (f.canRead()) {
                val v = runCatching { f.readText().trim().toInt() }.getOrDefault(0)
                if (v > maxKhz) maxKhz = v
            }
        }
        return maxKhz / 1000
    }

    private data class CpuTicks(val total: Long, val idle: Long)
    private var previousCpuTicks: CpuTicks? = null

    private suspend fun readCpuUsage(): Float? {
        val raw = runCatching { File("/proc/stat").bufferedReader().use { it.readLine() } }.getOrNull()
            ?: if (gateway.isConnected) gateway.runShell("head -n 1 /proc/stat", "TELEMETRY").getOrNull() else null
        val counters = raw?.lineSequence()?.firstOrNull()?.trim()?.split(Regex("\\s+"))
        if (counters?.firstOrNull() != "cpu") {
            previousCpuTicks = null
            return null
        }
        val ticks = counters.drop(1).take(8).mapNotNull(String::toLongOrNull)
        if (ticks.size != 8) return null
        val current = CpuTicks(ticks.sum(), ticks[3] + ticks[4])
        val previous = previousCpuTicks
        previousCpuTicks = current
        if (previous == null) return null
        val total = current.total - previous.total
        val idle = current.idle - previous.idle
        return if (total > 0 && idle in 0..total) (total - idle) * 100f / total else null
    }

    private fun readGpuUsagePercent(): Float? {
        val f = File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage")
        if (!f.canRead()) return null
        return runCatching {
            f.readText().replace("%", "").trim().toFloatOrNull()
        }.getOrNull()
    }

    private fun readGpuFreqMhz(): Int? {
        val f = File("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq")
        if (!f.canRead()) return null
        return runCatching {
            val hz = f.readText().trim().toLongOrNull() ?: return null
            (hz / 1_000_000L).toInt()
        }.getOrNull()
    }

    private fun queryForegroundViaUsageStats(): String {
        return runCatching {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val end = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, end - 10 * 60 * 1000L, end)
            stats?.maxByOrNull { it.lastTimeUsed }?.packageName.orEmpty()
        }.getOrDefault("")
    }

    fun getLocalIpv4Address(): String {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress.orEmpty()
        }.getOrDefault("")
    }
}
