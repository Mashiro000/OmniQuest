package com.omniquest.app.phonecast

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Environment
import android.util.Log
import com.omniquest.app.homescreen.HomeScreenWindow
import com.omniquest.core.adb.RemoteAdbClient
import com.omniquest.core.model.AdbConnectionState
import moe.shizuku.manager.adb.AdbInvalidPairingCodeException
import moe.shizuku.manager.adb.AdbKey
import moe.shizuku.manager.adb.AdbPairingClient
import moe.shizuku.manager.adb.PreferenceAdbKeyStore
import java.io.EOFException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.omniquest.app.BuildConfig
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Central OmniLink (Phone-to-Quest scrcpy) coordinator hosted as a singleton in [com.omniquest.app.OmniContainer].
 * Survives closing [PhoneCastMainWindow] so independent phone app windows & HomeScreen tab stay alive.
 */
class PhoneCastController(
    private val context: Context,
    private val allowAutoConnect: () -> Boolean
) {
    companion object {
        private const val TAG = "OmniLinkController"
        private const val CONFIG_FILE = "omnilink_config.json"
        private const val SERVICE_ADB_CONNECT = "_adb-tls-connect._tcp."
        private const val SERVICE_ADB_PAIRING = "_adb-tls-pairing._tcp."
        const val EXTRA_INITIAL_HOME_TAB = "omniquest_home_tab"
        const val HOME_TAB_PHONE = "phone"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val adbKeyDir = File(context.filesDir, "omnilink_adb_keys").apply { mkdirs() }
    @Volatile private var cachedWirelessKey: AdbKey? = null
    private fun getOrCreateWirelessKey(): AdbKey {
        cachedWirelessKey?.let { return it }
        return synchronized(this) {
            cachedWirelessKey ?: AdbKey(
                PreferenceAdbKeyStore(context.getSharedPreferences("omnilink_wireless_key", Context.MODE_PRIVATE)),
                "OmniLink@Quest"
            ).also { cachedWirelessKey = it }
        }
    }
    val adbClient = RemoteAdbClient(adbKeyDir, sslContextProvider = { getOrCreateWirelessKey().sslContext })

    private val configLock = Mutex()
    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<PhoneCastConfig> = _config.asStateFlow()

    private val _runtime = MutableStateFlow(PhoneCastRuntimeState(serverVersion = readBundledServerVersion()))
    val runtime: StateFlow<PhoneCastRuntimeState> = _runtime.asStateFlow()

    private val sessions = ConcurrentHashMap<String, ScrcpySession>()
    @Volatile private var audioOwnerId: String? = null
    private val singleAppCompatLock = Mutex()
    private data class SavedGlobalSettings(val forceResizable: String?, val enableFreeform: String?)
    @Volatile private var singleAppCompatApplied: Boolean = false
    @Volatile private var savedSingleAppCompat: SavedGlobalSettings? = null
    private val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    @Volatile private var lastSyncedClipboardText: String = ""
    @Volatile private var manualDisconnectRequested: Boolean = false

    private var nsdManager: NsdManager? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var monitorJob: Job? = null
    private var autoReconnectJob: Job? = null
    private var autoConnectLoopJob: Job? = null
    private var toastJob: Job? = null

    init {
        setupQuestClipboardListener()
        scope.launch {
            adbClient.connectionState.collect { st ->
                when (st) {
                    AdbConnectionState.DISCONNECTED, AdbConnectionState.ERROR -> {
                        val wasConnected = _runtime.value.connected
                        if (wasConnected) {
                            closeAllSessions(silent = true)
                            scope.launch {
                                singleAppCompatLock.withLock {
                                    singleAppCompatApplied = false
                                    savedSingleAppCompat = null
                                }
                            }
                            _runtime.update {
                                it.copy(
                                    connected = false,
                                    connecting = false,
                                    statusText = if (manualDisconnectRequested) "已断开连接" else "连接已断开",
                                    activeSessions = emptyList()
                                )
                            }
                            if (!manualDisconnectRequested && _config.value.autoReconnectOnDrop) {
                                scheduleAutoReconnect()
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
        startMdnsDiscovery()
        if (_config.value.autoConnectOnLaunch) {
            ensureAutoConnect(initialDelayMs = 1200L)
        }
    }

    private fun readBundledServerVersion(): String = runCatching {
        context.assets.open("scrcpy-server-version.txt").bufferedReader().readText().trim()
    }.getOrDefault(ScrcpyProtocol.SCRCPY_VERSION)

    // region Config Persistence

    private fun loadConfig(): PhoneCastConfig {
        val file = File(context.filesDir, CONFIG_FILE)
        if (!file.exists()) return PhoneCastConfig()
        val loaded = runCatching { json.decodeFromString<PhoneCastConfig>(android.util.AtomicFile(file).readFully().decodeToString()) }.getOrElse { PhoneCastConfig() }
        // One-time migration: older builds could leave saved devices with autoConnect=false
        // even when global autoConnectOnLaunch is true, blocking silent reconnect on launch.
        val migPrefs = context.getSharedPreferences("omnilink_ui_prefs", Context.MODE_PRIVATE)
        if (!migPrefs.getBoolean("migrated_saved_auto_connect_v1", false)) {
            migPrefs.edit().putBoolean("migrated_saved_auto_connect_v1", true).apply()
            if (loaded.autoConnectOnLaunch && loaded.savedDevices.any { !it.autoConnect } && loaded.savedDevices.none { it.pairedTcpIdentity }) {
                val migrated = loaded.copy(savedDevices = loaded.savedDevices.map { it.copy(autoConnect = true) })
                persistConfig(migrated)
                return migrated
            }
        }
        return loaded
    }

    private var streamReloadJob: Job? = null

    private suspend fun persistLatestConfig() = configLock.withLock { persistConfig(_config.value) }

    private fun persistConfig(value: PhoneCastConfig) {
        val file = android.util.AtomicFile(File(context.filesDir, CONFIG_FILE))
        runCatching {
            val bytes = json.encodeToString(value).encodeToByteArray()
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }.onFailure { Log.w(TAG, "Failed to save OmniLink settings", it) }
    }

    @Synchronized
    fun updateConfig(transform: (PhoneCastConfig) -> PhoneCastConfig) {
        val prev = _config.value
        val updated = transform(prev)
        _config.value = updated
        sessions.values.forEach { it.updateMasterVolume(updated.masterVolume) }
        scope.launch {
            persistLatestConfig()
        }
        if (!prev.autoConnectOnLaunch && updated.autoConnectOnLaunch) {
            ensureAutoConnect(initialDelayMs = 300L)
        }
        val streamChanged = prev.maxSize != updated.maxSize ||
            prev.maxFps != updated.maxFps ||
            prev.bitrateMbps != updated.bitrateMbps ||
            prev.videoCodec != updated.videoCodec ||
            prev.audioEnabled != updated.audioEnabled ||
            prev.audioCodec != updated.audioCodec ||
            prev.audioDup != updated.audioDup ||
            prev.audioBufferMs != updated.audioBufferMs ||
            prev.lowLatencyMode != updated.lowLatencyMode
        if (streamChanged && sessions.isNotEmpty()) {
            streamReloadJob?.cancel()
            streamReloadJob = scope.launch {
                delay(350L)
                sessions.values.forEach { it.restartStream() }
                val resLabel = if (updated.maxSize == 0) "原画" else "${updated.maxSize}px"
                val fpsLabel = if (updated.maxFps == 0) "跟随源画面" else "${updated.maxFps} FPS"
                showToast("已实时应用画质：$resLabel · $fpsLabel · ${updated.bitrateMbps} Mbps")
            }
        }
    }

    fun applyQualityPreset(preset: PhoneQualityPreset) {
        updateConfig { cfg ->
            if (preset == PhoneQualityPreset.CUSTOM) {
                cfg.copy(qualityPreset = preset)
            } else {
                cfg.copy(
                    qualityPreset = preset,
                    maxSize = preset.maxSize,
                    maxFps = preset.maxFps,
                    bitrateMbps = preset.bitrateMbps
                )
            }
        }
    }

    fun updateAppProfile(packageName: String, transform: (PhoneAppWindowProfile) -> PhoneAppWindowProfile) {
        updateConfig { cfg ->
            val current = cfg.appProfiles[packageName] ?: PhoneAppWindowProfile(
                packageName = packageName,
                aspectMode = cfg.defaultAspectMode
            )
            cfg.copy(appProfiles = cfg.appProfiles + (packageName to transform(current)))
        }
    }

    fun togglePinApp(packageName: String) {
        updateConfig { cfg ->
            val next = if (packageName in cfg.pinnedAppPackages) {
                cfg.pinnedAppPackages - packageName
            } else {
                cfg.pinnedAppPackages + packageName
            }
            cfg.copy(pinnedAppPackages = next)
        }
        _runtime.update { rt ->
            val pinned = _config.value.pinnedAppPackages
            rt.copy(remoteApps = rt.remoteApps.map { it.copy(pinned = it.packageName in pinned) }
                .sortedWith(compareByDescending<PhoneAppInfo> { it.pinned }.thenBy { it.label.lowercase() }))
        }
    }

    fun removeSavedDevice(deviceId: String) {
        updateConfig { cfg -> cfg.copy(savedDevices = cfg.savedDevices.filterNot { it.id == deviceId }) }
    }

    fun toggleDeviceAutoConnect(deviceId: String) {
        updateConfig { cfg ->
            cfg.copy(savedDevices = cfg.savedDevices.map {
                if (it.id == deviceId) it.copy(autoConnect = !it.autoConnect) else it
            })
        }
    }

    // endregion

    // region mDNS Discovery & Auto-Connect

    fun startMdnsDiscovery() {
        runCatching {
            val mgr = nsdManager ?: (context.getSystemService(Context.NSD_SERVICE) as? NsdManager)?.also {
                nsdManager = it
            } ?: return
            stopMdnsDiscovery()
            _runtime.update { it.copy(isScanningMdns = true) }

            val connectListener = createNsdListener(isPairing = false)
            val pairingListener = createNsdListener(isPairing = true)
            connectDiscoveryListener = connectListener
            pairingDiscoveryListener = pairingListener
            mgr.discoverServices(SERVICE_ADB_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectListener)
            mgr.discoverServices(SERVICE_ADB_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingListener)
        }.onFailure {
            Log.w(TAG, "mDNS discovery start failed: ${it.message}")
        }
    }

    fun stopMdnsDiscovery() {
        val mgr = nsdManager ?: return
        connectDiscoveryListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        pairingDiscoveryListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        connectDiscoveryListener = null
        pairingDiscoveryListener = null
        _runtime.update { it.copy(isScanningMdns = false) }
    }

    private fun getLocalDeviceIps(): Set<String> {
        val ips = mutableSetOf("127.0.0.1", "localhost", "::1")
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return ips
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        addr.hostAddress?.let { ips += it }
                    }
                }
            }
        }
        return ips
    }

    private fun buildFriendlyDeviceName(
        info: NsdServiceInfo,
        host: String,
        isPairing: Boolean
    ): String {
        val saved = _config.value.savedDevices.firstOrNull {
            (it.mDnsServiceName.isNotBlank() && it.mDnsServiceName == info.serviceName) || it.host == host
        }
        if (saved != null) return "${saved.model}（已保存）"

        val txtName = runCatching {
            info.attributes["name"]?.toString(Charsets.UTF_8)?.trim()
                ?: info.attributes["model"]?.toString(Charsets.UTF_8)?.trim()
        }.getOrNull().orEmpty()
        if (txtName.isNotBlank()) return txtName

        // Parse standard Android mDNS format: adb-<SERIAL>-<rand>
        val serial = Regex("""^adb-([A-Za-z0-9_]+)-""").find(info.serviceName)?.groupValues?.get(1)
        if (!serial.isNullOrBlank()) {
            val shortSerial = if (serial.length > 8) "${serial.take(8)}…" else serial
            return if (isPairing) "待配对手机 ($shortSerial)" else "Android 手机 ($shortSerial)"
        }
        return if (isPairing) "待配对手机 ($host)" else "Android 手机 ($host)"
    }

    private fun createNsdListener(isPairing: Boolean): NsdManager.DiscoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = info.host?.hostAddress ?: return
                        val port = info.port
                        if (port <= 0) return
                        // Filter out Quest's OWN local Wi-Fi IP so Quest never lists itself!
                        if (host in getLocalDeviceIps()) return
                        val item = DiscoveredPhoneDevice(
                            serviceName = info.serviceName,
                            host = host,
                            port = port,
                            isPairingService = isPairing,
                            displayName = buildFriendlyDeviceName(info, host, isPairing)
                        )
                        _runtime.update { rt ->
                            val filtered = rt.discoveredDevices.filterNot {
                                (it.host == item.host && it.port == item.port) ||
                                    (it.serviceName == item.serviceName && it.isPairingService == isPairing)
                            }
                            rt.copy(discoveredDevices = (filtered + item).sortedBy { it.isPairingService })
                        }
                        // Auto-connect if this discovered service matches a previously saved device!
                        if (!isPairing && _config.value.autoConnectOnLaunch && !_runtime.value.connected && !_runtime.value.connecting && !manualDisconnectRequested) {
                            val savedList = _config.value.savedDevices
                            val matched = savedList.firstOrNull { saved ->
                                (saved.autoConnect || savedList.none { it.autoConnect }) && (
                                    (saved.mDnsServiceName.isNotBlank() && saved.mDnsServiceName == item.serviceName) ||
                                        saved.host == item.host
                                    )
                            }
                            if (matched != null) {
                                Log.i(TAG, "Auto-connecting matched mDNS device ${item.serviceName} at $host:$port")
                                if (allowAutoConnect()) {
                                    connectToPhone(host, port, mDnsServiceName = item.serviceName, isAuto = true)
                                } else {
                                    ensureAutoConnect(initialDelayMs = 1000L)
                                }
                            }
                        }
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _runtime.update { rt ->
                    rt.copy(discoveredDevices = rt.discoveredDevices.filterNot { it.serviceName == serviceInfo.serviceName && it.isPairingService == isPairing })
                }
            }
        }

    /**
     * Automatically connects to the most recently connected saved phone when the app launches,
     * resumes HomeScreen, or opens OmniFiles — even if the user never opens the OmniLink page.
     * Waits briefly if Shizuku activation is in progress and retries with gentle backoff.
     */
    fun ensureAutoConnect(initialDelayMs: Long = 0L) {
        if (!_config.value.autoConnectOnLaunch || manualDisconnectRequested) return
        if (_runtime.value.connected || _runtime.value.connecting) return
        if (_config.value.savedDevices.isEmpty()) return
        if (autoConnectLoopJob?.isActive == true) return
        autoConnectLoopJob = scope.launch {
            if (initialDelayMs > 0L) delay(initialDelayMs)
            // Wait up to ~15s if Shizuku activation is currently running
            var waited = 0
            while (!allowAutoConnect() && waited < 30) {
                delay(500L)
                waited++
                if (!_config.value.autoConnectOnLaunch || manualDisconnectRequested || _runtime.value.connected) return@launch
            }
            val retryDelays = listOf(0L, 2_500L, 5_000L, 10_000L)
            for (d in retryDelays) {
                if (d > 0L) delay(d)
                if (!_config.value.autoConnectOnLaunch || manualDisconnectRequested) return@launch
                if (_runtime.value.connected || _runtime.value.connecting) return@launch
                val savedList = _config.value.savedDevices
                val candidate = (savedList.filter { it.autoConnect }.ifEmpty { savedList })
                    .maxByOrNull { it.lastConnectedMs }
                    ?: return@launch
                val discovered = _runtime.value.discoveredDevices.firstOrNull { dev ->
                    !dev.isPairingService && (
                        (candidate.mDnsServiceName.isNotBlank() && dev.serviceName == candidate.mDnsServiceName) ||
                            dev.host == candidate.host
                        )
                }
                val ok = connectToPhoneSuspend(
                    host = discovered?.host ?: candidate.host,
                    port = discovered?.port ?: candidate.port,
                    mDnsServiceName = discovered?.serviceName ?: candidate.mDnsServiceName,
                    isAuto = true
                )
                if (ok) return@launch
            }
        }
    }

    fun tryAutoConnectSavedDevice() {
        ensureAutoConnect(initialDelayMs = 0L)
    }

    private fun scheduleAutoReconnect() {
        autoReconnectJob?.cancel()
        val lastDev = _runtime.value.activeDevice ?: _config.value.savedDevices.maxByOrNull { it.lastConnectedMs } ?: return
        autoReconnectJob = scope.launch {
            val delays = listOf(2_000L, 4_000L, 8_000L, 12_000L)
            for (d in delays) {
                delay(d)
                if (_runtime.value.connected || manualDisconnectRequested) return@launch
                val discovered = _runtime.value.discoveredDevices.firstOrNull {
                    !it.isPairingService && (it.serviceName == lastDev.mDnsServiceName || it.host == lastDev.host)
                }
                val ok = connectToPhoneSuspend(
                    host = discovered?.host ?: lastDev.host,
                    port = discovered?.port ?: lastDev.port,
                    mDnsServiceName = discovered?.serviceName ?: lastDev.mDnsServiceName,
                    isAuto = true
                )
                if (ok) return@launch
            }
        }
    }

    // endregion

    // region Connect / Pair / Disconnect / Bootstrap

    /**
     * Pairs with an Android 11+ phone's Wireless Debugging pairing service (`_adb-tls-pairing._tcp`)
     * using the 6-digit pairing code, then automatically connects over TLS 1.3 if a connect port is known.
     */
    suspend fun pairPhoneWireless(
        host: String,
        pairingPort: Int,
        pairingCode: String,
        knownConnectPort: Int? = null,
        jumpHome: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanHost = host.trim()
        val cleanCode = pairingCode.filter { it.isDigit() }
        if (cleanHost.isBlank() || pairingPort !in 1..65535 || cleanCode.length != 6) {
            return@withContext Result.failure(IllegalArgumentException("请输入有效的 IP、配对端口和 6 位配对码"))
        }
        _runtime.update { it.copy(connecting = true, lastError = null, statusText = "正在与 $cleanHost:$pairingPort 无线配对...") }
        val result = try {
            val key = getOrCreateWirelessKey()
            Log.i(TAG, "pairPhoneWireless: connecting to $cleanHost:$pairingPort")
            AdbPairingClient(cleanHost, pairingPort, cleanCode, key).use { client ->
                val ok = client.start()
                if (!ok) throw AdbInvalidPairingCodeException()
            }
            Log.i(TAG, "pairPhoneWireless: pairing succeeded on $cleanHost:$pairingPort")
            Result.success(Unit)
        } catch (e: Throwable) {
            Log.e(TAG, "pairPhoneWireless failed on $cleanHost:$pairingPort", e)
            val friendly = when (e) {
                is AdbInvalidPairingCodeException ->
                    "配对码错误或已过期，请确认手机配对弹窗未关闭并核对 6 位配对码"
                is ConnectException ->
                    "无法连接配对端口 $pairingPort，请确认手机「使用配对码配对设备」弹窗仍处于打开状态，且填写的是弹窗中的配对端口"
                is SocketTimeoutException ->
                    "连接 $cleanHost:$pairingPort 超时，请确认手机与头显在同一 Wi-Fi 下且配对弹窗未关闭"
                is EOFException ->
                    "配对连接被手机关闭，请重新打开手机配对弹窗并输入新的 6 位配对码"
                is SSLException ->
                    "无线配对 TLS 握手失败（${e.javaClass.simpleName}）：${e.message ?: "请重新生成配对码"}"
                is LinkageError ->
                    "无线配对底层库加载失败（${e.javaClass.simpleName}）：${e.message}"
                else ->
                    "无线配对失败（${e.javaClass.simpleName}）：${e.message ?: "请重试"}"
            }
            Result.failure(IllegalStateException(friendly, e))
        }
        result.onSuccess {
            showToast("无线配对成功！正在自动连接手机...")
            updateConfig { it.copy(pendingPairedHost = cleanHost) }
            scope.async { connectPairedPhone(cleanHost, pairingPort, knownConnectPort, jumpHome) }.await()
        }.onFailure { e ->
            val msg = e.message ?: "无线配对失败"
            _runtime.update { it.copy(connecting = false, statusText = "未连接手机", lastError = msg) }
            showToast(msg)
        }
        result
    }

    fun retryPairedPhone(manualPort: Int? = null) {
        val host = _config.value.pendingPairedHost ?: return
        if (_runtime.value.connecting || _runtime.value.connected) return
        scope.launch {
            if (manualPort != null && manualPort in 1..65535) {
                connectToPhoneSuspend(host, manualPort, "", isAuto = false, jumpHome = false)
            } else connectPairedPhone(host, null, null)
        }
    }

    private suspend fun connectPairedPhone(host: String, pairingPort: Int?, knownPort: Int?, jumpHome: Boolean = false) {
        _runtime.update { it.copy(connecting = true, statusText = "已配对，正在寻找连接端口…", lastError = null) }
        if (pairingPort == null || _runtime.value.discoveredDevices.connectionFor(host, pairingPort) == null) startMdnsDiscovery()
        val target = withTimeoutOrNull(6500L) {
            runtime.mapNotNull { it.discoveredDevices.connectionFor(host, pairingPort) }.first()
        }
        val port = target?.port ?: knownPort?.takeIf { it in 1..65535 && it != pairingPort && it != 5555 }
        if (port == null) {
            // If wireless TLS port wasn't broadcast via mDNS yet, try 5555 if open before giving up.
            if (connectToPhoneSuspend(host, 5555, "", isAuto = false, jumpHome = jumpHome)) return
            _runtime.update { it.copy(connecting = false, statusText = "已配对，尚未连接",
                lastError = "未发现无线调试端口。可填写手机无线调试首页的端口。") }
            return
        }
        delay(400L)
        if (connectToPhoneSuspend(host, port, target?.serviceName.orEmpty(), isAuto = false, jumpHome = jumpHome)) return

        // Stale mDNS port recovery: drop the failed port, re-scan briefly, and retry with a fresh port.
        _runtime.update { rt ->
            rt.copy(
                connecting = true,
                statusText = "连接端口可能已变更，正在重新扫描…",
                discoveredDevices = rt.discoveredDevices.filterNot { it.host == host && it.port == port }
            )
        }
        startMdnsDiscovery()
        val fresh = withTimeoutOrNull(4000L) {
            runtime.mapNotNull { it.discoveredDevices.connectionFor(host, pairingPort) }
                .first { it.port != port }
        }
        if (fresh != null) {
            delay(250L)
            if (connectToPhoneSuspend(host, fresh.port, fresh.serviceName, isAuto = false, jumpHome = jumpHome)) return
        }
        // Final fallback: if phone already has tcpip:5555 open, connect with the paired key.
        connectToPhoneSuspend(host, 5555, "", isAuto = false, jumpHome = jumpHome)
    }

    fun clearNeedsPairPrompt() {
        _runtime.update { it.copy(needsPairHost = null, needsPairKnownConnectPort = null) }
    }

    fun connectToPhone(host: String, port: Int, mDnsServiceName: String = "", isAuto: Boolean = false) {
        scope.launch {
            connectToPhoneSuspend(host.trim(), port, mDnsServiceName, isAuto)
        }
    }

    private suspend fun connectToPhoneSuspend(
        host: String,
        port: Int,
        mDnsServiceName: String,
        isAuto: Boolean,
        jumpHome: Boolean = true
    ): Boolean {
        if (isAuto && !allowAutoConnect()) return false
        if (isAuto && port == 5555 && _config.value.savedDevices.any {
                it.host == host && it.pairedTcpIdentity && !it.autoConnect
            }) return false
        if (host.isBlank() || port !in 1..65535) {
            _runtime.update { it.copy(lastError = "请输入有效的 IP 与端口") }
            return false
        }
        manualDisconnectRequested = false
        autoReconnectJob?.cancel()
        _runtime.update {
            it.copy(
                connecting = true,
                lastError = null,
                statusText = if (isAuto) "正在自动回连 $host:$port..." else "正在连接 $host:$port..."
            )
        }

        val saved = _config.value.savedDevices.firstOrNull { it.host == host }
        val pairedTcp = port == 5555 && (_config.value.pendingPairedHost == host || saved?.pairedTcpIdentity == true)
        val res = adbClient.connect(host, port, timeoutMs = 8_000, pairedSigner = if (pairedTcp) {
            { token -> getOrCreateWirelessKey().sign(token) }
        } else null)
        if (res.isFailure) {
            val err = res.exceptionOrNull()?.message ?: "连接失败"
            val needsPair = !isAuto && port != 5555 && (
                err.contains("尚未与本机配对") ||
                    err.contains("TLS 验证未通过") ||
                    err.contains("配对码")
                )
            _runtime.update {
                it.copy(
                    connected = false,
                    connecting = false,
                    statusText = if (needsPair) "该手机需先配对" else "未连接手机",
                    lastError = if (isAuto || needsPair) null else err,
                    needsPairHost = if (needsPair) host else it.needsPairHost,
                    needsPairKnownConnectPort = if (needsPair) port else it.needsPairKnownConnectPort
                )
            }
            if (!isAuto && !needsPair) showToast(err)
            return false
        }

        // Gather device metadata + real physical screen resolution (wm size)
        val model = adbClient.execShell("getprop ro.product.model").getOrNull()?.trim().orEmpty().ifBlank { "Android 手机" }
        val androidVer = adbClient.execShell("getprop ro.build.version.release").getOrNull()?.trim().orEmpty()
        val sdkInt = adbClient.execShell("getprop ro.build.version.sdk").getOrNull()?.trim()?.toIntOrNull() ?: 34
        val serial = adbClient.execShell("getprop ro.serialno").getOrNull()?.trim().orEmpty().ifBlank { "$host:$port" }
        val wmSizeRaw = adbClient.execShell("wm size").getOrNull().orEmpty()
        val sizeMatch = Regex("""(\d+)\s*x\s*(\d+)""").findAll(wmSizeRaw).lastOrNull()
        val phoneW = sizeMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(360, 4096) ?: 1080
        val phoneH = sizeMatch?.groupValues?.get(2)?.toIntOrNull()?.coerceIn(360, 4096) ?: 2400

        // Push official scrcpy-server.jar if missing or size differs
        _runtime.update { it.copy(statusText = "正在部署 scrcpy 服务端...") }
        val serverBytes = runCatching {
            context.assets.open("scrcpy-server.jar").use { it.readBytes() }
        }.getOrElse {
            _runtime.update { rt -> rt.copy(connecting = false, lastError = "缺少内置 scrcpy-server.jar") }
            adbClient.disconnect()
            return false
        }
        val remoteSize = adbClient.execShell("stat -c %s ${ScrcpyProtocol.REMOTE_SERVER_PATH} 2>/dev/null")
            .getOrNull()?.trim()?.toLongOrNull() ?: -1L
        if (remoteSize != serverBytes.size.toLong()) {
            val pushRes = adbClient.pushBytes(serverBytes, ScrcpyProtocol.REMOTE_SERVER_PATH)
            if (pushRes.isFailure) {
                val err = "部署 scrcpy-server 失败: ${pushRes.exceptionOrNull()?.message}"
                _runtime.update { it.copy(connecting = false, lastError = err) }
                adbClient.disconnect()
                return false
            }
        }

        if (!adbClient.isConnected) {
            _runtime.update { it.copy(connecting = false, connected = false, lastError = "手机连接已断开，请重试") }
            return false
        }
        // Save / update trusted device record
        val existing = _config.value.savedDevices.firstOrNull {
            (serial.isNotBlank() && it.serial == serial) || it.host == host
        }
        val record = PhoneDeviceRecord(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            serial = serial,
            model = model,
            androidVersion = androidVer,
            sdkInt = sdkInt,
            host = host,
            port = port,
            mDnsServiceName = mDnsServiceName.ifBlank { existing?.mDnsServiceName.orEmpty() },
            pairedTcpIdentity = pairedTcp,
            pinnedTcpIp5555 = existing?.pinnedTcpIp5555 ?: (port == 5555),
            autoConnect = if (pairedTcp) existing?.autoConnect == true else if (isAuto) (existing?.autoConnect ?: true) else true,
            lastConnectedMs = System.currentTimeMillis()
        )
        updateConfig { cfg ->
            val others = cfg.savedDevices.filterNot { it.id == record.id }
            cfg.copy(savedDevices = (listOf(record) + others).take(10),
                pendingPairedHost = cfg.pendingPairedHost?.takeUnless { it == host })
        }

        persistLatestConfig()
        _runtime.update {
            it.copy(
                connected = true,
                connecting = false,
                statusText = "已连接 $model",
                activeDevice = record,
                phoneScreenWidth = phoneW,
                phoneScreenHeight = phoneH,
                lastError = null
            )
        }
        showToast("OmniLink 已连接 $model")

        // Stop mDNS discovery once connected to eliminate Wi-Fi multicast jitter during 60fps casting
        stopMdnsDiscovery()

        // Keep device awake even on wireless battery (extend screen_off_timeout to 30min + stayon)
        // so the phone NEVER auto-blanks or locks while connected to OmniLink!
        if (_config.value.stayAwakeWhileConnected) {
            scope.launch {
                runCatching {
                    val prev = adbClient.execShell("settings get system screen_off_timeout", timeoutMs = 3_000L)
                        .getOrNull()?.trim()?.toLongOrNull()
                    if (prev != null && prev in 5_000L..1_799_999L && savedScreenOffTimeoutMs == null) {
                        savedScreenOffTimeoutMs = prev
                    }
                    adbClient.execShell("settings put system screen_off_timeout 1800000", timeoutMs = 3_000L)
                    adbClient.execShell("svc power stayon true", timeoutMs = 3_000L)
                    appliedStayOnPower = true
                }
            }
        }
        // If user enabled immediate screen-off on connect, turn off display on any active sessions
        if (_config.value.turnScreenOffOnConnect) {
            sessions.values.forEach { it.sendDisplayPower(false) }
        }

        // Fetch phone apps list immediately
        refreshRemoteApps()

        // Capture lightweight first-frame phone preview thumbnail for OmniLink gallery card
        scope.launch(Dispatchers.IO) {
            runCatching {
                val b64 = adbClient.execShell("screencap -p | base64 -w 0", timeoutMs = 6_000L)
                    .getOrNull()?.trim().orEmpty()
                if (b64.length > 100) {
                    val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                    val full = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (full != null) {
                        val targetW = 240
                        val targetH = (full.height.toFloat() / full.width.coerceAtLeast(1) * targetW)
                            .toInt().coerceIn(240, 560)
                        val scaled = android.graphics.Bitmap.createScaledBitmap(full, targetW, targetH, true)
                        if (scaled !== full) full.recycle()
                        val dir = java.io.File(context.filesDir, "omnilink_previews").apply { mkdirs() }
                        java.io.FileOutputStream(java.io.File(dir, "phone_${record.id}.jpg")).use { out ->
                            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
                        }
                        scaled.recycle()
                    }
                }
            }
        }

        // Start telemetry & notification monitor loop
        startBackgroundMonitor()

        // Jump to HomeScreen Phone tab if enabled (and not silent reconnect)
        if (jumpHome && _config.value.autoJumpHomeOnConnect && !isAuto) {
            jumpToHomeScreenPhoneTab()
        }

        return true
    }

    fun disconnectPhone() {
        appRefreshJob?.cancel()
        manualDisconnectRequested = true
        autoReconnectJob?.cancel()
        monitorJob?.cancel()
        val wasConnected = adbClient.isConnected
        val shouldMuteBeforeDisconnect = _config.value.mutePhoneOnMirrorClose &&
            sessions.values.any { it.mode == PhoneSessionMode.FULL_MIRROR }
        val shouldRestoreStayOn = appliedStayOnPower
        val restoreTimeout = savedScreenOffTimeoutMs
        appliedStayOnPower = false
        savedScreenOffTimeoutMs = null
        if (wasConnected && (_config.value.lockPhoneOnDisconnect || shouldMuteBeforeDisconnect || singleAppCompatApplied || shouldRestoreStayOn || restoreTimeout != null)) {
            scope.launch {
                if (shouldMuteBeforeDisconnect) {
                    mutePhoneMediaVolume()
                }
                if (restoreTimeout != null) {
                    runCatching { adbClient.execShell("settings put system screen_off_timeout $restoreTimeout", timeoutMs = 3_000L) }
                }
                if (shouldRestoreStayOn) {
                    runCatching { adbClient.execShell("svc power stayon false", timeoutMs = 3_000L) }
                }
                if (_config.value.lockPhoneOnDisconnect) {
                    runCatching { adbClient.execShell("input keyevent 223") }
                }
                closeAllSessions(silent = true)
                restoreSingleAppCompatSettings()
                adbClient.disconnect()
            }
        } else {
            closeAllSessions(silent = true)
            adbClient.disconnect()
        }
        _runtime.update {
            it.copy(
                connected = false,
                connecting = false,
                statusText = "已断开手机连接",
                activeDevice = null,
                remoteApps = emptyList(),
                activeSessions = emptyList()
            )
        }
    }

    @Volatile
    private var appliedStayOnPower: Boolean = false
    @Volatile
    private var savedScreenOffTimeoutMs: Long? = null

    /**
     * Blind-unlocks a phone whose lockscreen PIN/password page is hidden by Android FLAG_SECURE.
     * Wakes the screen, swipes up to open the PIN/password pad, injects the password + Enter,
     * and optionally turns the physical display back off afterward.
     */
    fun quickUnlockPhone(
        password: String,
        rememberPassword: Boolean = false,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (!adbClient.isConnected) {
            onResult(false, "未连接手机")
            return
        }
        if (password.isBlank()) {
            onResult(false, "请输入解锁密码或 PIN")
            return
        }
        if (rememberPassword) {
            updateConfig { it.copy(savedUnlockPassword = password) }
        }
        scope.launch {
            val result = runCatching {
                val w = _runtime.value.phoneScreenWidth.coerceAtLeast(720)
                val h = _runtime.value.phoneScreenHeight.coerceAtLeast(1280)
                adbClient.execShell("input keyevent 224", timeoutMs = 3_000L)
                delay(220L)
                adbClient.execShell(
                    "input swipe ${w / 2} ${(h * 0.82f).toInt()} ${w / 2} ${(h * 0.25f).toInt()} 220",
                    timeoutMs = 3_000L
                )
                delay(420L)
                val escaped = password.replace("'", "'\\''")
                adbClient.execShell("input text '$escaped'", timeoutMs = 4_000L)
                delay(140L)
                adbClient.execShell("input keyevent 66", timeoutMs = 3_000L)
                if (_config.value.turnScreenOffOnConnect || _config.value.turnScreenOffOnMirror) {
                    delay(650L)
                    sessions.values.forEach { it.sendDisplayPower(false) }
                }
            }
            if (result.isSuccess) {
                showToast("已发送解锁密码")
                onResult(true, "已发送解锁密码")
            } else {
                val msg = "解锁发送失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                showToast(msg)
                onResult(false, msg)
            }
        }
    }

    fun clearSavedUnlockPassword() {
        updateConfig { it.copy(savedUnlockPassword = "") }
        showToast("已清除记住的解锁密码")
    }

    fun pinRemoteTcpIp5555() {
        scope.launch {
            val res = adbClient.enableTcpIpPort(5555)
            if (res.isSuccess) {
                _runtime.value.activeDevice?.let { dev ->
                    updateConfig { cfg ->
                        cfg.copy(savedDevices = cfg.savedDevices.map {
                            if (it.id == dev.id) it.copy(port = 5555, pinnedTcpIp5555 = true) else it
                        })
                    }
                }
                showToast("已为手机开启固定 5555 无线端口")
            } else {
                showToast("开启 5555 端口失败: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun jumpToHomeScreenPhoneTab() {
        runCatching {
            val intent = Intent(context, HomeScreenWindow::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra(EXTRA_INITIAL_HOME_TAB, HOME_TAB_PHONE)
            }
            context.startActivity(intent)
        }.onFailure { Log.w(TAG, "Jump to HomeScreen failed: ${it.message}") }
    }

    // endregion

    // region Remote App Catalog (via scrcpy-server native list_apps=true)

    private val appRefreshLock = Mutex()
    @Volatile private var appRefreshJob: Job? = null

    @Synchronized
    fun refreshRemoteApps() {
        if (!adbClient.isConnected) return
        appRefreshJob?.cancel()
        appRefreshJob = scope.launch {
            appRefreshLock.withLock {
                if (!adbClient.isConnected) return@withLock
                _runtime.update { it.copy(loadingApps = true) }
                try {
                    loadRemoteApps()
                } finally {
                    _runtime.update { it.copy(loadingApps = false) }
                }
            }
        }
    }

    private suspend fun CoroutineScope.loadRemoteApps() {
        val pinned = _config.value.pinnedAppPackages
        val safeSerial = (_runtime.value.activeDevice?.serial ?: "default")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val iconDir = File(File(context.filesDir, "omnilink_icons"), safeSerial).apply { mkdirs() }

        // 1. Ensure tiny 5KB dual-layer icon extractor dex is deployed on phone
        val remoteDex = "/data/local/tmp/omniquest-icon-dumper-v2.dex"
        val dexReady = runCatching {
            val dexBytes = context.assets.open("phone-icon-dumper.dex").use { it.readBytes() }
            val remoteSize = adbClient.execShell("stat -c %s $remoteDex 2>/dev/null")
                .getOrNull()?.trim()?.toLongOrNull() ?: -1L
            if (remoteSize != dexBytes.size.toLong()) {
                adbClient.pushBytes(dexBytes, remoteDex).isSuccess
            } else true
        }.getOrDefault(false)
        ensureActive()

        if (dexReady) {
            // Phase A: Fast metadata scan (<100ms) -> immediately serve all version-matched cached icons!
            val metaRaw = adbClient.execShell(
                "CLASSPATH=$remoteDex app_process / com.omniquest.iconhelper.Main --meta-only",
                timeoutMs = 15_000L
            ).getOrNull().orEmpty()

            val metaEntries = parseMetaOutput(metaRaw)
            if (metaEntries.isNotEmpty()) {
                val sortedMeta = metaEntries.sortedWith(
                    compareByDescending<Triple<String, Long, String>> { it.first in pinned }
                        .thenBy { it.third.lowercase() }
                )
                val missingFast = mutableListOf<String>()
                val missingLayers = mutableListOf<String>()

                val initialApps = sortedMeta.map { (pkg, ver, label) ->
                    val base = "${pkg}_v${ver}"
                    val fullFile = File(iconDir, "$base.webp").takeIf { it.exists() && it.length() > 0L }
                        ?: File(iconDir, "$base.png").takeIf { it.exists() && it.length() > 0L }
                    val bgFile = File(iconDir, "${base}_bg.webp").takeIf { it.exists() && it.length() > 0L }
                        ?: File(iconDir, "${base}_bg.png").takeIf { it.exists() && it.length() > 0L }
                    val fgFile = File(iconDir, "${base}_fg.webp").takeIf { it.exists() && it.length() > 0L }
                        ?: File(iconDir, "${base}_fg.png").takeIf { it.exists() && it.length() > 0L }
                    val noLayersMarker = File(iconDir, "${base}.nolayers-v2")
                    if (fullFile == null) {
                        missingFast += pkg
                    }
                    if ((bgFile == null || fgFile == null) && !noLayersMarker.exists()) {
                        missingLayers += pkg
                    }
                    PhoneAppInfo(
                        packageName = pkg,
                        label = label,
                        isSystem = false,
                        pinned = pkg in pinned,
                        versionCode = ver,
                        iconPath = fullFile?.absolutePath.orEmpty(),
                        iconBgPath = bgFile?.absolutePath.orEmpty(),
                        iconFgPath = fgFile?.absolutePath.orEmpty()
                    )
                }

                val appMap = initialApps.associateBy { it.packageName }.toMutableMap()
                fun publishIcons() {
                    _runtime.update {
                        val currentPins = _config.value.pinnedAppPackages
                        it.copy(remoteApps = appMap.values
                            .map { app -> app.copy(pinned = app.packageName in currentPins) }
                            .sortedWith(compareByDescending<PhoneAppInfo> { app -> app.pinned }
                                .thenBy { app -> app.label.lowercase() }))
                    }
                }
                publishIcons()

                // Stage 1 (Ultra-Fast): 96x96 WebP single-layer icons in small batches (page 1 first!)
                if (missingFast.isNotEmpty()) {
                    for (batch in missingFast.chunked(15)) {
                        if (!adbClient.isConnected) break
                        val rawFast = adbClient.execShell(
                            "CLASSPATH=$remoteDex app_process / com.omniquest.iconhelper.Main --fast-only --pkgs=${batch.joinToString(",")}",
                            timeoutMs = 15_000L
                        ).getOrNull().orEmpty()
                        ensureActive()
                        for (line in rawFast.lineSequence()) {
                            if (!line.startsWith("FAST\t")) continue
                            val parts = line.split('\t')
                            if (parts.size < 5) continue
                            val pkg = parts[1].trim()
                            val ver = parts[2].trim().toLongOrNull() ?: 0L
                            val label = parts[3].trim().ifBlank { pkg.substringAfterLast('.') }
                            val prev = appMap[pkg] ?: continue
                            if (pkg !in batch || prev.versionCode != ver) continue
                            val b64 = parts[4].trim()
                            iconDir.listFiles { f -> f.name.startsWith("${pkg}_v") && !f.name.startsWith("${pkg}_v${ver}") }
                                ?.forEach { runCatching { it.delete() } }
                            val path = saveBase64Bytes(b64, File(iconDir, "${pkg}_v${ver}.webp"), "ordinary")
                            if (path.isNotEmpty()) appMap[pkg] = prev.copy(label = label, iconPath = path)
                        }
                        publishIcons()
                    }
                }
                _runtime.update { it.copy(loadingApps = false) }

                // Stage 2 (Silent Background): Upgrade to 160x160 dual-layer AdaptiveIcon WebP smoothly
                if (missingLayers.isNotEmpty() && adbClient.isConnected) {
                    for (batch in missingLayers.chunked(10)) {
                        if (!adbClient.isConnected) break
                        val rawLayers = adbClient.execShell(
                            "CLASSPATH=$remoteDex app_process / com.omniquest.iconhelper.Main --layers-only --pkgs=${batch.joinToString(",")}",
                            timeoutMs = 20_000L
                        ).getOrNull().orEmpty()
                        ensureActive()
                        var changed = false
                        for (line in rawLayers.lineSequence()) {
                            val parts = line.split('\t')
                            if (parts.size < 3) continue
                            val pkg = parts[1]
                            val ver = parts[2].toLongOrNull() ?: continue
                            val prev = appMap[pkg] ?: continue
                            if (pkg !in batch || prev.versionCode != ver || prev.iconPath.isEmpty()) continue
                            val base = "${pkg}_v${ver}"
                            if (parts[0] == "NO_LAYERS") {
                                runCatching { File(iconDir, "$base.nolayers-v2").createNewFile() }
                                continue
                            }
                            if (parts[0] != "LAYERS" || parts.size < 5) continue
                            val bgPath = saveBase64Bytes(parts[3], File(iconDir, "${base}_bg.webp"), "background")
                            val fgPath = saveBase64Bytes(parts[4], File(iconDir, "${base}_fg.webp"), "foreground")
                            if (bgPath.isNotEmpty() && fgPath.isNotEmpty()) {
                                appMap[pkg] = prev.copy(iconBgPath = bgPath, iconFgPath = fgPath)
                                changed = true
                            }
                        }
                        if (changed) publishIcons()
                        delay(120L)
                    }
                }
                return
            }
        }

        // Fallback to scrcpy-server list_apps=true
        val ver = _runtime.value.serverVersion
        val cmd = "CLASSPATH=${ScrcpyProtocol.REMOTE_SERVER_PATH} " +
            "app_process / com.genymobile.scrcpy.Server $ver list_apps=true cleanup=false"
        val output = adbClient.execShell(cmd, timeoutMs = 15_000L).getOrNull().orEmpty()
        val parsed = parseScrcpyListApps(output, pinned)
        val finalApps = if (parsed.isNotEmpty()) parsed else fallbackListPackages(pinned)
        _runtime.update {
            it.copy(
                remoteApps = finalApps,
                loadingApps = false
            )
        }
    }

    private fun parseMetaOutput(raw: String): List<Triple<String, Long, String>> {
        val out = mutableListOf<Triple<String, Long, String>>()
        for (line in raw.lineSequence()) {
            if (!line.startsWith("META\t")) continue
            val parts = line.split('\t')
            if (parts.size < 4) continue
            val pkg = parts[1].trim()
            val ver = parts[2].trim().toLongOrNull() ?: 0L
            val label = parts[3].trim().ifBlank { pkg.substringAfterLast('.') }
            if (pkg.isNotEmpty()) out += Triple(pkg, ver, label)
        }
        return out.distinctBy { it.first }
    }

    private fun parseIcon2Output(raw: String, iconDir: File, pinned: Set<String>): List<PhoneAppInfo> {
        val list = mutableListOf<PhoneAppInfo>()
        for (line in raw.lineSequence()) {
            if (!line.startsWith("ICON2\t")) continue
            val parts = line.split('\t')
            if (parts.size < 7) continue
            val pkg = parts[1].trim()
            val ver = parts[2].trim().toLongOrNull() ?: 0L
            val label = parts[3].trim().ifBlank { pkg.substringAfterLast('.') }
            val fullB64 = parts[4].trim()
            val bgB64 = parts[5].trim()
            val fgB64 = parts[6].trim()

            // Prune stale cached versions of this package
            iconDir.listFiles { f -> f.name.startsWith("${pkg}_v") && !f.name.startsWith("${pkg}_v${ver}") }
                ?.forEach { runCatching { it.delete() } }

            val base = "${pkg}_v${ver}"
            val fullPath = saveBase64Png(fullB64, File(iconDir, "$base.png"))
            val bgPath = saveBase64Png(bgB64, File(iconDir, "${base}_bg.png"))
            val fgPath = saveBase64Png(fgB64, File(iconDir, "${base}_fg.png"))

            list += PhoneAppInfo(
                packageName = pkg,
                label = label,
                isSystem = false,
                pinned = pkg in pinned,
                versionCode = ver,
                iconPath = fullPath,
                iconBgPath = bgPath,
                iconFgPath = fgPath
            )
        }
        return list
    }

    private fun saveBase64Bytes(b64: String, outFile: File, kind: String = "ordinary"): String {
        return runCatching {
            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (BuildConfig.DEBUG && outFile.name.startsWith("com.android.settings_v")) {
                Log.d(TAG, "Settings icon $kind bytes=${bytes.size} decoded=${bitmap?.let { "${it.width}x${it.height}" } ?: "false"}")
            }
            if (bitmap == null) return ""
            bitmap.recycle()
            val temporary = File.createTempFile("icon-", ".tmp", outFile.parentFile)
            try {
                temporary.writeBytes(bytes)
                if (temporary.renameTo(outFile)) outFile.absolutePath else ""
            } finally {
                temporary.delete()
            }
        }.getOrDefault("")
    }

    private fun saveBase64Png(b64: String, outFile: File): String = saveBase64Bytes(b64, outFile)

    /**
     * Parses `scrcpy-server list_apps=true` lines of the form:
     * ` * YouTube                      com.google.android.youtube`
     * ` - Settings                     com.android.settings`
     */
    private fun parseScrcpyListApps(raw: String, pinned: Set<String>): List<PhoneAppInfo> {
        val result = mutableListOf<PhoneAppInfo>()
        val lineRegex = Regex("""^\s*([*\-])\s+(.+?)\s{2,}([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)\s*$""")
        for (line in raw.lineSequence()) {
            val m = lineRegex.matchEntire(line) ?: continue
            val marker = m.groupValues[1]
            val label = m.groupValues[2].trim()
            val pkg = m.groupValues[3].trim()
            result += PhoneAppInfo(
                packageName = pkg,
                label = label.ifBlank { pkg.substringAfterLast('.') },
                isSystem = marker == "*",
                pinned = pkg in pinned
            )
        }
        return result
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<PhoneAppInfo> { it.pinned }.thenBy { it.isSystem }.thenBy { it.label.lowercase() })
    }

    private suspend fun fallbackListPackages(pinned: Set<String>): List<PhoneAppInfo> {
        val raw = adbClient.execShell("pm list packages -3").getOrNull().orEmpty()
        return raw.lineSequence()
            .mapNotNull { it.trim().removePrefix("package:").takeIf { p -> p.contains('.') } }
            .map { pkg ->
                PhoneAppInfo(
                    packageName = pkg,
                    label = pkg.substringAfterLast('.').replaceFirstChar { c -> c.uppercase() },
                    isSystem = false,
                    pinned = pkg in pinned
                )
            }
            .sortedWith(compareByDescending<PhoneAppInfo> { it.pinned }.thenBy { it.label.lowercase() })
            .toList()
    }

    // endregion

    // region Multi-Window Session Management

    fun getSession(sessionId: String): ScrcpySession? = sessions[sessionId]

    @Synchronized
    fun openPhoneAppWindow(app: PhoneAppInfo, launcherContext: Context = context) {
        if (!adbClient.isConnected) {
            showToast("请先连接手机")
            return
        }
        // If this app already has an active window, bring it forward or inform user
        val existing = sessions.values.firstOrNull {
            it.mode == PhoneSessionMode.SINGLE_APP && it.packageName == app.packageName
        }
        if (existing != null) {
            launchWindowActivity(launcherContext, existing.sessionId)
            return
        }
        launchWindowActivity(launcherContext, createPhoneAppSession(app).sessionId)
    }

    @Synchronized
    internal fun openSpatialPhoneSession(packageName: String, mirror: Boolean): ScrcpySession {
        check(adbClient.isConnected) { "请先连接手机" }
        return if (mirror) createMirrorSession() else {
            val app = _runtime.value.remoteApps.firstOrNull { it.packageName == packageName }
                ?: error("手机应用已不在当前设备的应用列表中")
            createPhoneAppSession(app)
        }
    }

    private fun createPhoneAppSession(app: PhoneAppInfo): ScrcpySession {
        enforceMaxSessions()
        val cfg = _config.value
        val profile = cfg.appProfiles[app.packageName]
        val aspect = profile?.aspectMode ?: cfg.defaultAspectMode
        val session = ScrcpySession(
            packageName = app.packageName,
            appLabel = app.label,
            mode = PhoneSessionMode.SINGLE_APP,
            initialAspectMode = aspect,
            adbClient = adbClient,
            configProvider = { _config.value },
            ownsPhoneAudio = { it == audioOwnerId },
            onRemoteClipboard = ::handleRemoteClipboard,
            onSessionError = ::handleSessionError,
            beforeSingleAppStart = ::ensureSingleAppCompatSettings
        )
        sessions[session.sessionId] = session
        if (audioOwnerId == null && session.mode != PhoneSessionMode.CAMERA_PIP) {
            audioOwnerId = session.sessionId
        }
        session.start(
            customDpi = profile?.customDpi ?: 0,
            qualityOverride = profile?.qualityPreset,
            initialMuted = profile?.muted ?: false
        )
        publishSessionSummaries()
        return session
    }

    @Synchronized
    fun openFullMirrorWindow(launcherContext: Context = context) {
        if (!adbClient.isConnected) {
            showToast("请先连接手机")
            return
        }
        val existing = sessions.values.firstOrNull { it.mode == PhoneSessionMode.FULL_MIRROR }
        if (existing != null) {
            if (existing.state.value.error != null) existing.restartStream()
            launchMirrorWindowActivity(launcherContext, existing.sessionId)
            return
        }
        launchMirrorWindowActivity(launcherContext, createMirrorSession().sessionId)
    }

    private fun createMirrorSession(): ScrcpySession {
        enforceMaxSessions()
        val deviceName = _runtime.value.activeDevice?.model ?: "手机主屏"
        val session = ScrcpySession(
            packageName = "",
            appLabel = "$deviceName · 整机镜像",
            mode = PhoneSessionMode.FULL_MIRROR,
            initialAspectMode = PhoneAspectMode.PORTRAIT_9_16,
            adbClient = adbClient,
            configProvider = { _config.value },
            ownsPhoneAudio = { it == audioOwnerId },
            onRemoteClipboard = ::handleRemoteClipboard,
            onSessionError = ::handleSessionError
        )
        sessions[session.sessionId] = session
        if (audioOwnerId == null && session.mode != PhoneSessionMode.CAMERA_PIP) {
            audioOwnerId = session.sessionId
        }
        session.start()
        publishSessionSummaries()
        return session
    }

    @Synchronized
    fun openCameraPipWindow(launcherContext: Context = context) {
        if (!adbClient.isConnected) {
            showToast("请先连接手机")
            return
        }
        val existing = sessions.values.firstOrNull { it.mode == PhoneSessionMode.CAMERA_PIP }
        if (existing != null) {
            launchWindowActivity(launcherContext, existing.sessionId)
            return
        }
        val session = ScrcpySession(
            packageName = "",
            appLabel = "手机相机画中画",
            mode = PhoneSessionMode.CAMERA_PIP,
            initialAspectMode = PhoneAspectMode.LANDSCAPE_16_9,
            adbClient = adbClient,
            configProvider = { _config.value },
            ownsPhoneAudio = { it == audioOwnerId },
            onRemoteClipboard = ::handleRemoteClipboard,
            onSessionError = ::handleSessionError
        )
        sessions[session.sessionId] = session
        if (audioOwnerId == null && session.mode != PhoneSessionMode.CAMERA_PIP) {
            audioOwnerId = session.sessionId
        }
        session.start()
        publishSessionSummaries()
        launchWindowActivity(launcherContext, session.sessionId)
    }

    private fun enforceMaxSessions() {
        val limit = _config.value.maxConcurrentAppWindows.coerceIn(1, 6)
        if (sessions.size >= limit) {
            sessions.keys.firstOrNull()?.let { closeSession(it) }
        }
    }

    private fun launchMirrorWindowActivity(
        launcherContext: Context,
        sessionId: String,
        widthOverride: Int = 0,
        heightOverride: Int = 0
    ) {
        val rt = _runtime.value
        val sessionState = sessions[sessionId]?.state?.value
        val rawW: Int
        val rawH: Int
        when {
            widthOverride > 0 && heightOverride > 0 -> {
                rawW = widthOverride
                rawH = heightOverride
            }
            sessionState != null && sessionState.connected && sessionState.videoWidth > 0 && sessionState.videoHeight > 0 -> {
                val swapped = sessionState.localRotationDeg == 90 || sessionState.localRotationDeg == 270
                rawW = if (swapped) sessionState.videoHeight else sessionState.videoWidth
                rawH = if (swapped) sessionState.videoWidth else sessionState.videoHeight
            }
            else -> {
                rawW = rt.phoneScreenWidth
                rawH = rt.phoneScreenHeight
            }
        }
        val pw = rawW.coerceAtLeast(360)
        val ph = rawH.coerceAtLeast(360)
        val ratio = pw.toFloat() / ph.toFloat()
        val shape = MirrorWindowShape.fromSize(pw, ph)
        val density = launcherContext.resources.displayMetrics.density
        val targetWidthDp: Float
        val targetHeightDp: Float
        when (shape) {
            MirrorWindowShape.LANDSCAPE -> {
                targetWidthDp = 840f
                targetHeightDp = (targetWidthDp / ratio).coerceIn(340f, 640f)
            }
            MirrorWindowShape.UNFOLDED -> {
                if (ratio >= 1f) {
                    targetWidthDp = 820f
                    targetHeightDp = (targetWidthDp / ratio).coerceIn(560f, 820f)
                } else {
                    targetHeightDp = 820f
                    targetWidthDp = (targetHeightDp * ratio).coerceIn(560f, 820f)
                }
            }
            MirrorWindowShape.PORTRAIT -> {
                targetHeightDp = 840f
                targetWidthDp = (targetHeightDp * ratio).coerceIn(340f, 620f)
            }
        }
        val opts = android.app.ActivityOptions.makeBasic().apply {
            setLaunchBounds(
                android.graphics.Rect(
                    0,
                    0,
                    (targetWidthDp * density).toInt(),
                    (targetHeightDp * density).toInt()
                )
            )
        }
        val targetClass = when (shape) {
            MirrorWindowShape.LANDSCAPE -> PhoneMirrorLandscapeWindowActivity::class.java
            MirrorWindowShape.UNFOLDED -> when {
                ratio <= 0.865f -> PhoneMirrorFoldableSlimWindowActivity::class.java
                ratio <= 0.94f -> PhoneMirrorFoldablePortraitWindowActivity::class.java
                ratio <= 1.06f -> PhoneMirrorFoldableWindowActivity::class.java
                else -> PhoneMirrorFoldableWideWindowActivity::class.java
            }
            MirrorWindowShape.PORTRAIT -> when {
                ratio <= 0.436f -> PhoneMirrorPortrait21x9WindowActivity::class.java
                ratio <= 0.464f -> PhoneMirrorWindowActivity::class.java
                ratio <= 0.505f -> PhoneMirrorPortrait19x9WindowActivity::class.java
                else -> PhoneMirrorPortrait16x9WindowActivity::class.java
            }
        }
        val intent = Intent(launcherContext, targetClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            putExtra(PhoneAppWindowActivity.EXTRA_SESSION_ID, sessionId)
        }
        launcherContext.startActivity(intent, opts.toBundle())
    }

    fun reopenMirrorWindowForOrientation(
        currentActivity: PhoneAppWindowActivity,
        sessionId: String,
        effectiveWidth: Int,
        effectiveHeight: Int
    ) {
        if (sessions[sessionId] == null) return
        currentActivity.preserveSessionOnFinish = true
        launchMirrorWindowActivity(
            launcherContext = currentActivity,
            sessionId = sessionId,
            widthOverride = effectiveWidth,
            heightOverride = effectiveHeight
        )
        currentActivity.finishAndRemoveTask()
    }

    private fun launchWindowActivity(launcherContext: Context, sessionId: String) {
        val intent = Intent(launcherContext, PhoneAppWindowActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
            putExtra(PhoneAppWindowActivity.EXTRA_SESSION_ID, sessionId)
        }
        launcherContext.startActivity(intent)
    }

    suspend fun stopWindowApp(sessionId: String): Result<Unit> {
        val session = sessions[sessionId]
        val pkg = session?.packageName.orEmpty()
        if (session?.mode != PhoneSessionMode.SINGLE_APP ||
            !pkg.matches(Regex("""[A-Za-z_][A-Za-z0-9_.]*"""))
        ) return Result.failure(IllegalStateException("当前软件窗口已关闭"))
        return adbClient.execShell("am force-stop --user current $pkg && echo OMNILINK_STOPPED")
            .mapCatching { output ->
                check(output.lineSequence().any { it.trim() == "OMNILINK_STOPPED" }) { "手机未能关闭软件" }
            }
    }

    private suspend fun mutePhoneMediaVolume() {
        if (!adbClient.isConnected) return
        runCatching {
            adbClient.execShell(
                "cmd media_session volume --stream 3 --set 0 >/dev/null 2>&1 || media volume --stream 3 --set 0 >/dev/null 2>&1",
                timeoutMs = 3_000L
            )
        }
    }

    @Synchronized
    fun closeSession(sessionId: String) {
        val s = sessions.remove(sessionId)
        s?.close()
        if (s?.mode == PhoneSessionMode.FULL_MIRROR && _config.value.mutePhoneOnMirrorClose) {
            scope.launch { mutePhoneMediaVolume() }
        }
        if (audioOwnerId == sessionId) {
            val successor = sessions.values.firstOrNull {
                it.mode != PhoneSessionMode.CAMERA_PIP && it.state.value.error == null
            }
            audioOwnerId = successor?.sessionId
            if (_config.value.audioEnabled) successor?.restartStream()
        }
        if (sessions.values.none { it.mode == PhoneSessionMode.SINGLE_APP }) {
            scope.launch { restoreSingleAppCompatSettings() }
        }
        publishSessionSummaries()
    }

    @Synchronized
    fun closeAllSessions(silent: Boolean = false) {
        val all = sessions.values.toList()
        sessions.clear()
        audioOwnerId = null
        all.forEach { it.close() }
        if (all.any { it.mode == PhoneSessionMode.FULL_MIRROR } && _config.value.mutePhoneOnMirrorClose) {
            scope.launch { mutePhoneMediaVolume() }
        }
        scope.launch { restoreSingleAppCompatSettings() }
        publishSessionSummaries()
        if (!silent) showToast("已关闭全部手机应用窗口")
    }

    private fun parseGlobalSettingValue(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        return trimmed.takeIf { it.matches(Regex("""[A-Za-z0-9_.-]+""")) }
    }

    private suspend fun ensureSingleAppCompatSettings() {
        singleAppCompatLock.withLock {
            if (singleAppCompatApplied || !adbClient.isConnected) return
            val origResizable = parseGlobalSettingValue(
                adbClient.execShell("settings get global force_resizable_activities", 4_000L).getOrNull()
            )
            val origFreeform = parseGlobalSettingValue(
                adbClient.execShell("settings get global enable_freeform_support", 4_000L).getOrNull()
            )
            savedSingleAppCompat = SavedGlobalSettings(origResizable, origFreeform)
            singleAppCompatApplied = true
            if (origResizable != "1") {
                adbClient.execShell("settings put global force_resizable_activities 1", 4_000L)
                    .onFailure { Log.w(TAG, "Failed to set force_resizable_activities=1: ${it.message}") }
            }
            if (origFreeform != "1") {
                adbClient.execShell("settings put global enable_freeform_support 1", 4_000L)
                    .onFailure { Log.w(TAG, "Failed to set enable_freeform_support=1: ${it.message}") }
            }
        }
    }

    private suspend fun restoreSingleAppCompatSettings() {
        singleAppCompatLock.withLock {
            if (!singleAppCompatApplied) return
            if (sessions.values.any { it.mode == PhoneSessionMode.SINGLE_APP }) return
            val saved = savedSingleAppCompat
            singleAppCompatApplied = false
            savedSingleAppCompat = null
            if (!adbClient.isConnected) return
            restoreGlobalSetting("force_resizable_activities", saved?.forceResizable)
            restoreGlobalSetting("enable_freeform_support", saved?.enableFreeform)
        }
    }

    private suspend fun restoreGlobalSetting(key: String, originalValue: String?) {
        if (originalValue == "1") return
        val cmd = if (originalValue == null) {
            "settings delete global $key"
        } else {
            "settings put global $key $originalValue"
        }
        adbClient.execShell(cmd, 4_000L)
            .onFailure { Log.w(TAG, "Failed to restore global setting $key: ${it.message}") }
    }

    private fun handleSessionError(error: String) {
        publishSessionSummaries()
        showToast("窗口已断开: $error")
    }

    private fun publishSessionSummaries() {
        val list = sessions.values.map { s ->
            val st = s.state.value
            ActivePhoneSessionSummary(
                sessionId = s.sessionId,
                packageName = s.packageName,
                appLabel = s.appLabel,
                mode = s.mode,
                aspectMode = st.aspectMode,
                width = st.videoWidth,
                height = st.videoHeight,
                currentFps = st.fps,
                muted = st.muted,
                screenOff = st.screenOff
            )
        }
        _runtime.update { it.copy(activeSessions = list) }
    }

    // endregion

    // region Bidirectional Clipboard Sync

    private fun setupQuestClipboardListener() {
        runCatching {
            clipboardManager?.addPrimaryClipChangedListener {
                if (!_config.value.clipboardSyncEnabled || !adbClient.isConnected) return@addPrimaryClipChangedListener
                val clip = clipboardManager.primaryClip ?: return@addPrimaryClipChangedListener
                if (clip.itemCount == 0) return@addPrimaryClipChangedListener
                val text = clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
                if (text.isBlank() || text == lastSyncedClipboardText) return@addPrimaryClipChangedListener
                lastSyncedClipboardText = text
                sessions.values.forEach { it.sendClipboard(text, paste = false) }
                appendClipboardHistory(text, "Quest")
            }
        }
    }

    private fun handleRemoteClipboard(text: String) {
        if (!_config.value.clipboardSyncEnabled || text.isBlank() || text == lastSyncedClipboardText) return
        lastSyncedClipboardText = text
        scope.launch(Dispatchers.Main) {
            runCatching {
                clipboardManager?.setPrimaryClip(ClipData.newPlainText("OmniLink", text))
            }
        }
        appendClipboardHistory(text, "手机")
        showToast("已从手机同步剪贴板")
    }

    fun copyToBothClipboards(text: String) {
        if (text.isBlank()) return
        lastSyncedClipboardText = text
        scope.launch(Dispatchers.Main) {
            runCatching {
                clipboardManager?.setPrimaryClip(ClipData.newPlainText("OmniLink", text))
            }
        }
        sessions.values.forEach { it.sendClipboard(text, paste = false) }
        showToast("已复制到剪贴板")
    }

    private fun appendClipboardHistory(text: String, source: String) {
        updateConfig { cfg ->
            val entry = ClipboardHistoryEntry(text = text.take(500), source = source)
            val dedup = cfg.clipboardHistory.filterNot { it.text == entry.text }
            cfg.copy(clipboardHistory = (listOf(entry) + dedup).take(20))
        }
    }

    fun clearClipboardHistory() {
        updateConfig { it.copy(clipboardHistory = emptyList()) }
    }

    // endregion

    // region Background Telemetry, Notifications & OTP Extraction

    private fun startBackgroundMonitor() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            var tick = 0
            while (isActive && adbClient.isConnected) {
                publishSessionSummaries()
                val streaming = sessions.isNotEmpty()
                val batteryMod = if (streaming) 15 else 4
                val notifMod = if (streaming) 10 else 3
                if (tick % batteryMod == 0) {
                    pollPhoneBattery()
                }
                if (tick % notifMod == 0 && _config.value.notificationForwardEnabled) {
                    pollPhoneNotifications()
                }
                tick++
                delay(2_000L)
            }
        }
    }

    private suspend fun pollPhoneBattery() {
        val raw = adbClient.execShell("dumpsys battery | grep level", timeoutMs = 4_000L).getOrNull().orEmpty()
        val lvl = Regex("""level:\s*(\d+)""").find(raw)?.groupValues?.get(1)?.toIntOrNull()
        if (lvl != null) {
            _runtime.update { it.copy(batteryPercent = lvl) }
        }
    }

    private suspend fun pollPhoneNotifications() {
        val raw = adbClient.execShell("dumpsys notification --noredact", timeoutMs = 6_000L).getOrNull().orEmpty()
        if (raw.isBlank()) return
        val items = mutableListOf<PhoneNotificationItem>()
        val blocks = raw.split("NotificationRecord(")
        val otpRegex = Regex("""(?:验证码|校验码|动态码|code|OTP)[^\d]{0,12}(\d{4,8})""", RegexOption.IGNORE_CASE)
        for (block in blocks.drop(1).take(15)) {
            val pkg = Regex("""pkg=([^\s]+)""").find(block)?.groupValues?.get(1) ?: continue
            if (pkg == "android" || pkg == "com.android.systemui") continue
            val title = Regex("""android\.title=String \(([^)]+)\)""").find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val text = Regex("""android\.text=String \(([^)]+)\)""").find(block)?.groupValues?.get(1)?.trim().orEmpty()
            if (title.isBlank() && text.isBlank()) continue
            val otp = if (_config.value.otpAutoExtractEnabled) {
                otpRegex.find("$title $text")?.groupValues?.get(1)
            } else null
            val appLabel = _runtime.value.remoteApps.firstOrNull { it.packageName == pkg }?.label
                ?: pkg.substringAfterLast('.')
            items += PhoneNotificationItem(
                id = "$pkg:${title.hashCode()}:${text.hashCode()}",
                packageName = pkg,
                appLabel = appLabel,
                title = title.ifBlank { appLabel },
                text = text,
                otpCode = otp
            )
        }
        val latestOtp = items.firstOrNull { it.otpCode != null }
        _runtime.update {
            it.copy(
                recentNotifications = items.distinctBy { n -> n.id }.take(12),
                latestOtpBanner = latestOtp ?: it.latestOtpBanner
            )
        }
    }

    fun dismissOtpBanner() {
        _runtime.update { it.copy(latestOtpBanner = null) }
    }

    // endregion

    // region Bidirectional File Transfer, Remote File Manager & ADB Shell

    data class RemoteFileEntry(
        val name: String,
        val path: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val modifiedText: String,
        val childCount: Int = 0
    )

    suspend fun execPhoneShell(command: String, timeoutMs: Long = 15_000L): Result<String> {
        if (!adbClient.isConnected) return Result.failure(IllegalStateException("手机未连接"))
        return adbClient.execShell(command, timeoutMs = timeoutMs)
    }

    internal val files = PhoneTransport(context, this)

    fun openForeground(window: Context) {
        scope.launch {
            val pkg = foreground(execPhoneShell("dumpsys activity activities").getOrNull().orEmpty())
                ?: foreground(execPhoneShell("dumpsys window windows").getOrNull().orEmpty())
            val home = execPhoneShell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
                .getOrNull()?.trim()?.substringAfterLast('\n')?.substringBefore('/')
            withContext(Dispatchers.Main) {
                val reason = when {
                    pkg == null || pkg == home || pkg == "com.android.systemui" || pkg.contains("launcher",true) ->
                        "请先在手机镜像中打开一个应用"
                    sessions.values.any { it.packageName == pkg && it.mode == PhoneSessionMode.SINGLE_APP } ->
                        "该应用已在独立窗口中打开"
                    sessions.size >= _config.value.maxConcurrentAppWindows.coerceIn(1,6) -> "已达到窗口上限，请先关闭一个窗口"
                    else -> null
                }
                if (reason != null) android.widget.Toast.makeText(window,reason,android.widget.Toast.LENGTH_SHORT).show()
                else if (pkg != null) openPhoneAppWindow(_runtime.value.remoteApps.find { it.packageName==pkg }
                    ?: PhoneAppInfo(pkg,pkg),window)
            }
        }
    }

    suspend fun listRemoteDirectory(dirPath: String) = withContext(Dispatchers.IO) {
        runCatching { files.list(dirPath) }
    }

    suspend fun pullRemoteFile(remotePath: String, fileName: String) = withContext(Dispatchers.IO) {
        runCatching {
            require(safeRelative(fileName) && '/' !in fileName)
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"OmniLink")
            dir.mkdirs()
            val size = files.shell("stat -c %s ${quote(storagePath(remotePath))}").trim().toLong()
            File(dir,fileName).also { out -> protectedTransfer(context) { files.pull(remotePath,out,size) {} } }
        }
    }

    suspend fun pushFileToRemoteDir(localFile: File, remoteDir: String) = withContext(Dispatchers.IO) {
        runCatching {
            val path = "$remoteDir/${localFile.name}"
            protectedTransfer(context) { files.push(localFile,path) {} }
            path
        }
    }

    fun openPhoneFileManager(launcherContext: Context = context) {
        if (!adbClient.isConnected) {
            showToast("请先连接手机")
            return
        }
        val intent = Intent(launcherContext, PhoneFileManagerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        }
        launcherContext.startActivity(intent)
    }

    fun openPhoneTerminal(launcherContext: Context = context) {
        if (!adbClient.isConnected) {
            showToast("请先连接手机")
            return
        }
        val intent = Intent(launcherContext, PhoneTerminalActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        }
        launcherContext.startActivity(intent)
    }

    suspend fun pushFileToPhone(localFile: File): Result<String> {
        adbClient.execShell("mkdir -p /sdcard/Download/OmniLink")
        return pushFileToRemoteDir(localFile,"/sdcard/Download/OmniLink")
    }

    suspend fun listRecentPhoneDownloads(): List<String> {
        if (!adbClient.isConnected) return emptyList()
        val raw = adbClient.execShell("ls -t /sdcard/Download 2>/dev/null | head -n 20").getOrNull().orEmpty()
        return raw.lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("total") }.toList()
    }

    suspend fun pullPhoneFileToQuest(fileName: String) = pullRemoteFile("/sdcard/Download/$fileName",fileName)

    // endregion

    fun showToast(msg: String) {
        toastJob?.cancel()
        _runtime.update { it.copy(lastToast = msg) }
        toastJob = scope.launch {
            delay(3000L)
            _runtime.update { if (it.lastToast == msg) it.copy(lastToast = null) else it }
        }
    }
}


internal fun List<DiscoveredPhoneDevice>.connectionFor(host: String, pairingPort: Int?) =
    lastOrNull { !it.isPairingService && it.host == host && it.port in 1..65535 && it.port != pairingPort }
