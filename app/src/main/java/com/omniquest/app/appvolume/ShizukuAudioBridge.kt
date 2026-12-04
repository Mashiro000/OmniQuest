package com.omniquest.app.appvolume

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.IBinder
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper

/**
 * 基于内置 Shizuku 的真实分应用音量控制桥：
 * - 通过 `ShizukuBinderWrapper(ServiceManager.getService("audio"))` 调用 `IAudioService.getActivePlaybackConfigurations()`
 * - 获取非匿名 `AudioPlaybackConfiguration` 的 `clientUid` / `piid` / `playerState` / `playerProxy`
 * - 直接调用 `PlayerProxy.setVolume(float)` 独立调节指定应用的相对音量（0.0f..1.0f）
 * - 辅以 `dumpsys audio` 解析与 `AudioManager` 输出设备探测作为诊断与兜底
 */
internal class ShizukuAudioBridge(
    private val context: Context,
    private val shizuku: ShizukuController,
    private val commandGateway: QuestCommandGateway
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val pm = context.packageManager

    private data class BoundPlayer(
        val info: ActivePlayerInfo,
        val proxy: Any?
    )

    @Volatile
    private var lastBoundPlayers: List<BoundPlayer> = emptyList()

    @Volatile
    var audioBinderReady: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    fun isShizukuConnected(): Boolean = shizuku.status.value.connected || commandGateway.isConnected

    fun getSystemMediaVolumePercent(): Int {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return ((cur.toFloat() / max) * 100f).toInt().coerceIn(0, 100)
    }

    fun setSystemMediaVolumePercent(percent: Int) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = ((percent.coerceIn(0, 100) / 100f) * max).toInt().coerceIn(0, max)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }

    fun queryOutputDevices(): List<AudioOutputDeviceInfo> {
        val raw = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrDefault(emptyArray())
        val list = mutableListOf<AudioOutputDeviceInfo>()
        var hasBt = false
        var hasWired = false

        for (dev in raw) {
            when (dev.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                    hasBt = true
                    val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) dev.address.orEmpty() else ""
                    val id = "bt_${addr.ifBlank { dev.productName.toString() }}"
                    if (list.none { it.id == id }) {
                        list += AudioOutputDeviceInfo(
                            id = id,
                            name = dev.productName?.toString()?.ifBlank { "蓝牙音频设备" } ?: "蓝牙音频设备",
                            typeLabel = "蓝牙音频",
                            isBluetooth = true,
                            isActive = true
                        )
                    }
                }
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE -> {
                    hasWired = true
                    val isUsb = dev.type == AudioDeviceInfo.TYPE_USB_HEADSET || dev.type == AudioDeviceInfo.TYPE_USB_DEVICE
                    val id = if (isUsb) "usb_${dev.productName}" else "wired_headset"
                    if (list.none { it.id == id }) {
                        list += AudioOutputDeviceInfo(
                            id = id,
                            name = dev.productName?.toString()?.ifBlank { if (isUsb) "USB 耳机" else "有线耳机" } ?: "有线耳机",
                            typeLabel = if (isUsb) "USB 音频" else "有线耳机",
                            isWired = true,
                            isActive = !hasBt
                        )
                    }
                }
            }
        }
        // 本机扬声器始终作为基础输出设备存在
        list += AudioOutputDeviceInfo(
            id = "speaker",
            name = "本机扬声器",
            typeLabel = "本机扬声器",
            isActive = !hasBt && !hasWired
        )
        return list
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    suspend fun queryActivePlayers(): List<ActivePlayerInfo> = withContext(Dispatchers.IO) {
        // 优先走 Shizuku Binder 直连 IAudioService（可拿到真实 PlayerProxy）
        if (Shizuku.pingBinder()) {
            val binderResult = runCatching {
                val smClass = Class.forName("android.os.ServiceManager")
                val rawBinder = smClass.getMethod("getService", String::class.java)
                    .invoke(null, Context.AUDIO_SERVICE) as? IBinder
                    ?: error("无法获取系统 audio Binder")
                val wrapped = ShizukuBinderWrapper(rawBinder)
                val stubClass = Class.forName("android.media.IAudioService\$Stub")
                val audioService = stubClass.getMethod("asInterface", IBinder::class.java)
                    .invoke(null, wrapped) ?: error("IAudioService.asInterface 返回空")

                @Suppress("UNCHECKED_CAST")
                val configs = audioService.javaClass
                    .getMethod("getActivePlaybackConfigurations")
                    .invoke(audioService) as? List<AudioPlaybackConfiguration>
                    ?: emptyList()

                val bound = configs.mapNotNull { cfg ->
                    val uid = runCatching { cfg.javaClass.getMethod("getClientUid").invoke(cfg) as Int }.getOrDefault(-1)
                    if (uid <= 0) return@mapNotNull null
                    val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: "uid:$uid"
                    val piid = runCatching { cfg.javaClass.getMethod("getPlayerInterfaceId").invoke(cfg) as Int }.getOrDefault(0)
                    val state = runCatching { cfg.javaClass.getMethod("getPlayerState").invoke(cfg) as Int }.getOrDefault(0)
                    val typeInt = runCatching { cfg.javaClass.getMethod("getPlayerType").invoke(cfg) as Int }.getOrDefault(-1)
                    val proxy = runCatching { cfg.javaClass.getMethod("getPlayerProxy").invoke(cfg) }.getOrNull()

                    val info = ActivePlayerInfo(
                        piid = piid,
                        uid = uid,
                        packageName = pkg,
                        playerType = playerTypeName(typeInt),
                        stateLabel = playerStateName(state),
                        isPlaying = state == 2, // PLAYER_STATE_STARTED == 2
                        hasControlProxy = proxy != null
                    )
                    BoundPlayer(info, proxy)
                }
                audioBinderReady = true
                lastError = null
                lastBoundPlayers = bound
                bound.map { it.info }
            }
            if (binderResult.isSuccess) {
                return@withContext binderResult.getOrDefault(emptyList())
            } else {
                audioBinderReady = false
                lastError = binderResult.exceptionOrNull()?.message
            }
        }

        // 兜底：通过 dumpsys audio 识别正在播放的应用（仅观察，无法直接调 PlayerProxy）
        if (isShizukuConnected()) {
            val raw = runShell("dumpsys audio | grep 'AudioPlaybackConfiguration piid:'").getOrDefault("")
            val regex = Regex("""piid:(\d+).*?type:(\S+)\s+u/pid:(\d+)/\d+\s+state:(\w+)""")
            val parsed = regex.findAll(raw).mapNotNull { m ->
                val piid = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val type = m.groupValues[2].substringAfterLast('.')
                val uid = m.groupValues[3].toIntOrNull() ?: return@mapNotNull null
                val state = m.groupValues[4]
                val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: "uid:$uid"
                ActivePlayerInfo(
                    piid = piid,
                    uid = uid,
                    packageName = pkg,
                    playerType = type,
                    stateLabel = state,
                    isPlaying = state.equals("started", true),
                    hasControlProxy = false
                )
            }.toList()
            lastBoundPlayers = parsed.map { BoundPlayer(it, null) }
            return@withContext parsed
        }

        audioBinderReady = false
        lastBoundPlayers = emptyList()
        emptyList()
    }

    /**
     * 对指定包名的所有活跃播放器下发相对音量（0..100）。
     * 返回实际执行状态与详情说明。
     */
    suspend fun applyVolumeForPackage(packageName: String, volumePercent: Int): Pair<VolumeApplyStatus, String> =
        withContext(Dispatchers.IO) {
            if (!isShizukuConnected()) {
                return@withContext VolumeApplyStatus.WAITING_SERVICE to "Shizuku 服务未连接"
            }
            val fraction = (volumePercent.coerceIn(0, 100) / 100f)
            val targets = lastBoundPlayers.filter { it.info.packageName == packageName }
            if (targets.isEmpty()) {
                return@withContext VolumeApplyStatus.ON_PLAYBACK to "应用当前未播放，将在发声时自动应用"
            }

            var appliedCount = 0
            var failReason: String? = null
            for (bp in targets) {
                val proxy = bp.proxy ?: continue
                val res = runCatching {
                    val setVol = proxy.javaClass.getMethod("setVolume", Float::class.javaPrimitiveType)
                    setVol.invoke(proxy, fraction)
                }
                if (res.isSuccess) {
                    appliedCount++
                } else {
                    failReason = res.exceptionOrNull()?.cause?.message ?: res.exceptionOrNull()?.message
                }
            }

            when {
                appliedCount > 0 -> VolumeApplyStatus.APPLIED to "已向 $appliedCount 个播放器发送 ${volumePercent}%"
                targets.all { it.proxy == null } -> VolumeApplyStatus.UNAVAILABLE to "当前播放器未暴露控制句柄（仅观察模式）"
                else -> VolumeApplyStatus.UNAVAILABLE to (failReason ?: "播放器拒绝了音量控制请求")
            }
        }

    private suspend fun runShell(cmd: String): Result<String> {
        if (shizuku.status.value.connected) {
            val r = shizuku.runShell(cmd)
            if (r.isSuccess) return r
        }
        return commandGateway.runShell(cmd, source = "APP_VOLUME")
    }

    private fun playerTypeName(type: Int): String = when (type) {
        1 -> "AudioTrack"
        2 -> "MediaPlayer"
        3 -> "SoundPool"
        11 -> "OpenSL ES"
        12 -> "OpenSL ES AudioPlayer"
        13 -> "AAudio"
        else -> "Player#$type"
    }

    private fun playerStateName(state: Int): String = when (state) {
        0 -> "已释放"
        1 -> "空闲"
        2 -> "播放中"
        3 -> "已暂停"
        4 -> "已停止"
        else -> "状态#$state"
    }
}
