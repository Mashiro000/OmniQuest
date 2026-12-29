package com.omniquest.app.phonecast

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

internal data class DiscoveredMacHost(
    val serviceName: String,
    val hostId: String = "",
    val host: String,
    val port: Int,
    val os: String = "macos",
    val osVersion: String = "",
    val displayName: String = serviceName
)

internal data class SavedDesktopHost(
    val hostId: String,
    val hostName: String,
    val os: String,
    val host: String,
    val port: Int,
    val token: String
)

internal data class RemoteDisplayInfo(
    val id: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Int,
    val isMain: Boolean,
    val isVirtual: Boolean
)

internal data class RemoteWindowInfo(
    val windowId: Int,
    val pid: Int,
    val bundleId: String,
    val appName: String,
    val title: String,
    val width: Int,
    val height: Int,
    val iconBase64: String = ""
)

internal data class RemoteInstalledApp(
    val bundleId: String,
    val name: String,
    val path: String,
    val iconBase64: String = ""
)

internal data class DesktopCastSettings(
    val viewOnly: Boolean = false,
    val pcInputToQuest: Boolean = false,    // PC mouse crosses edge into Quest
    val pcInputEdge: String = "any",        // any (all 4 borders), right, left, top, bottom
    val playbackVolume: Int = 100,
    val displayFormat: String = "auto",
    val resolutionPreset: String = "auto",  // auto, native, 4k, 1440p, 1080p, 720p, custom
    val customWidth: Int = 2560,            // 640..3840 (even)
    val customHeight: Int = 1440,           // 480..2160 (even)
    val fps: Int = 60,                      // 30, 60, 90, 120
    val codec: String = "hevc",             // hevc, h264
    val bitrateMbps: Int = 24,              // 4..40 (overridden when resolutionPreset == "auto")
    val showCursor: Boolean = true,
    val audioMode: String = "headset",      // headset (default), both, computer
    val autoEnableQuestMic: Boolean = false,
    val fillWindow: Boolean = false,
    val screenCornerDp: Int = 24,           // 0..48 dp frameless screen corner radius
    val showStatsHud: Boolean = true,
    val trackpadMode: Boolean = false,
    val scrollSpeed: Float = 1.0f,
    val naturalScroll: Boolean = true,
    val selectedDisplayId: Int = 0
) {
    val formatRatio: Float? get() = when (displayFormat) {
        "ultra" -> 21f / 9
        "wide" -> 16f / 9
        "standard" -> 4f / 3
        "portrait" -> 9f / 16
        else -> null
    }

    fun virtualDimensions(): Pair<Int, Int> {
        val base = resolveMaxDimensions().takeIf { it.first > 0 } ?: (1920 to 1080)
        val ratio = formatRatio ?: return base
        val height = minOf(if (ratio < 1) base.first else base.second, 2160, (3840 / ratio).toInt()) and -2
        return ((height * ratio).toInt() and -2) to height
    }

    fun resolveMaxDimensions(): Pair<Int, Int> = when (resolutionPreset) {
        "720p" -> 1280 to 720
        "1080p" -> 1920 to 1080
        "1440p" -> 2560 to 1440
        "4k" -> 3840 to 2160
        "native", "auto" -> 0 to 0
        "custom" -> (customWidth.coerceIn(640, 3840) and 1.inv()) to (customHeight.coerceIn(480, 2160) and 1.inv())
        else -> 0 to 0
    }

    fun resolveAutoClarity(lanMbps: Int, rttMs: Int): Triple<Int, Int, Int> {
        val lowLatency = rttMs == 0 || rttMs <= 15
        val medLatency = rttMs == 0 || rttMs <= 28
        return when {
            lanMbps >= 400 && lowLatency -> Triple(0, 0, 32)
            lanMbps == 0 && lowLatency -> Triple(0, 0, 28)
            (lanMbps >= 150 || lanMbps == 0) && medLatency -> Triple(2560, 1600, 22)
            else -> Triple(1920, 1200, 14)
        }
    }

    fun autoClarityLabel(lanMbps: Int, rttMs: Int): String {
        val (w, _, mbps) = resolveAutoClarity(lanMbps, rttMs)
        val tier = when (w) {
            0 -> "原画超清"
            2560 -> "2K 高清"
            else -> "1080p 流畅"
        }
        return if (lanMbps > 0) "内网 ${lanMbps}Mbps → $tier (${mbps}M)" else "$tier (${mbps}M)"
    }
}

internal data class ActiveDesktopCast(
    val slot: Int = 0,
    val host: String,
    val streamPort: Int,
    val width: Int,
    val height: Int,
    val fps: Int,
    val codec: String = "hevc",
    val audioEnabled: Boolean = true,
    val audioMode: String = "headset",
    val displayId: Int = 0,
    val windowId: Int = 0,
    val displayName: String = "Mac 桌面"
)

internal data class MacCompanionState(
    val scanning: Boolean = false,
    val discoveredHosts: List<DiscoveredMacHost> = emptyList(),
    val savedHosts: List<SavedDesktopHost> = emptyList(),
    val settings: DesktopCastSettings = DesktopCastSettings(),
    val displays: List<RemoteDisplayInfo> = emptyList(),
    val windows: List<RemoteWindowInfo> = emptyList(),
    val installedApps: List<RemoteInstalledApp> = emptyList(),
    val pinnedBundleIds: Set<String> = emptySet(),
    val virtualDisplayActive: Boolean = false,
    val virtualScreenSlots: Map<Int, Int> = emptyMap(), // slot (1|2) -> Mac CGDirectDisplayID
    val creatingSubScreen: Boolean = false,
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val connectedHostId: String = "",
    val connectedHostName: String = "",
    val connectedOs: String = "macos",
    val connectedAddress: String = "",
    val connectedPort: Int = 45880,
    val osVersion: String = "",
    val screenRecordingGranted: Boolean = false,
    val accessibilityGranted: Boolean = false,
    val isElevated: Boolean = false,
    val canCastDesktop: Boolean = false,
    val activeCasts: Map<Int, ActiveDesktopCast> = emptyMap(),
    val startingCast: Boolean = false,
    val rttMs: Int = 0,
    val lanLinkSpeedMbps: Int = 0,
    val pcInputActiveOnQuest: Boolean = false,
    val micUploadActive: Boolean = false,
    val micOutputDevice: String = "",
    val micHasVirtualDriver: Boolean = false,
    val needsRepairHost: String? = null,
    val needsRepairPort: Int = 45880,
    val statusText: String = "未连接电脑小帮手",
    val lastNotice: String? = null,
    val lastError: String? = null
) {
    val activeCast: ActiveDesktopCast? get() = activeCasts[0]
}

internal object MacCompanionClient {
    private const val SERVICE_TYPE = "_omniquest-pc._tcp."
    private const val DEFAULT_PORT = 45880
    private const val DISCOVERY_UDP_PORT = 45881
    private const val PREFS_NAME = "omnilink_desktop_companion"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_SAVED_HOSTS = "saved_hosts_json"
    private const val KEY_SETTINGS = "cast_settings_json"
    private const val KEY_PINNED_APPS = "pinned_bundle_ids"

    private data class PendingPointerMove(
        val slot: Int,
        val x: Float,
        val y: Float,
        val button: Int,
        val dx: Float,
        val dy: Float,
        val relative: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MacCompanionState())
    val state: StateFlow<MacCompanionState> = _state.asStateFlow()

    @Volatile private var initialized = false
    @Volatile private var appContext: Context? = null
    @Volatile private var deviceId: String = ""
    @Volatile private var nsdManager: NsdManager? = null
    @Volatile private var discoveryListener: NsdManager.DiscoveryListener? = null
    @Volatile private var udpProbeJob: Job? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var connectionJob: Job? = null
    @Volatile private var pointerFlushJob: Job? = null
    @Volatile private var pingJob: Job? = null
    @Volatile private var activeToken: String = ""

    private val pendingMove = AtomicReference<PendingPointerMove?>(null)
    private val pendingLaunchSlots = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    fun ensureInit(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            appContext = app
            nsdManager = app.getSystemService(Context.NSD_SERVICE) as? NsdManager
            val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedId = prefs.getString(KEY_DEVICE_ID, "").orEmpty()
            deviceId = if (savedId.isNotBlank()) savedId else UUID.randomUUID().toString().also {
                prefs.edit().putString(KEY_DEVICE_ID, it).apply()
            }
            val savedHosts = loadSavedHosts(prefs.getString(KEY_SAVED_HOSTS, null))
            val loadedSettings = loadSettings(prefs.getString(KEY_SETTINGS, null))
            val pinned = prefs.getStringSet(KEY_PINNED_APPS, emptySet()).orEmpty().toSet()
            _state.update { it.copy(savedHosts = savedHosts, settings = loadedSettings, pinnedBundleIds = pinned) }
            initialized = true
        }
    }

    fun updateSettings(restartCastIfActive: Boolean = false, transform: (DesktopCastSettings) -> DesktopCastSettings) {
        val next = transform(_state.value.settings)
        _state.update { it.copy(settings = next) }
        persistSettings(next)
        if (restartCastIfActive && _state.value.activeCast != null && _state.value.connected) {
            startDesktopCast(windowId = _state.value.activeCast?.windowId ?: 0)
        }
    }

    fun updateAudioMode(mode: String) {
        val normalized = if (mode in setOf("headset", "both", "computer")) mode else "headset"
        val prev = _state.value.settings.audioMode
        updateSettings(restartCastIfActive = false) { it.copy(audioMode = normalized) }
        val active = _state.value.activeCast
        if (active != null && _state.value.connected) {
            // If switching from "computer" (no audio stream) to "headset"/"both", restart stream to enable SCStream audio capture
            if (prev == "computer" && normalized != "computer") {
                startDesktopCast()
            } else {
                val out = writer ?: return
                scope.launch {
                    runCatching {
                        sendRaw(out, JSONObject().put("type", "set_audio_mode").put("audioMode", normalized))
                    }
                }
                _state.update { cur ->
                    val updated = cur.activeCasts[0]?.copy(audioMode = normalized, audioEnabled = normalized != "computer")
                    if (updated != null) cur.copy(activeCasts = cur.activeCasts + (0 to updated)) else cur
                }
            }
        }
    }

    fun currentAuthCredentials(): Pair<String, String>? {
        val id = deviceId
        val tok = activeToken
        return if (id.isNotBlank() && tok.isNotBlank()) id to tok else null
    }

    fun findSavedFor(discovered: DiscoveredMacHost): SavedDesktopHost? {
        val saved = _state.value.savedHosts
        if (discovered.hostId.isNotBlank()) {
            saved.firstOrNull { it.hostId == discovered.hostId }?.let { return it }
        }
        return saved.firstOrNull { it.host == discovered.host && it.port == discovered.port }
    }

    fun startDiscovery(context: Context) {
        ensureInit(context)
        stopDiscovery()
        _state.update { it.copy(scanning = true, lastError = null) }

        val mgr = nsdManager
        if (mgr != null) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _state.update { it.copy(scanning = true) }
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    if (!service.serviceType.contains("_omniquest-pc._tcp")) return
                    runCatching {
                        mgr.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit

                            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                                val attrs = serviceInfo.attributes
                                val txtIp = attrs?.get("ip")?.let { String(it, Charsets.UTF_8) }?.trim()
                                val candidates = buildList {
                                    if (!txtIp.isNullOrBlank()) add(txtIp)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                        serviceInfo.hostAddresses.forEach { addr ->
                                            if (addr is Inet4Address) addr.hostAddress?.let { add(it) }
                                        }
                                    }
                                    serviceInfo.host?.hostAddress?.let { add(it) }
                                }
                                val host = pickBestLanIpv4(candidates) ?: return
                                val port = serviceInfo.port.takeIf { it > 0 } ?: DEFAULT_PORT
                                val displayName = attrs?.get("name")?.let { String(it, Charsets.UTF_8) }
                                    ?.takeIf { it.isNotBlank() } ?: serviceInfo.serviceName
                                val os = attrs?.get("os")?.let { String(it, Charsets.UTF_8) }
                                    ?.takeIf { it.isNotBlank() } ?: "macos"
                                val hostId = attrs?.get("hostId")?.let { String(it, Charsets.UTF_8) }.orEmpty()
                                upsertDiscovered(
                                    DiscoveredMacHost(
                                        serviceName = serviceInfo.serviceName,
                                        hostId = hostId,
                                        host = host,
                                        port = port,
                                        os = os,
                                        displayName = displayName
                                    )
                                )
                            }
                        })
                    }
                }

                override fun onServiceLost(service: NsdServiceInfo) {
                    _state.update { cur ->
                        cur.copy(discoveredHosts = cur.discoveredHosts.filterNot { it.serviceName == service.serviceName })
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            }
            discoveryListener = listener
            runCatching {
                mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            }.onFailure {
                discoveryListener = null
            }
        }

        udpProbeJob = scope.launch {
            runUdpDiscoveryBurst()
        }
    }

    private suspend fun runUdpDiscoveryBurst() {
        var udp: DatagramSocket? = null
        try {
            udp = DatagramSocket()
            udp.broadcast = true
            udp.soTimeout = 700
            val probeBytes = JSONObject().put("type", "discover").toString().toByteArray(Charsets.UTF_8)
            val broadcastTargets = buildSet {
                add(InetAddress.getByName("255.255.255.255"))
                detectLocalBroadcastAddresses().forEach { add(it) }
            }

            repeat(3) { attempt ->
                broadcastTargets.forEach { target ->
                    runCatching {
                        udp.send(DatagramPacket(probeBytes, probeBytes.size, target, DISCOVERY_UDP_PORT))
                    }
                }
                val deadline = System.currentTimeMillis() + 900L
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        udp.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val obj = runCatching { JSONObject(text) }.getOrNull() ?: continue
                        if (obj.optString("type") != "announce") continue
                        val senderHost = packet.address?.hostAddress.orEmpty()
                        val payloadIp = obj.optString("ip", "").trim()
                        val bestHost = pickBestLanIpv4(listOf(senderHost, payloadIp)) ?: continue
                        val port = obj.optInt("port", DEFAULT_PORT).takeIf { it > 0 } ?: DEFAULT_PORT
                        val hostName = obj.optString("hostName", bestHost)
                        val hostId = obj.optString("hostId", "")
                        val os = obj.optString("os", "windows")
                        val osVersion = obj.optString("osVersion", "")
                        upsertDiscovered(
                            DiscoveredMacHost(
                                serviceName = hostName,
                                hostId = hostId,
                                host = bestHost,
                                port = port,
                                os = os,
                                osVersion = osVersion,
                                displayName = hostName
                            )
                        )
                    } catch (_: Exception) {
                        break
                    }
                }
                if (attempt < 2) delay(300)
            }
        } catch (_: Exception) {
        } finally {
            runCatching { udp?.close() }
            if (discoveryListener == null) {
                _state.update { it.copy(scanning = false) }
            }
        }
    }

    private fun isValidRoutableIpv4(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        if (parts.any { it.toIntOrNull() !in 0..255 }) return false
        if (ip.startsWith("127.") || ip.startsWith("169.254.") || ip.startsWith("0.")) return false
        return true
    }

    private fun detectLocalIpv4Prefixes(): Set<String> {
        val prefixes = mutableSetOf<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        val dot = ip.lastIndexOf('.')
                        if (dot > 0) prefixes += ip.substring(0, dot + 1)
                    }
                }
            }
        }
        return prefixes
    }

    private fun detectLocalBroadcastAddresses(): List<InetAddress> {
        val result = mutableListOf<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                iface.interfaceAddresses.forEach { ia ->
                    val addr = ia.address
                    val bcast = ia.broadcast
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress && bcast != null) {
                        result += bcast
                    }
                }
            }
        }
        return result
    }

    private fun pickBestLanIpv4(candidates: List<String>): String? {
        val valid = candidates.map { it.trim() }.filter(::isValidRoutableIpv4).distinct()
        if (valid.isEmpty()) return null
        val localPrefixes = detectLocalIpv4Prefixes()
        return valid.firstOrNull { ip -> localPrefixes.any { ip.startsWith(it) } } ?: valid.first()
    }

    private fun upsertDiscovered(item: DiscoveredMacHost) {
        if (!isValidRoutableIpv4(item.host)) return
        _state.update { cur ->
            val filtered = cur.discoveredHosts.filterNot { existing ->
                (item.hostId.isNotBlank() && existing.hostId == item.hostId) ||
                    (existing.host == item.host && existing.port == item.port)
            }
            cur.copy(discoveredHosts = filtered + item)
        }
    }

    fun stopDiscovery() {
        udpProbeJob?.cancel()
        udpProbeJob = null
        val mgr = nsdManager
        val listener = discoveryListener
        discoveryListener = null
        if (mgr != null && listener != null) {
            runCatching { mgr.stopServiceDiscovery(listener) }
        }
        _state.update { it.copy(scanning = false) }
    }

    fun pair(context: Context, host: String, port: Int, code: String) {
        ensureInit(context)
        val trimmedHost = host.trim()
        val trimmedCode = code.trim()
        if (trimmedHost.isEmpty()) {
            _state.update { it.copy(lastError = "请输入电脑局域网 IP 地址") }
            return
        }
        if (trimmedCode.length != 6 || !trimmedCode.all { it.isDigit() }) {
            _state.update { it.copy(lastError = "请输入 6 位数字配对码") }
            return
        }

        openSession(
            host = trimmedHost,
            port = port,
            statusLabel = "正在配对 $trimmedHost:$port…",
            handshake = JSONObject()
                .put("type", "pair")
                .put("code", trimmedCode)
                .put("deviceId", deviceId)
                .put("deviceName", Build.MODEL?.takeIf { it.isNotBlank() } ?: "Meta Quest")
                .put("protocolVersion", 1),
            pendingToken = ""
        )
    }

    fun connectWithSavedToken(context: Context, saved: SavedDesktopHost, overrideHost: String? = null, overridePort: Int? = null) {
        ensureInit(context)
        val targetHost = (overrideHost ?: saved.host).trim()
        val targetPort = overridePort ?: saved.port
        openSession(
            host = targetHost,
            port = targetPort,
            statusLabel = "正在免码重连 ${saved.hostName}…",
            handshake = JSONObject()
                .put("type", "auth")
                .put("deviceId", deviceId)
                .put("token", saved.token)
                .put("deviceName", Build.MODEL?.takeIf { it.isNotBlank() } ?: "Meta Quest")
                .put("protocolVersion", 1),
            pendingToken = saved.token
        )
    }

    private fun openSession(
        host: String,
        port: Int,
        statusLabel: String,
        handshake: JSONObject,
        pendingToken: String
    ) {
        disconnect()
        activeToken = pendingToken
        _state.update {
            it.copy(
                connecting = true,
                connected = false,
                needsRepairHost = null,
                lastError = null,
                lastNotice = null,
                statusText = statusLabel
            )
        }

        connectionJob = scope.launch {
            var localSocket: Socket? = null
            try {
                localSocket = Socket()
                localSocket.connect(InetSocketAddress(host, port), 5_000)
                localSocket.tcpNoDelay = true
                localSocket.soTimeout = 6_000
                socket = localSocket
                val out = BufferedWriter(OutputStreamWriter(localSocket.getOutputStream(), Charsets.UTF_8))
                writer = out

                sendRaw(out, handshake)

                val reader = BufferedReader(InputStreamReader(localSocket.getInputStream(), Charsets.UTF_8))
                var handshakeDone = false
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    if (!handshakeDone) {
                        handshakeDone = true
                        runCatching { localSocket.soTimeout = 0 }
                        startAuxiliaryLoops()
                    }
                    handleIncoming(line, host, port)
                }

                if (_state.value.connected) {
                    _state.update {
                        it.copy(
                            connected = false,
                            connecting = false,
                            activeCasts = emptyMap(),
                            virtualScreenSlots = emptyMap(),
                            creatingSubScreen = false,
                            startingCast = false,
                            statusText = "与电脑小帮手的连接已断开"
                        )
                    }
                } else if (!handshakeDone) {
                    _state.update {
                        it.copy(
                            connecting = false,
                            connected = false,
                            lastError = "电脑小帮手未响应配对请求，请确认电脑端已重启为最新版本",
                            statusText = "配对失败"
                        )
                    }
                }
            } catch (_: java.net.SocketTimeoutException) {
                if (socket === localSocket || socket == null) {
                    _state.update {
                        it.copy(
                            connecting = false,
                            connected = false,
                            activeCasts = emptyMap(),
                            virtualScreenSlots = emptyMap(),
                            creatingSubScreen = false,
                            startingCast = false,
                            lastError = "连接或配对超时，请确认小帮手已更新并重启，且已开启局域网广播",
                            statusText = "连接超时"
                        )
                    }
                }
            } catch (e: Exception) {
                if (socket === localSocket || socket == null) {
                    _state.update {
                        it.copy(
                            connecting = false,
                            connected = false,
                            activeCasts = emptyMap(),
                            virtualScreenSlots = emptyMap(),
                            creatingSubScreen = false,
                            startingCast = false,
                            lastError = e.message ?: "无法连接到电脑小帮手",
                            statusText = "连接失败"
                        )
                    }
                }
            } finally {
                stopAuxiliaryLoops()
                runCatching { localSocket?.close() }
                if (socket === localSocket) {
                    socket = null
                    writer = null
                }
            }
        }
    }

    private fun startAuxiliaryLoops() {
        stopAuxiliaryLoops()
        // 120Hz conflated pointer move sender (eliminates TCP packet flooding & lag)
        pointerFlushJob = scope.launch {
            while (isActive) {
                val move = pendingMove.getAndSet(null)
                val out = writer
                if (move != null && out != null) {
                    runCatching {
                        sendRaw(
                            out,
                            JSONObject()
                                .put("type", "pointer")
                                .put("slot", move.slot)
                                .put("action", "move")
                                .put("x", move.x.toDouble())
                                .put("y", move.y.toDouble())
                                .put("button", move.button)
                                .put("dx", move.dx.toDouble())
                                .put("dy", move.dy.toDouble())
                                .put("relative", move.relative)
                        )
                    }
                }
                delay(8L)
            }
        }
        // Periodic RTT ping (2s)
        pingJob = scope.launch {
            while (isActive) {
                val out = writer
                if (out != null && _state.value.connected) {
                    runCatching {
                        sendRaw(out, JSONObject().put("type", "ping").put("t", System.currentTimeMillis()))
                    }
                }
                delay(2_000L)
            }
        }
    }

    private fun stopAuxiliaryLoops() {
        pointerFlushJob?.cancel()
        pointerFlushJob = null
        pingJob?.cancel()
        pingJob = null
        pendingMove.set(null)
    }

    private fun handleIncoming(line: String, host: String, port: Int) {
        val obj = runCatching { JSONObject(line) }.getOrNull() ?: return
        when (obj.optString("type")) {
            "pong" -> {
                val sent = obj.optLong("t", 0L)
                if (sent > 0L) {
                    val rtt = (System.currentTimeMillis() - sent).coerceIn(0L, 9999L).toInt()
                    val lanSpeed = detectLanLinkSpeedMbps()
                    _state.update { it.copy(rttMs = rtt, lanLinkSpeedMbps = if (lanSpeed > 0) lanSpeed else it.lanLinkSpeedMbps) }
                }
            }

            "pair_result" -> {
                val ok = obj.optBoolean("ok", false)
                val msg = obj.optString("message", if (ok) "配对成功" else "配对失败")
                if (ok) {
                    val hostId = obj.optString("hostId", "$host:$port")
                    val name = obj.optString("hostName", host)
                    val os = obj.optString("os", "macos")
                    val osVer = obj.optString("osVersion", os)
                    val token = obj.optString("token", "")
                    if (token.isNotBlank()) {
                        activeToken = token
                        upsertSavedHost(SavedDesktopHost(hostId, name, os, host, port, token))
                    }
                    _state.update {
                        it.copy(
                            connecting = false,
                            connected = true,
                            connectedHostId = hostId,
                            connectedHostName = name,
                            connectedOs = os,
                            connectedAddress = host,
                            connectedPort = port,
                            osVersion = osVer,
                            screenRecordingGranted = obj.optBoolean("screenRecordingGranted", false),
                            accessibilityGranted = obj.optBoolean("accessibilityGranted", false),
                            isElevated = obj.optBoolean("isElevated", false),
                            canCastDesktop = obj.optBoolean("canCastDesktop", os == "macos"),
                            virtualDisplayActive = obj.optBoolean("virtualDisplayActive", false),
                            needsRepairHost = null,
                            lastError = null,
                            statusText = "首次配对成功（后续将自动免码连接）"
                        )
                    }
                    stopDiscovery()
                    if (_state.value.settings.pcInputToQuest) {
                        setPcInput(true, _state.value.settings.pcInputEdge)
                    }
                    if (_state.value.settings.autoEnableQuestMic) {
                        appContext?.let { ctx ->
                            if (QuestMicStreamer.hasRecordPermission(ctx)) startMicUpload(ctx)
                        }
                    }
                } else {
                    _state.update {
                        it.copy(
                            connecting = false,
                            connected = false,
                            lastError = msg,
                            statusText = "配对失败"
                        )
                    }
                    disconnect(keepError = true)
                }
            }

            "auth_result" -> {
                val ok = obj.optBoolean("ok", false)
                val msg = obj.optString("message", if (ok) "免码重连成功" else "配对凭证已失效")
                if (ok) {
                    val hostId = obj.optString("hostId", "$host:$port")
                    val name = obj.optString("hostName", host)
                    val os = obj.optString("os", "macos")
                    val osVer = obj.optString("osVersion", os)
                    if (activeToken.isNotBlank()) {
                        upsertSavedHost(SavedDesktopHost(hostId, name, os, host, port, activeToken))
                    }
                    _state.update {
                        it.copy(
                            connecting = false,
                            connected = true,
                            connectedHostId = hostId,
                            connectedHostName = name,
                            connectedOs = os,
                            connectedAddress = host,
                            connectedPort = port,
                            osVersion = osVer,
                            screenRecordingGranted = obj.optBoolean("screenRecordingGranted", false),
                            accessibilityGranted = obj.optBoolean("accessibilityGranted", false),
                            isElevated = obj.optBoolean("isElevated", false),
                            canCastDesktop = obj.optBoolean("canCastDesktop", os == "macos"),
                            virtualDisplayActive = obj.optBoolean("virtualDisplayActive", false),
                            needsRepairHost = null,
                            lastError = null,
                            statusText = "已免码连接"
                        )
                    }
                    stopDiscovery()
                    if (_state.value.settings.pcInputToQuest) {
                        setPcInput(true, _state.value.settings.pcInputEdge)
                    }
                    if (_state.value.settings.autoEnableQuestMic) {
                        appContext?.let { ctx ->
                            if (QuestMicStreamer.hasRecordPermission(ctx)) startMicUpload(ctx)
                        }
                    }
                } else {
                    removeSavedHostByAddress(host, port)
                    _state.update {
                        it.copy(
                            connecting = false,
                            connected = false,
                            needsRepairHost = host,
                            needsRepairPort = port,
                            lastError = msg,
                            statusText = "需要重新配对"
                        )
                    }
                    disconnect(keepError = true)
                }
            }

            "status" -> {
                val hostId = obj.optString("hostId", _state.value.connectedHostId)
                val name = obj.optString("hostName", _state.value.connectedHostName.ifBlank { host })
                val os = obj.optString("os", _state.value.connectedOs)
                val osVer = obj.optString("osVersion", _state.value.osVersion)
                _state.update {
                    it.copy(
                        connected = true,
                        connecting = false,
                        connectedHostId = hostId,
                        connectedHostName = name,
                        connectedOs = os,
                        connectedAddress = host,
                        connectedPort = port,
                        osVersion = osVer,
                        screenRecordingGranted = obj.optBoolean("screenRecordingGranted", false),
                        accessibilityGranted = obj.optBoolean("accessibilityGranted", false),
                        isElevated = obj.optBoolean("isElevated", false),
                        canCastDesktop = obj.optBoolean("canCastDesktop", os == "macos"),
                        virtualDisplayActive = obj.optBoolean("virtualDisplayActive", it.virtualDisplayActive),
                        statusText = "已同步状态"
                    )
                }
            }

            "displays_result" -> {
                val arr = obj.optJSONArray("displays")
                val parsed = buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val d = arr.optJSONObject(i) ?: continue
                            add(
                                RemoteDisplayInfo(
                                    id = d.optInt("id", 0),
                                    name = d.optString("name", "显示器 ${i + 1}"),
                                    width = d.optInt("width", 1920),
                                    height = d.optInt("height", 1080),
                                    physicalWidth = d.optInt("physicalWidth", d.optInt("width", 1920)),
                                    physicalHeight = d.optInt("physicalHeight", d.optInt("height", 1080)),
                                    refreshRate = d.optInt("refreshRate", 60),
                                    isMain = d.optBoolean("isMain", false),
                                    isVirtual = d.optBoolean("isVirtual", false)
                                )
                            )
                        }
                    }
                }
                val virtActive = obj.optBoolean("virtualDisplayActive", false)
                val slotsObj = obj.optJSONObject("virtualDisplaySlots")
                val parsedSlots = buildMap {
                    if (slotsObj != null) {
                        val keys = slotsObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val slotNum = k.toIntOrNull() ?: continue
                            val dispId = slotsObj.optInt(k, 0)
                            if ((slotNum == 1 || slotNum == 2) && dispId > 0) {
                                put(slotNum, dispId)
                            }
                        }
                    }
                }
                val msg = obj.optString("message", "").takeIf { it.isNotBlank() }
                _state.update { cur ->
                    val nextSettings = if (cur.settings.selectedDisplayId != 0 && parsed.none { it.id == cur.settings.selectedDisplayId }) {
                        cur.settings.copy(selectedDisplayId = 0)
                    } else cur.settings
                    cur.copy(
                        displays = parsed,
                        virtualDisplayActive = parsedSlots.isNotEmpty() || virtActive,
                        virtualScreenSlots = parsedSlots,
                        settings = nextSettings,
                        lastNotice = msg ?: cur.lastNotice
                    )
                }
            }

            "virtual_screen_result" -> {
                val ok = obj.optBoolean("ok", false)
                val slot = obj.optInt("slot", 0)
                val displayId = obj.optInt("displayId", 0)
                val virtW = obj.optInt("width", 1920)
                val virtH = obj.optInt("height", 1080)
                val msg = obj.optString("message", "")
                if (ok && (slot == 1 || slot == 2) && displayId > 0) {
                    _state.update { cur ->
                        cur.copy(
                            creatingSubScreen = false,
                            virtualDisplayActive = true,
                            virtualScreenSlots = cur.virtualScreenSlots + (slot to displayId),
                            lastNotice = msg.ifBlank { "虚拟扩展屏 $slot 已就绪" },
                            lastError = null
                        )
                    }
                    startDesktopCast(slot = slot, displayIdOverride = displayId, autoLaunchWindow = true)
                } else {
                    _state.update { cur ->
                        cur.copy(
                            creatingSubScreen = false,
                            lastError = msg.ifBlank { "创建虚拟扩展屏失败" }
                        )
                    }
                }
            }

            "windows_result" -> {
                val arr = obj.optJSONArray("windows")
                val parsed = buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val w = arr.optJSONObject(i) ?: continue
                            val wid = w.optInt("windowId", 0)
                            if (wid <= 0) continue
                            add(
                                RemoteWindowInfo(
                                    windowId = wid,
                                    pid = w.optInt("pid", 0),
                                    bundleId = w.optString("bundleId", ""),
                                    appName = w.optString("appName", "电脑应用"),
                                    title = w.optString("title", w.optString("appName", "电脑应用")),
                                    width = w.optInt("width", 1280),
                                    height = w.optInt("height", 800),
                                    iconBase64 = w.optString("iconBase64", "")
                                )
                            )
                        }
                    }
                }
                _state.update { it.copy(windows = parsed) }
            }

            "installed_apps_result" -> {
                val arr = obj.optJSONArray("apps")
                val parsed = buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val a = arr.optJSONObject(i) ?: continue
                            val name = a.optString("name", "").trim()
                            if (name.isEmpty()) continue
                            add(
                                RemoteInstalledApp(
                                    bundleId = a.optString("bundleId", name),
                                    name = name,
                                    path = a.optString("path", ""),
                                    iconBase64 = a.optString("iconBase64", "")
                                )
                            )
                        }
                    }
                }
                _state.update { it.copy(installedApps = parsed) }
            }

            "clipboard_result" -> {
                val text = obj.optString("text", "")
                val ctx = appContext
                if (ctx != null && text.isNotEmpty()) {
                    runCatching {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("OmniLink Desktop", text))
                    }
                    _state.update { it.copy(lastNotice = "已从电脑拉取剪贴板文本（${text.length} 字）") }
                } else {
                    _state.update { it.copy(lastNotice = "电脑剪贴板当前为空") }
                }
            }

            "clipboard_ack" -> {
                _state.update { it.copy(lastNotice = "已同步头显剪贴板到电脑") }
            }

            "pc_input_ack" -> {
                val en = obj.optBoolean("enabled", false)
                val edge = obj.optString("edge", "any")
                val edgeName = when (edge) {
                    "any" -> "任意四条边缘"
                    "left" -> "左边缘"
                    "top" -> "顶边缘"
                    "bottom" -> "底边缘"
                    else -> "右边缘"
                }
                _state.update {
                    it.copy(lastNotice = if (en) "已开启电脑输入：鼠标滑出电脑${edgeName}即可进入头显（Ctrl+Opt+Esc 随时收回）" else "已关闭电脑跨屏输入")
                }
            }

            "quest_input_state" -> {
                val isActive = obj.optBoolean("active", false)
                val edge = obj.optString("edge", _state.value.settings.pcInputEdge)
                _state.update { it.copy(pcInputActiveOnQuest = isActive) }
                appContext?.let { ctx ->
                    QuestCrossScreenInputController.onStateChanged(ctx, isActive, edge)
                }
            }

            "quest_input" -> {
                when (obj.optString("kind")) {
                    "mouse_move" -> {
                        val dx = obj.optDouble("dx", 0.0).toFloat()
                        val dy = obj.optDouble("dy", 0.0).toFloat()
                        QuestCrossScreenInputController.onMouseMove(dx, dy) {
                            sendQuestInputReturn()
                        }
                    }
                    "mouse_button" -> {
                        val btn = obj.optInt("button", 0)
                        val down = obj.optBoolean("down", false)
                        QuestCrossScreenInputController.onMouseButton(btn, down)
                    }
                    "mouse_scroll" -> {
                        val dx = obj.optDouble("dx", 0.0).toFloat()
                        val dy = obj.optDouble("dy", 0.0).toFloat()
                        QuestCrossScreenInputController.onMouseScroll(dx, dy)
                    }
                    "key" -> {
                        val code = obj.optInt("keyCode", -1)
                        val down = obj.optBoolean("down", false)
                        val chars = obj.optString("chars", "")
                        QuestCrossScreenInputController.onKeyEvent(code, down, chars)
                    }
                }
            }

            "mic_upload_result" -> {
                val ok = obj.optBoolean("ok", false)
                val micPort = obj.optInt("micPort", 0)
                val outDev = obj.optString("outputDevice", "")
                val hasVirt = obj.optBoolean("hasVirtualMic", false)
                val msg = obj.optString("message", "")
                val ctx = appContext
                if (ok && micPort > 0 && ctx != null && activeToken.isNotBlank()) {
                    _state.update {
                        it.copy(
                            micUploadActive = true,
                            micOutputDevice = outDev,
                            micHasVirtualDriver = hasVirt,
                            lastNotice = msg.ifBlank { "头显麦克风已连接到电脑" }
                        )
                    }
                    QuestMicStreamer.start(
                        context = ctx,
                        host = host,
                        micPort = micPort,
                        deviceId = deviceId,
                        token = activeToken
                    ) { err ->
                        _state.update {
                            it.copy(
                                micUploadActive = false,
                                lastError = err ?: it.lastError
                            )
                        }
                    }
                } else {
                    QuestMicStreamer.stop()
                    _state.update {
                        it.copy(
                            micUploadActive = false,
                            micOutputDevice = outDev,
                            micHasVirtualDriver = hasVirt,
                            lastError = msg.ifBlank { "无法启动头显麦克风上传" }
                        )
                    }
                }
            }

            "mic_upload_stopped" -> {
                QuestMicStreamer.stop()
                _state.update { it.copy(micUploadActive = false, lastNotice = "已关闭头显麦克风共享") }
            }

            "start_cast_result" -> {
                val ok = obj.optBoolean("ok", false)
                val slot = obj.optInt("slot", 0)
                if (ok) {
                    val streamPort = obj.optInt("streamPort", 0)
                    val w = obj.optInt("width", 1920)
                    val h = obj.optInt("height", 1080)
                    val fps = obj.optInt("fps", 60)
                    val codec = obj.optString("codec", "hevc")
                    val audioEnabled = obj.optBoolean("audioEnabled", slot == 0)
                    val audioMode = obj.optString("audioMode", if (slot == 0) _state.value.settings.audioMode else "computer")
                    val displayId = obj.optInt("displayId", 0)
                    val windowId = obj.optInt("windowId", 0)
                    val displayName = obj.optString("displayName", if (slot > 0) "虚拟扩展屏 $slot" else _state.value.connectedHostName)
                    if (streamPort > 0) {
                        val entry = ActiveDesktopCast(
                            slot = slot,
                            host = host,
                            streamPort = streamPort,
                            width = w,
                            height = h,
                            fps = fps,
                            codec = codec,
                            audioEnabled = audioEnabled,
                            audioMode = audioMode,
                            displayId = displayId,
                            windowId = windowId,
                            displayName = displayName
                        )
                        _state.update {
                            it.copy(
                                startingCast = false,
                                activeCasts = it.activeCasts + (slot to entry),
                                lastError = null,
                                statusText = "正在投屏 $displayName（${w}×${h} @ ${fps}fps · ${codec.uppercase()}）"
                            )
                        }
                        if (pendingLaunchSlots.remove(slot)) {
                            appContext?.let { ctx ->
                                DesktopCastWindowActivity.launchSlot(ctx, slot, w, h)
                            }
                        }
                    } else {
                        _state.update { it.copy(startingCast = false, lastError = "电脑端未返回有效推流端口") }
                    }
                } else {
                    _state.update {
                        it.copy(
                            startingCast = false,
                            activeCasts = it.activeCasts - slot,
                            lastError = obj.optString("message", "无法启动桌面投屏")
                        )
                    }
                }
            }

            "cast_stopped" -> {
                val slot = obj.optInt("slot", -1)
                _state.update {
                    val nextMap = if (slot < 0) emptyMap() else it.activeCasts - slot
                    it.copy(
                        activeCasts = nextMap,
                        startingCast = false,
                        statusText = if (nextMap.isEmpty()) "桌面投屏已停止" else "已关闭子屏 $slot"
                    )
                }
            }

            "cast_error" -> {
                val slot = obj.optInt("slot", 0)
                _state.update {
                    it.copy(
                        activeCasts = it.activeCasts - slot,
                        startingCast = false,
                        lastError = obj.optString("message", "投屏流已中断")
                    )
                }
            }
        }
    }

    fun startDesktopCast(
        slot: Int = 0,
        windowId: Int = 0,
        displayIdOverride: Int? = null,
        fpsOverride: Int? = null,
        autoLaunchWindow: Boolean = false
    ) {
        val out = writer ?: run {
            _state.update { it.copy(lastError = "尚未连接到电脑小帮手") }
            return
        }
        if (autoLaunchWindow) pendingLaunchSlots.add(slot)
        val cfg = _state.value.settings
        val lanMbps = detectLanLinkSpeedMbps().takeIf { it > 0 } ?: _state.value.lanLinkSpeedMbps
        val (maxW, maxH, effectiveBitrate) = if (slot > 0 && cfg.formatRatio != null) {
            val (vw, vh) = cfg.virtualDimensions()
            Triple(vw, vh, cfg.bitrateMbps)
        } else if (cfg.resolutionPreset == "auto") {
            cfg.resolveAutoClarity(lanMbps, _state.value.rttMs)
        } else {
            val (rw, rh) = cfg.resolveMaxDimensions()
            Triple(rw, rh, cfg.bitrateMbps)
        }
        val targetDisplayId = displayIdOverride ?: if (slot == 0) cfg.selectedDisplayId else (_state.value.virtualScreenSlots[slot] ?: 0)
        val targetFps = fpsOverride ?: cfg.fps
        val targetAudio = if (slot == 0) cfg.audioMode else "computer"
        _state.update {
            it.copy(
                startingCast = true,
                lanLinkSpeedMbps = if (lanMbps > 0) lanMbps else it.lanLinkSpeedMbps,
                lastError = null,
                statusText = when {
                    slot > 0 -> "正在启动虚拟扩展屏 $slot…"
                    windowId > 0 -> "正在启动单窗口投屏…"
                    else -> "正在请求电脑开始投屏…"
                }
            )
        }
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "start_cast")
                        .put("slot", slot)
                        .put("maxWidth", maxW)
                        .put("maxHeight", maxH)
                        .put("fps", targetFps)
                        .put("bitrateMbps", effectiveBitrate)
                        .put("codec", cfg.codec)
                        .put("showCursor", cfg.showCursor)
                        .put("audioMode", targetAudio)
                        .put("displayId", targetDisplayId)
                        .put("windowId", if (slot == 0) windowId else 0)
                )
            }.onFailure { err ->
                _state.update { it.copy(startingCast = false, lastError = err.message ?: "请求投屏失败") }
            }
        }
    }

    fun createVirtualSubScreen() {
        val out = writer ?: run {
            _state.update { it.copy(lastError = "尚未连接到电脑小帮手") }
            return
        }
        val cur = _state.value
        if (cur.creatingSubScreen) return
        val freeSlot = listOf(1, 2).firstOrNull { it !in cur.virtualScreenSlots.keys }
        if (freeSlot == null) {
            _state.update { it.copy(lastNotice = "最多可添加 2 个虚拟扩展屏（1 主屏 + 2 子屏）") }
            return
        }
        val cfg = cur.settings
        val (w, h) = cfg.virtualDimensions()
        _state.update {
            it.copy(
                creatingSubScreen = true,
                lastError = null,
                lastNotice = "正在创建虚拟扩展屏 $freeSlot（${w}×${h}）…"
            )
        }
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "create_virtual_screen")
                        .put("slot", freeSlot)
                        .put("width", w)
                        .put("height", h)
                        .put("fps", cfg.fps)
                )
            }.onFailure { err ->
                _state.update { it.copy(creatingSubScreen = false, lastError = err.message ?: "创建虚拟扩展屏失败") }
            }
        }
    }

    fun closeSubScreen(slot: Int) {
        if (slot != 1 && slot != 2) return
        val out = writer
        _state.update { cur ->
            val nextSlots = cur.virtualScreenSlots - slot
            cur.copy(
                activeCasts = cur.activeCasts - slot,
                virtualScreenSlots = nextSlots,
                virtualDisplayActive = nextSlots.isNotEmpty()
            )
        }
        if (out != null) {
            scope.launch {
                runCatching {
                    sendRaw(out, JSONObject().put("type", "destroy_virtual_screen").put("slot", slot))
                }
            }
        }
    }

    fun requestWindows() {
        val out = writer ?: return
        scope.launch {
            runCatching { sendRaw(out, JSONObject().put("type", "list_windows")) }
        }
    }

    fun requestInstalledApps(force: Boolean = false) {
        val out = writer ?: return
        scope.launch {
            runCatching { sendRaw(out, JSONObject().put("type", "list_installed_apps").put("force", force)) }
        }
    }

    fun launchRemoteApp(bundleId: String, path: String) {
        val out = writer ?: run {
            _state.update { it.copy(lastError = "尚未连接到电脑小帮手") }
            return
        }
        pendingLaunchSlots.add(0)
        val cfg = _state.value.settings
        val (maxW, maxH) = cfg.resolveMaxDimensions()
        _state.update {
            it.copy(
                startingCast = true,
                lastError = null,
                statusText = "正在启动 电脑应用并建立单窗投屏…"
            )
        }
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "launch_app")
                        .put("bundleId", bundleId)
                        .put("path", path)
                        .put("maxWidth", maxW)
                        .put("maxHeight", maxH)
                        .put("fps", cfg.fps)
                        .put("bitrateMbps", cfg.bitrateMbps)
                        .put("codec", cfg.codec)
                        .put("showCursor", cfg.showCursor)
                        .put("audioMode", cfg.audioMode)
                )
            }.onFailure { err ->
                _state.update { it.copy(startingCast = false, lastError = err.message ?: "启动 电脑应用失败") }
            }
        }
    }

    fun resizeRemoteWindow(windowId: Int, width: Int, height: Int) {
        val out = writer ?: return
        if (windowId <= 0 || width < 360 || height < 260) return
        val cfg = _state.value.settings
        val (maxW, maxH) = cfg.resolveMaxDimensions()
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "resize_window")
                        .put("windowId", windowId)
                        .put("width", width)
                        .put("height", height)
                        .put("maxWidth", maxW)
                        .put("maxHeight", maxH)
                        .put("fps", cfg.fps)
                        .put("bitrateMbps", cfg.bitrateMbps)
                        .put("codec", cfg.codec)
                        .put("showCursor", cfg.showCursor)
                        .put("audioMode", cfg.audioMode)
                )
            }
        }
    }

    fun togglePinApp(bundleId: String) {
        if (bundleId.isBlank()) return
        val cur = _state.value.pinnedBundleIds
        val next = if (bundleId in cur) cur - bundleId else cur + bundleId
        _state.update { it.copy(pinnedBundleIds = next) }
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()
            ?.putStringSet(KEY_PINNED_APPS, next)
            ?.apply()
    }

    fun stopDesktopCast(slot: Int = 0) {
        val out = writer
        _state.update {
            val next = if (slot < 0) emptyMap() else it.activeCasts - slot
            it.copy(activeCasts = next, startingCast = false)
        }
        if (out != null) {
            scope.launch {
                runCatching { sendRaw(out, JSONObject().put("type", "stop_cast").put("slot", slot)) }
            }
        }
    }

    fun requestDisplays() {
        val out = writer ?: return
        scope.launch {
            runCatching { sendRaw(out, JSONObject().put("type", "list_displays")) }
        }
    }

    fun setVirtualDisplay(enabled: Boolean) {
        val out = writer ?: return
        val cfg = _state.value.settings
        val (w, h) = cfg.resolveMaxDimensions().let { (mw, mh) ->
            if (mw <= 0 || mh <= 0) 2560 to 1440 else mw to mh
        }
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "set_virtual_display")
                        .put("enabled", enabled)
                        .put("width", w)
                        .put("height", h)
                        .put("fps", cfg.fps)
                )
            }
        }
    }

    fun pushClipboardToDesktop(context: Context) {
        val out = writer ?: return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (text.isEmpty()) {
            _state.update { it.copy(lastNotice = "头显剪贴板当前为空") }
            return
        }
        scope.launch {
            runCatching {
                sendRaw(out, JSONObject().put("type", "clipboard_set").put("text", text))
            }
        }
    }

    fun pullClipboardFromDesktop() {
        val out = writer ?: return
        scope.launch {
            runCatching { sendRaw(out, JSONObject().put("type", "clipboard_get")) }
        }
    }

    fun setPcInput(enabled: Boolean, edge: String = _state.value.settings.pcInputEdge) {
        val normalizedEdge = if (edge in setOf("any", "right", "left", "top", "bottom")) edge else "any"
        updateSettings(restartCastIfActive = false) {
            it.copy(pcInputToQuest = enabled, pcInputEdge = normalizedEdge)
        }
        val ctx = appContext
        scope.launch {
            if (enabled && ctx != null) {
                val statusMsg = QuestCrossScreenInputController.ensureUhidStarted(ctx)
                _state.update { it.copy(lastNotice = statusMsg) }
            } else if (!enabled) {
                QuestCrossScreenInputController.stopUhid()
            }
            val out = writer ?: return@launch
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "set_pc_input")
                        .put("enabled", enabled)
                        .put("edge", normalizedEdge)
                )
            }
        }
    }

    fun sendQuestInputReturn() {
        _state.update { it.copy(pcInputActiveOnQuest = false) }
        val out = writer ?: return
        scope.launch {
            runCatching { sendRaw(out, JSONObject().put("type", "quest_input_return")) }
        }
    }

    fun setAutoEnableQuestMic(enabled: Boolean) {
        updateSettings { it.copy(autoEnableQuestMic = enabled) }
    }

    fun startMicUpload(context: Context) {
        if (!QuestMicStreamer.hasRecordPermission(context)) {
            _state.update { it.copy(lastError = "请先在系统设置中允许 OmniQuest 录音权限，再开启头显麦克风") }
            return
        }
        val out = writer ?: run {
            _state.update { it.copy(lastError = "尚未连接到电脑小帮手") }
            return
        }
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "start_mic_upload")
                        .put("sampleRate", 48000)
                        .put("channels", 1)
                )
            }
        }
    }

    fun stopMicUpload() {
        QuestMicStreamer.stop()
        _state.update { it.copy(micUploadActive = false) }
        val out = writer ?: return
        scope.launch {
            runCatching { sendRaw(out, JSONObject().put("type", "stop_mic_upload")) }
        }
    }

    fun sendPointer(
        action: String,
        x: Float,
        y: Float,
        button: Int = 0,
        dx: Float = 0f,
        dy: Float = 0f,
        relative: Boolean = false,
        slot: Int = 0
    ) {
        if (_state.value.settings.viewOnly) return
        if (action == "move") {
            // Coalesce high-frequency move/hover events into a single slot (never floods TCP)
            val prev = pendingMove.get()
            if (relative && prev != null && prev.relative && prev.slot == slot) {
                pendingMove.set(PendingPointerMove(slot, x, y, button, prev.dx + dx, prev.dy + dy, true))
            } else {
                pendingMove.set(PendingPointerMove(slot, x, y, button, dx, dy, relative))
            }
            return
        }
        val out = writer ?: return
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "pointer")
                        .put("slot", slot)
                        .put("action", action)
                        .put("x", x.toDouble())
                        .put("y", y.toDouble())
                        .put("button", button)
                        .put("dx", dx.toDouble())
                        .put("dy", dy.toDouble())
                        .put("relative", relative)
                )
            }
        }
    }

    fun sendText(text: String) {
        val out = writer ?: return
        if (text.isEmpty()) return
        scope.launch {
            runCatching {
                sendRaw(out, JSONObject().put("type", "key_text").put("text", text))
            }
        }
    }

    fun sendKeyEvent(code: String, down: Boolean, modifiers: List<String> = emptyList()) {
        val out = writer ?: return
        scope.launch {
            runCatching {
                val arr = JSONArray()
                modifiers.forEach { arr.put(it) }
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "key_event")
                        .put("code", code)
                        .put("down", down)
                        .put("modifiers", arr)
                )
            }
        }
    }

    fun sendKeyTap(code: String, modifiers: List<String> = emptyList()) {
        val out = writer ?: return
        scope.launch {
            runCatching {
                val arr = JSONArray()
                modifiers.forEach { arr.put(it) }
                sendRaw(out, JSONObject().put("type", "key_event").put("code", code).put("down", true).put("modifiers", arr))
                sendRaw(out, JSONObject().put("type", "key_event").put("code", code).put("down", false).put("modifiers", arr))
            }
        }
    }

    fun sendSpecialKey(key: String) {
        val out = writer ?: return
        scope.launch {
            runCatching {
                sendRaw(out, JSONObject().put("type", "key_special").put("key", key))
            }
        }
    }

    fun refreshStatus() {
        val out = writer ?: return
        scope.launch {
            runCatching { sendRaw(out, JSONObject().put("type", "refresh_status")) }
        }
    }

    fun requestPermission(permission: String) {
        val out = writer ?: return
        scope.launch {
            runCatching {
                sendRaw(
                    out,
                    JSONObject()
                        .put("type", "request_permission")
                        .put("permission", permission)
                )
            }
        }
    }

    fun unpairCurrent() {
        val cur = _state.value
        val out = writer
        if (out != null && cur.connected) {
            scope.launch {
                runCatching {
                    sendRaw(
                        out,
                        JSONObject()
                            .put("type", "unpair")
                            .put("deviceId", deviceId)
                            .put("token", activeToken)
                    )
                }
            }
        }
        removeSavedHost(cur.connectedHostId)
        disconnect()
    }

    fun removeSavedHost(hostId: String) {
        val updated = _state.value.savedHosts.filterNot { it.hostId == hostId }
        persistSavedHosts(updated)
        _state.update { it.copy(savedHosts = updated) }
    }

    private fun removeSavedHostByAddress(host: String, port: Int) {
        val updated = _state.value.savedHosts.filterNot { it.host == host && it.port == port }
        persistSavedHosts(updated)
        _state.update { it.copy(savedHosts = updated) }
    }

    private fun upsertSavedHost(entry: SavedDesktopHost) {
        val updated = _state.value.savedHosts.filterNot {
            it.hostId == entry.hostId || (it.host == entry.host && it.port == entry.port)
        } + entry
        persistSavedHosts(updated)
        _state.update { it.copy(savedHosts = updated) }
    }

    fun disconnect(keepError: Boolean = false) {
        QuestMicStreamer.stop()
        QuestCrossScreenInputController.stopUhid()
        stopAuxiliaryLoops()
        stopDiscovery()
        DesktopCastWindowActivity.closeAll()
        val activeSlots = _state.value.activeCasts.keys.toList()
        val outWriter = writer
        if (outWriter != null && activeSlots.isNotEmpty()) {
            scope.launch {
                activeSlots.forEach { slot ->
                    runCatching { sendRaw(outWriter, JSONObject().put("type", "stop_cast").put("slot", slot)) }
                }
            }
        }
        connectionJob?.cancel()
        connectionJob = null
        val s = socket
        socket = null
        writer = null
        activeToken = ""
        runCatching { s?.close() }
        _state.update {
            it.copy(
                connecting = false,
                connected = false,
                activeCasts = emptyMap(),
                virtualScreenSlots = emptyMap(),
                creatingSubScreen = false,
                startingCast = false,
                rttMs = 0,
                lastError = if (keepError) it.lastError else null,
                statusText = if (keepError) it.statusText else "未连接电脑小帮手"
            )
        }
    }

    private fun loadSavedHosts(raw: String?): List<SavedDesktopHost> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val token = o.optString("token", "")
                    val host = o.optString("host", "")
                    if (token.isBlank() || host.isBlank()) continue
                    add(
                        SavedDesktopHost(
                            hostId = o.optString("hostId", "$host:${o.optInt("port", DEFAULT_PORT)}"),
                            hostName = o.optString("hostName", host),
                            os = o.optString("os", "macos"),
                            host = host,
                            port = o.optInt("port", DEFAULT_PORT),
                            token = token
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistSavedHosts(list: List<SavedDesktopHost>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject()
                    .put("hostId", item.hostId)
                    .put("hostName", item.hostName)
                    .put("os", item.os)
                    .put("host", item.host)
                    .put("port", item.port)
                    .put("token", item.token)
            )
        }
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_SAVED_HOSTS, arr.toString())
            ?.apply()
    }

    @Suppress("DEPRECATION")
    private fun detectLanLinkSpeedMbps(): Int {
        val ctx = appContext ?: return 0
        return runCatching {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val info = wm?.connectionInfo
            val speed = info?.linkSpeed ?: 0
            if (speed > 0) speed else 0
        }.getOrDefault(0)
    }

    private fun loadSettings(raw: String?): DesktopCastSettings {
        if (raw.isNullOrBlank()) return DesktopCastSettings()
        return runCatching {
            val o = JSONObject(raw)
            DesktopCastSettings(
                viewOnly = o.optBoolean("viewOnly", false),
                pcInputToQuest = o.optBoolean("pcInputToQuest", false),
                pcInputEdge = o.optString("pcInputEdge", "any"),
                playbackVolume = o.optInt("playbackVolume", 100).coerceIn(0, 100),
                displayFormat = o.optString("displayFormat", "auto"),
                resolutionPreset = o.optString("resolutionPreset", "auto"),
                customWidth = o.optInt("customWidth", 2560).coerceIn(640, 3840),
                customHeight = o.optInt("customHeight", 1440).coerceIn(480, 2160),
                fps = o.optInt("fps", 60),
                codec = o.optString("codec", "hevc"),
                bitrateMbps = o.optInt("bitrateMbps", 24),
                showCursor = o.optBoolean("showCursor", true),
                audioMode = o.optString("audioMode", "headset"),
                autoEnableQuestMic = o.optBoolean("autoEnableQuestMic", false),
                fillWindow = o.optBoolean("fillWindow", false),
                screenCornerDp = o.optInt("screenCornerDp", 24).coerceIn(0, 48),
                showStatsHud = o.optBoolean("showStatsHud", true),
                trackpadMode = o.optBoolean("trackpadMode", false),
                scrollSpeed = o.optDouble("scrollSpeed", 1.0).toFloat(),
                naturalScroll = o.optBoolean("naturalScroll", true),
                selectedDisplayId = o.optInt("selectedDisplayId", 0)
            )
        }.getOrDefault(DesktopCastSettings())
    }

    private fun persistSettings(s: DesktopCastSettings) {
        val o = JSONObject()
            .put("viewOnly", s.viewOnly)
            .put("pcInputToQuest", s.pcInputToQuest)
            .put("pcInputEdge", s.pcInputEdge)
            .put("playbackVolume", s.playbackVolume)
            .put("displayFormat", s.displayFormat)
            .put("resolutionPreset", s.resolutionPreset)
            .put("customWidth", s.customWidth)
            .put("customHeight", s.customHeight)
            .put("fps", s.fps)
            .put("codec", s.codec)
            .put("bitrateMbps", s.bitrateMbps)
            .put("showCursor", s.showCursor)
            .put("audioMode", s.audioMode)
            .put("autoEnableQuestMic", s.autoEnableQuestMic)
            .put("fillWindow", s.fillWindow)
            .put("screenCornerDp", s.screenCornerDp)
            .put("showStatsHud", s.showStatsHud)
            .put("trackpadMode", s.trackpadMode)
            .put("scrollSpeed", s.scrollSpeed.toDouble())
            .put("naturalScroll", s.naturalScroll)
            .put("selectedDisplayId", s.selectedDisplayId)
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_SETTINGS, o.toString())
            ?.apply()
    }

    private val inputMessages = setOf("pointer", "key_event", "key_text", "key_special", "resize_window")

    private fun sendRaw(out: BufferedWriter, obj: JSONObject) {
        synchronized(out) {
            if (_state.value.settings.viewOnly && obj.optString("type") in inputMessages) return
            out.write(obj.toString())
            out.write("\n")
            out.flush()
        }
    }
}
