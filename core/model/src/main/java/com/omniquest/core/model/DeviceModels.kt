package com.omniquest.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class QuestModel(
    val displayName: String,
    val codeNames: List<String>,
    val nativeEyeWidth: Int,
    val nativeEyeHeight: Int,
    val supportedRefreshRates: List<Int>,
    val maxCpuLevel: Int,
    val maxGpuLevel: Int
) {
    QUEST_3(
        displayName = "Meta Quest 3",
        codeNames = listOf("eureka"),
        nativeEyeWidth = 2064,
        nativeEyeHeight = 2208,
        supportedRefreshRates = listOf(60, 72, 80, 90, 120),
        maxCpuLevel = 5,
        maxGpuLevel = 5
    ),
    QUEST_3S(
        displayName = "Meta Quest 3S",
        codeNames = listOf("panther"),
        nativeEyeWidth = 1832,
        nativeEyeHeight = 1920,
        supportedRefreshRates = listOf(60, 72, 80, 90, 120),
        maxCpuLevel = 5,
        maxGpuLevel = 5
    ),
    QUEST_PRO(
        displayName = "Meta Quest Pro",
        codeNames = listOf("seacliff"),
        nativeEyeWidth = 1800,
        nativeEyeHeight = 1920,
        supportedRefreshRates = listOf(60, 72, 80, 90),
        maxCpuLevel = 4,
        maxGpuLevel = 4
    ),
    QUEST_2(
        displayName = "Meta Quest 2",
        codeNames = listOf("hollywood"),
        nativeEyeWidth = 1832,
        nativeEyeHeight = 1920,
        supportedRefreshRates = listOf(60, 72, 80, 90, 120),
        maxCpuLevel = 4,
        maxGpuLevel = 4
    ),
    UNKNOWN(
        displayName = "Meta Quest / Android XR",
        codeNames = emptyList(),
        nativeEyeWidth = 1832,
        nativeEyeHeight = 1920,
        supportedRefreshRates = listOf(60, 72, 80, 90),
        maxCpuLevel = 4,
        maxGpuLevel = 4
    );

    companion object {
        fun fromDeviceCode(device: String, model: String): QuestModel {
            val d = device.lowercase()
            val m = model.lowercase()
            return entries.firstOrNull { entry ->
                entry.codeNames.any { d.contains(it) }
            } ?: when {
                m.contains("quest 3s") -> QUEST_3S
                m.contains("quest 3") -> QUEST_3
                m.contains("quest pro") -> QUEST_PRO
                m.contains("quest 2") -> QUEST_2
                else -> UNKNOWN
            }
        }
    }
}

@Serializable
enum class CapabilityStatus {
    AVAILABLE,
    REQUIRES_ADB,
    REQUIRES_PERMISSION,
    NEEDS_VERIFICATION,
    UNSUPPORTED
}

@Serializable
data class CapabilityItem(
    val id: String,
    val title: String,
    val status: CapabilityStatus,
    val reason: String,
    val requiredAction: String? = null
)

@Serializable
enum class AdbConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    UNAUTHORIZED,
    ERROR
}

@Serializable
data class ControllerStatus(
    val hand: String, // "Left" / "Right"
    val model: String = "",
    val firmware: String = "",
    val batteryPercent: Int? = null,
    val connected: Boolean = false,
    val trackingStatus: String = "NONE",
    val serial: String = ""
)

@Serializable
data class DeviceStaticInfo(
    val questModel: QuestModel = QuestModel.UNKNOWN,
    val customDeviceName: String = "",
    val systemDeviceName: String = "",
    val androidVersion: String = "",
    val sdkInt: Int = 0,
    val firmwareBuild: String = "",
    val incrementalVersion: String = "",
    val securityPatch: String = "",
    val hardwareBoard: String = "",
    val socModel: String = "",
    val totalRamBytes: Long = 0L,
    val totalStorageBytes: Long = 0L
)

@Serializable
data class DeviceTelemetry(
    val timestampMs: Long = System.currentTimeMillis(),
    val uptimeSeconds: Long = 0L,
    val batteryPercent: Int = 0,
    val isCharging: Boolean = false,
    val chargeSource: String = "Battery",
    val batteryTempC: Float = 0f,
    val batteryVoltageMv: Int = 0,
    val batteryCurrentMa: Int = 0,
    val estimatedRemainingMinutes: Int? = null,
    val socTempC: Float = 0f,
    /** True only when the SoC thermal sysfs/ADB reading was actually available. */
    val socTempAvailable: Boolean = false,
    val thermalStatusCode: Int = 0,
    val thermalStatusLabel: String = "正常",
    val cpuUsagePercent: Float? = null,
    val cpuFreqMhz: Int = 0,
    val cpuLevel: Int? = null,
    val gpuUsagePercent: Float? = null,
    val gpuFreqMhz: Int? = null,
    val gpuLevel: Int? = null,
    val ramUsedBytes: Long = 0L,
    val ramTotalBytes: Long = 0L,
    val storageUsedBytes: Long = 0L,
    val storageTotalBytes: Long = 0L,
    val currentRefreshRateHz: Float = 72f,
    val renderWidth: Int = 0,
    val renderHeight: Int = 0,
    val fps: Float? = null,
    val frameTimeMs: Float? = null,
    val droppedFrames: Int = 0,
    val wifiConnected: Boolean = false,
    val wifiSsid: String = "",
    val ipAddress: String = "",
    val linkSpeedMbps: Int = 0,
    val rxBytesPerSec: Long = 0L,
    val txBytesPerSec: Long = 0L,
    val pingMs: Int? = null,
    val leftController: ControllerStatus = ControllerStatus("Left"),
    val rightController: ControllerStatus = ControllerStatus("Right"),
    val foregroundPackage: String = "",
    val foregroundAppLabel: String = "",
    val adbState: AdbConnectionState = AdbConnectionState.DISCONNECTED,
    val alerts: List<DeviceAlert> = emptyList()
)

@Serializable
data class DeviceAlert(
    val id: String,
    val severity: AlertSeverity,
    val title: String,
    val detail: String
)

@Serializable
enum class AlertSeverity { INFO, WARNING, CRITICAL }

@Serializable
data class PermissionStatusItem(
    val key: String,
    val title: String,
    val description: String,
    val granted: Boolean,
    val category: String // "Android", "Special", "ADB"
)


val DeviceTelemetry.cpuUsageLabel: String
    get() = cpuUsagePercent?.let { "${it.toInt()}%" } ?: "暂不可用"
