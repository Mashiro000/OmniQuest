package com.omniquest.core.adb

import com.omniquest.core.model.AdbCommandLog
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.CaptureConfig
import com.omniquest.core.model.ControllerStatus
import com.omniquest.core.model.OptimizationProfile
import com.omniquest.core.model.ProfileApplyResult
import com.omniquest.core.model.QuestModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Unified System Command Gateway: all privileged Quest/ADB operations pass through here
 * with parameter validation, read-back verification, audit logging, and safe rollback.
 */
class QuestCommandGateway(private val adbClient: PrivilegedShellBackend) {
    val connectionState: StateFlow<AdbConnectionState> = adbClient.connectionState
    val lastError: StateFlow<String?> = adbClient.lastError
    val isConnected: Boolean get() = adbClient.isConnected

    private val _commandLogs = MutableStateFlow<List<AdbCommandLog>>(emptyList())
    val commandLogs: StateFlow<List<AdbCommandLog>> = _commandLogs.asStateFlow()

    suspend fun connect(host: String = "127.0.0.1", port: Int = 5555): Result<String> =
        adbClient.connect(host, port)

    suspend fun disconnect() = adbClient.disconnect()

    suspend fun runShell(
        command: String,
        source: String = "MANUAL",
        timeoutMs: Int = 15000,
        localOnly: Boolean = false
    ): Result<String> {
        val start = System.currentTimeMillis()
        val marker = "__OMNI_EXIT_${UUID.randomUUID().toString().replace("-", "")}__"
        val wrapped = "sh -c ${quoteShellArg(command)}; printf '\n$marker%d\n' \$?"
        var exitCode = -1
        val response = if (localOnly) {
            (adbClient as? LocalAdbClient)?.executeLocalShell(wrapped, timeoutMs)
                ?: if (adbClient.isConnected) adbClient.executeShell(wrapped, timeoutMs)
                else Result.failure(IllegalStateException("该操作需要已授权的本机 ADB 或内置 Shizuku 连接"))
        } else {
            adbClient.executeShell(wrapped, timeoutMs)
        }
        val result = response.mapCatching { response ->
            val separator = response.lastIndexOf("\n$marker")
            check(separator >= 0) { "命令结束状态不可用" }
            exitCode = response.substring(separator + marker.length + 1).trim().toInt()
            val output = response.substring(0, separator)
            check(exitCode == 0) { output.trim().take(1000).ifBlank { "命令退出码 $exitCode" } }
            output
        }
        val duration = System.currentTimeMillis() - start
        val log = AdbCommandLog(
            id = UUID.randomUUID().toString(),
            command = command,
            output = result.getOrElse { "ERROR: ${it.message}" }.take(8000),
            exitCode = exitCode,
            durationMs = duration,
            source = source
        )
        _commandLogs.update { (listOf(log) + it).take(200) }
        return result
    }

    fun clearLogs() {
        _commandLogs.value = emptyList()
    }

    suspend fun getProp(name: String): String =
        runShell("getprop ${sanitizeArg(name)}", "SYSTEM").getOrDefault("").trim()

    suspend fun setProp(name: String, value: String, source: String = "SYSTEM"): Result<String> =
        runShell("setprop ${sanitizeArg(name)} '${value.replace("'", "")}'", source)

    /**
     * Applies an optimization profile with strict bounds checks and read-back verification.
     */
    suspend fun applyOptimizationProfile(
        profile: OptimizationProfile,
        device: QuestModel
    ): ProfileApplyResult {
        if (!isConnected) {
            return ProfileApplyResult(profile.id, false, error = "未连接内置 Shizuku 或本地 ADB，无法写入画质与性能参数")
        }
        val applied = linkedMapOf<String, String>()
        val verified = linkedMapOf<String, String>()
        val warnings = mutableListOf<String>()

        // Validate & set resolution
        if (profile.resolutionScale != 1.0f || profile.customWidth != null) {
            val w = profile.resolvedWidth(device).coerceIn(512, 4096)
            val h = profile.resolvedHeight(device).coerceIn(512, 4096)
            applied["debug.oculus.textureWidth"] = w.toString()
            applied["debug.oculus.textureHeight"] = h.toString()
        } else {
            applied["debug.oculus.textureWidth"] = ""
            applied["debug.oculus.textureHeight"] = ""
        }

        // Refresh rate validation against Quest model
        profile.refreshRateHz?.let { rate ->
            if (rate in device.supportedRefreshRates) {
                applied["debug.oculus.refreshRate"] = rate.toString()
            } else {
                warnings += "${device.displayName} 不支持 ${rate}Hz，已跳过刷新率覆写"
            }
        } ?: run { applied["debug.oculus.refreshRate"] = "" }

        // CPU / GPU level validation
        profile.cpuLevel?.let { lvl ->
            applied["debug.oculus.cpuLevel"] = lvl.coerceIn(0, device.maxCpuLevel).toString()
        } ?: run { applied["debug.oculus.cpuLevel"] = "" }

        profile.gpuLevel?.let { lvl ->
            val effective = if (profile.gpuBoost) device.maxGpuLevel else lvl.coerceIn(0, device.maxGpuLevel)
            applied["debug.oculus.gpuLevel"] = effective.toString()
        } ?: run { applied["debug.oculus.gpuLevel"] = "" }
        applied["debug.oculus.adrenoboost"] = if (profile.gpuBoost) "1" else "0"

        // Foveation
        profile.ffrLevel?.let { ffr ->
            applied["debug.oculus.foveation.level"] = ffr.value.toString()
        } ?: run { applied["debug.oculus.foveation.level"] = "" }

        profile.dynamicFfr?.let { dyn ->
            applied["debug.oculus.foveation.dynamic"] = if (dyn) "1" else "0"
        } ?: run { applied["debug.oculus.foveation.dynamic"] = "" }

        // Execute batched setprop
        val cmd = applied.entries.joinToString(" && ") { (k, v) ->
            "setprop $k \"$v\""
        }
        val exec = runShell(cmd, "OPTIMIZER")
        if (exec.isFailure) {
            return ProfileApplyResult(profile.id, false, applied, error = exec.exceptionOrNull()?.message)
        }

        // Verify read-back
        for ((k, expected) in applied) {
            val read = runShell("getprop $k", "OPTIMIZER")
            val actual = read.getOrNull()?.trim()
            if (actual != null) verified[k] = actual
            if (actual != expected) {
                warnings += "$k 回读不一致（期望 $expected，实际 $actual）"
            }
        }
        val mismatched = applied.any { (key, expected) -> verified[key] != expected }
        return ProfileApplyResult(
            profile.id, !mismatched, applied, verified, warnings,
            error = if (mismatched) "设备属性回读不一致" else null
        )
    }

    suspend fun resetOptimizationProps(): Result<String> {
        val keys = listOf(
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
        return runShell(keys.joinToString(" && ") { "setprop $it \"\"" }, "OPTIMIZER")
    }

    suspend fun applyCaptureConfig(config: CaptureConfig): Result<String> {
        val w = config.width.coerceIn(480, 3840)
        val h = config.height.coerceIn(480, 2160)
        val bps = config.bitrateMbps.coerceIn(2, 60) * 1_000_000
        val fullRate = if (config.fullRateCapture) 1 else 0
        val eye = config.eyeMode.propValue
        val cmd = listOf(
            "setprop debug.oculus.capture.width $w",
            "setprop debug.oculus.capture.height $h",
            "setprop debug.oculus.capture.bitrate $bps",
            "setprop debug.oculus.fullRateCapture $fullRate",
            "setprop debug.oculus.screenCaptureEye $eye"
        ).joinToString(" && ")
        return runShell(cmd, "MEDIA")
    }

    suspend fun resetCaptureConfig(): Result<String> {
        val keys = listOf(
            "debug.oculus.capture.width",
            "debug.oculus.capture.height",
            "debug.oculus.capture.bitrate",
            "debug.oculus.fullRateCapture",
            "debug.oculus.screenCaptureEye"
        )
        return runShell(keys.joinToString(" && ") { "setprop $it \"\"" }, "MEDIA")
    }

    suspend fun takeScreenshot(outputPath: String): Result<String> =
        runShell("screencap -p '${outputPath.replace("'", "")}'", "MEDIA")

    suspend fun installApkSilent(apkPath: String, allowDowngrade: Boolean = false): Result<String> {
        val flags = if (allowDowngrade) "-r -d" else "-r"
        return runShell("pm install $flags ${quoteShellArg(apkPath)}", "INSTALLER", timeoutMs = 120_000)
    }

    suspend fun installSplitApks(paths: List<String>, allowDowngrade: Boolean): Result<String> {
        val flags = if (allowDowngrade) "-r -d" else "-r"
        return runShell(
            "pm install-multiple $flags ${paths.joinToString(" ", transform = ::quoteShellArg)}",
            "INSTALLER", timeoutMs = 180_000
        )
    }

    suspend fun copyInstallObb(source: String, destination: String): Result<String> {
        val parent = quoteShellArg(java.io.File(destination).parent.orEmpty())
        val target = quoteShellArg(destination)
        return runShell(
            "mkdir -p $parent && (set -C; cat ${quoteShellArg(source)} > $target)",
            "INSTALLER", timeoutMs = 120_000
        )
    }

    suspend fun uninstallPackage(packageName: String): Result<String> =
        runShell("pm uninstall ${sanitizeArg(packageName)}", "APPS")

    suspend fun forceStopPackage(packageName: String): Result<String> =
        runShell("am force-stop ${sanitizeArg(packageName)}", "APPS")

    suspend fun clearPackageData(packageName: String): Result<String> =
        runShell("pm clear ${sanitizeArg(packageName)}", "APPS")

    suspend fun setPackageEnabled(packageName: String, enabled: Boolean): Result<String> {
        val action = if (enabled) "enable" else "disable-user --user 0"
        return runShell("pm $action ${sanitizeArg(packageName)}", "APPS")
    }

    suspend fun setPermission(packageName: String, permission: String, grant: Boolean): Result<String> {
        val verb = if (grant) "grant" else "revoke"
        return runShell("pm $verb ${sanitizeArg(packageName)} ${sanitizeArg(permission)}", "APPS")
    }

    suspend fun queryControllers(): Pair<ControllerStatus, ControllerStatus> {
        val raw = runShell("dumpsys OVRRemoteService", "TELEMETRY").getOrDefault("")
        var left = ControllerStatus("Left")
        var right = ControllerStatus("Right")
        val regex = Regex(
            """Paired device:\s*\S+,\s*Type:\s*(\w+),\s*Model:\s*(\S+).*?Firmware:\s*(\S+).*?Battery:\s*(\d+)%.*?Serial Number:\s*(\S+),\s*Status:\s*(\w+).*?TrackingStatus:\s*(\w+)"""
        )
        for (match in regex.findAll(raw)) {
            val type = match.groupValues[1]
            val status = ControllerStatus(
                hand = type,
                model = match.groupValues[2],
                firmware = match.groupValues[3],
                batteryPercent = match.groupValues[4].toIntOrNull(),
                serial = match.groupValues[5],
                connected = match.groupValues[6].equals("Active", true) || match.groupValues[6].equals("Connected", true),
                trackingStatus = match.groupValues[7]
            )
            if (type.equals("Left", true)) left = status
            if (type.equals("Right", true)) right = status
        }
        return left to right
    }

    suspend fun queryThermal(): Triple<Int, Float, Float> {
        val raw = runShell("dumpsys thermalservice", "TELEMETRY").getOrDefault("")
        val status = Regex("""Thermal Status:\s*(\d+)""").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val socTemp = Regex("""mValue=([0-9.]+).*?mName=soc-usr""").find(raw)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        val skinTemp = Regex("""mValue=([0-9.]+).*?mName=pcb1-usr""").find(raw)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        return Triple(status, socTemp, skinTemp)
    }

    suspend fun queryForegroundPackage(): String {
        val raw = runShell("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity'", "TELEMETRY")
            .getOrDefault("")
        return Regex("""([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)/""").find(raw)?.groupValues?.get(1) ?: ""
    }

    suspend fun queryLogcat(lines: Int = 120): Result<String> =
        runShell("logcat -d -t ${lines.coerceIn(20, 1000)}", "TOOLBOX")

    suspend fun reboot(mode: String = ""): Result<String> {
        val safeMode = when (mode) {
            "bootloader", "recovery", "sideload" -> " $mode"
            else -> ""
        }
        return runShell("reboot$safeMode", "TOOLBOX")
    }

    suspend fun inputText(text: String): Result<String> {
        val escaped = text.replace(" ", "%s").replace("'", "").replace("\"", "")
        return runShell("input text '$escaped'", "REMOTE")
    }

    suspend fun setProximitySensorEnabled(enabled: Boolean): Result<String> {
        val flag = if (enabled) "on" else "off"
        return runShell("am broadcast -a com.oculus.vrpowermanager.prox_close --ez enable ${!enabled} && am broadcast -a com.oculus.vrpowermanager.automation_disable --ez disable ${!enabled}", "TOOLBOX")
    }

    suspend fun setScreenOffTimeout(ms: Long): Result<String> =
        runShell("settings put system screen_off_timeout ${ms.coerceIn(15_000, 3_600_000)}", "TOOLBOX")

    suspend fun setCustomDeviceName(name: String): Result<String> =
        runShell("settings put global device_name '${name.replace("'", "")}'", "TOOLBOX")

    private fun quoteShellArg(input: String): String = "'" + input.replace("'", "'\"'\"'") + "'"

    private fun sanitizeArg(input: String): String =
        input.replace(Regex("[^a-zA-Z0-9._:\\-/]"), "")
}
