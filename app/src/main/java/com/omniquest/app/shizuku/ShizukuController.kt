package com.omniquest.app.shizuku

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import moe.shizuku.api.BinderContainer
import moe.shizuku.server.IShizukuService
import android.provider.Settings
import androidx.annotation.RequiresApi
import moe.shizuku.manager.adb.AdbClient
import moe.shizuku.manager.adb.AdbInvalidPairingCodeException
import moe.shizuku.manager.adb.AdbKey
import moe.shizuku.manager.adb.AdbPairingClient
import moe.shizuku.manager.adb.PreferenceAdbKeyStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import com.omniquest.core.adb.LocalAdbClient
import com.omniquest.core.model.AdbConnectionState

class OmniShizukuProvider : ShizukuProvider() {
    override fun onCreate(): Boolean {
        disableAutomaticSuiInitialization()
        return super.onCreate()
    }

    @android.annotation.SuppressLint("RestrictedApi")
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val sender = Binder.getCallingUid()
        if (sender != 2000 && sender != 0) return null
        if (method == METHOD_SEND_BINDER && extras != null) {
            // The manager channel is independent of the standard client permission.
            if (Shizuku.pingBinder()) return Bundle()
            extras.classLoader = BinderContainer::class.java.classLoader
            @Suppress("DEPRECATION")
            val incoming = extras.getParcelable<BinderContainer>(BINDER_EXTRA)?.binder ?: return null
            if (!incoming.pingBinder()) return null
            externalBinder = incoming
            return super.call(method, arg, extras)
        }
        if (method == "pauseKeyMappings") {
            val app = context?.applicationContext as? com.omniquest.app.OmniQuestApplication ?: return null
            val identity = Binder.clearCallingIdentity()
            try {
                val saved = kotlinx.coroutines.runBlocking(Dispatchers.Main.immediate) {
                    app.container.keyMapper.emergencyPause()
                }
                return Bundle().apply { putBoolean("omniquestMappingsPaused", saved) }
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }
        if (method == "webCastStatus" || method == "startWebCastAdb" || method == "stopWebCast") {
            if (externalSession) return null
            val appCtx = context?.applicationContext ?: return null
            val identity = Binder.clearCallingIdentity()
            try {
                if (method == "startWebCastAdb") {
                    com.omniquest.app.webcast.QuestWebCast.ensureLoaded(appCtx)
                    if (!com.omniquest.app.webcast.QuestWebCast.state.value.running) {
                        val intent = android.content.Intent(appCtx, com.omniquest.app.service.QuestWebCastService::class.java)
                            .setAction(com.omniquest.app.service.QuestWebCastService.ACTION_ADB)
                        appCtx.startForegroundService(intent)
                    }
                } else if (method == "stopWebCast") {
                    com.omniquest.app.webcast.QuestWebCast.stop(appCtx)
                }
                val st = com.omniquest.app.webcast.QuestWebCast.state.value
                return Bundle().apply {
                    putBoolean("webCastRunning", st.running)
                    putInt("webCastPort", st.port)
                    putString("webCastCode", st.accessCode ?: "")
                    putString("webCastUrl", st.baseUrl ?: "")
                }
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }
        // Only the authorized shell can query this app's own binder. Never return the binder.
        if (method == "companionStatus" || method == "companionStop") {
            val identity = Binder.clearCallingIdentity()
            try {
                val isEmbeddedAlive = !externalSession && runCatching { Shizuku.pingBinder() }.getOrDefault(false)
                val uid = if (isEmbeddedAlive) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
                if (method == "companionStop" && uid == 2000) {
                    val binder = Shizuku.getBinder() ?: return null
                    try {
                        IShizukuService.Stub.asInterface(binder).exit()
                    } catch (_: android.os.DeadObjectException) {
                        // Shutdown can close the channel before returning the reply.
                    }
                }
                return Bundle().apply { putInt("omniquestShellUid", uid) }
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }
        if (method !in setOf("sendEmbeddedBinder", "sendUserService") || extras == null) return null
        extras.classLoader = BinderContainer::class.java.classLoader
        @Suppress("DEPRECATION")
        val container = extras.getParcelable<BinderContainer>(BINDER_EXTRA) ?: return null
        val binder = container.binder ?: return null
        val owner = context ?: return null
        if (method == "sendEmbeddedBinder") {
            desktopSession = extras.getBoolean("omniquest.desktop")
            externalBinder = null
            embeddedBinder = binder
            embeddedPackage = owner.packageName
            Handler(Looper.getMainLooper()).post {
                registerEmbeddedBinderIfNeeded()
            }
            return Bundle()
        }
        if (externalSession) return null
        val serverBinder = Shizuku.getBinder() ?: return null
        val service = IShizukuService.Stub.asInterface(serverBinder)
        val identity = Binder.clearCallingIdentity()
        try {
            service.attachUserService(binder, extras)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
        return Bundle().apply { putParcelable(BINDER_EXTRA, BinderContainer(serverBinder)) }
    }

    companion object {
        @Volatile private var externalBinder: android.os.IBinder? = null
        // Keep the embedded binder while an external manager is active so it can be restored
        // when that external service dies. Dropping it here loses the only way back.
        @Volatile private var embeddedBinder: android.os.IBinder? = null
        @Volatile private var embeddedPackage: String? = null
        internal val externalSession: Boolean
            get() = externalBinder?.let { it == Shizuku.getBinder() && it.pingBinder() } == true

        internal fun registerEmbeddedBinderIfNeeded() {
            if (externalSession) return
            val binder = embeddedBinder ?: return
            if (!binder.pingBinder()) {
                if (embeddedBinder === binder) embeddedBinder = null
                return
            }
            val pkg = embeddedPackage ?: return
            if (Shizuku.getBinder() === binder && Shizuku.pingBinder()) return
            Shizuku.onBinderReceived(binder, pkg)
        }

        @Volatile
        internal var desktopSession = false
            private set
        private const val BINDER_EXTRA = "moe.shizuku.privileged.api.intent.extra.BINDER"
    }
}

internal data class ShizukuStatus(
    val connected: Boolean = false,
    val uid: Int? = null,
    val external: Boolean = false,
    val api: Int? = null
)

internal class ShizukuController(
    private val context: Context,
    private val adb: LocalAdbClient
) {
    private val state = MutableStateFlow(ShizukuStatus())
    val status = state.asStateFlow()
    private val preferences = context.getSharedPreferences("omniquest_shizuku", Context.MODE_PRIVATE)
    private val recovery = MutableStateFlow(preferences.getBoolean("restore_on_boot", false))
    val restoreOnBoot = recovery.asStateFlow()
    val restoreWithRoot: Boolean get() = preferences.getBoolean("restore_with_root", false)

    private val autoStart = MutableStateFlow(preferences.getBoolean("start_on_local_adb", false))
    val startOnLocalAdb = autoStart.asStateFlow()
    private val autoStartError = MutableStateFlow<String?>(null)
    val localAdbStartError = autoStartError.asStateFlow()
    private val autoStarting = MutableStateFlow(false)
    val localAdbAutoStarting = autoStarting.asStateFlow()

    @Volatile private var manuallyStopped = false
    // Binder liveness alone is not proof that a shell can be forked (for example after
    // the embedded service lost its app_process or while an external grant was revoked).
    @Volatile private var shellUnavailableBinder: android.os.IBinder? = null
    private val permissionPending = java.util.concurrent.atomic.AtomicBoolean()
    @Volatile private var permissionRequestedAtMs = 0L
    private val activation = MutableStateFlow(false)
    val activating = activation.asStateFlow()

    suspend fun activateLocal(port: Int) {
        if (!activation.compareAndSet(false, true)) return
        try {
            refresh()
            if (status.value.connected) return
            if (!adb.isLocalConnection) adb.connect("127.0.0.1", port, 5000).getOrThrow()
            startManagerService()
        } finally {
            activation.value = false
        }
    }

    fun setStartOnLocalAdb(enabled: Boolean) {
        if (enabled) manuallyStopped = false
        preferences.edit().putBoolean("start_on_local_adb", enabled).apply()
        autoStart.value = enabled
    }

    suspend fun observeLocalAdbAutoStart() {
        combine(autoStart, adb.connectionState, status) { enabled, connection, service ->
            val local = connection == AdbConnectionState.CONNECTED && adb.isLocalConnection
            val canRestore = connection == AdbConnectionState.DISCONNECTED &&
                preferences.getInt("authorized_local_port", 0) in 1..65535
            (enabled && !service.external && !service.connected && (local || canRestore)) to local
        }.distinctUntilChanged().collect { (ready, _) ->
            if (ready && !manuallyStopped) probeStorage()
        }
    }

    fun hasRootLauncher(): Boolean = ROOT_LOCATIONS.any { java.io.File(it).canExecute() }

    suspend fun startRoot(): String = withContext(Dispatchers.IO) {
        wirelessLock.withLock {
            check(OmniShizukuProvider.externalSession || !Shizuku.pingBinder()) { "请先停止当前 Shizuku 服务" }
            val su = ROOT_LOCATIONS.firstOrNull { java.io.File(it).canExecute() }
                ?: error("当前设备没有可用的 su 启动器")
            val process = ProcessBuilder(su, "-c", "test \"\$(id -u)\" = 0 || exit 1; " + managerStarterCommand())
                .redirectErrorStream(true).redirectOutput(java.io.File("/dev/null")).start()
            try {
                check(process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0) {
                    "Root 管理器未授权，或内置服务启动失败"
                }
            } finally {
                process.destroy()
            }
            awaitBinder(expectEmbedded = true).also {
                if (status.value.uid == 0) preferences.edit().putBoolean("restore_with_root", true).apply()
            }
        }
    }

    fun setRestoreOnBoot(enabled: Boolean) {
        preferences.edit().putBoolean("restore_on_boot", enabled).apply()
        recovery.value = enabled
        if (!enabled) cancelRecovery()
    }

    private fun cancelRecovery() {
        context.getSystemService(android.app.job.JobScheduler::class.java)?.cancel(SHIZUKU_RECOVERY_JOB)
    }

    private val onBinder = Shizuku.OnBinderReceivedListener { manuallyStopped = false; refresh() }
    private val onDisconnect = Shizuku.OnBinderDeadListener {
        permissionPending.set(false)
        refresh()
        // External services take priority; once they die, fall back to the embedded service
        // if it is still alive and was previously suppressed by the external session.
        Handler(Looper.getMainLooper()).post {
            OmniShizukuProvider.registerEmbeddedBinderIfNeeded()
            refresh()
        }
    }
    init {
        refresh()
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDisconnect)
        Shizuku.addRequestPermissionResultListener { code, _ -> if (code == 4821) { permissionPending.set(false); refresh() } }
    }

    suspend fun probeStorage(): Boolean = withContext(Dispatchers.IO) {
        refresh()
        if (!manuallyStopped && !status.value.connected && !status.value.external && autoStart.value && !activating.value &&
            autoStarting.compareAndSet(false, true)) {
            try {
                val port = preferences.getInt("authorized_local_port", 0)
                if (!adb.isConnected && port in 1..65535) adb.restoreLocal(port).getOrThrow()
                if (adb.isLocalConnection && autoStart.value) {
                    startManagerService()
                    autoStartError.value = null
                }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                autoStartError.value = e.message
            } finally {
                autoStarting.value = false
            }
        }
        val verified = canAccessBinder() && probeShellUid()
        if (verified) {
            if (shellUnavailableBinder != null) {
                shellUnavailableBinder = null
                refresh()
            }
        } else if (status.value.connected) {
            // Keep status.connected honest when the binder is alive but shell access is not.
            shellUnavailableBinder = Shizuku.getBinder()
            refresh()
        }
        verified
    }

    fun requestExternalAccess(): Result<Unit> = runCatching {
        refresh()
        check(state.value.external) { "外部服务未连接" }
        val now = System.currentTimeMillis()
        if (permissionPending.get() && now - permissionRequestedAtMs > 4_000L) {
            permissionPending.set(false)
        }
        if (!state.value.connected && permissionPending.compareAndSet(false, true)) {
            permissionRequestedAtMs = now
            try {
                check(!Shizuku.shouldShowRequestPermissionRationale()) { "请在外部 Shizuku 管理器中手动允许 OmniQuest 访问" }
                Shizuku.requestPermission(4821)
            } catch (e: Exception) {
                permissionPending.set(false)
                throw e
            }
        }
    }

    fun refresh() {
        val external = OmniShizukuProvider.externalSession
        val binder = Shizuku.getBinder()
        val unavailable = binder != null && binder == shellUnavailableBinder
        val connected = canAccessBinder(external) && !unavailable
        state.value = ShizukuStatus(
            connected = connected,
            external = external,
            uid = if (connected) runCatching { Shizuku.getUid() }.getOrNull()?.takeIf { it >= 0 } else null,
            api = if (connected) runCatching { Shizuku.getVersion() }.getOrNull()?.takeIf { it > 0 } else null
        )
    }

    private fun canAccessBinder(external: Boolean = OmniShizukuProvider.externalSession): Boolean =
        Shizuku.pingBinder() && (!external || runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false))

    private suspend fun probeShellUid(): Boolean =
        runShell("id -u").getOrNull()?.trim()?.toIntOrNull() in setOf(0, 2000)

    fun stopService(): Result<Unit> = runCatching {
        check(!OmniShizukuProvider.externalSession) { "请在外部管理器中停止服务" }
        cancelRecovery()
        try {
            val binder = Shizuku.getBinder() ?: error("内置服务未连接")
            manuallyStopped = true
            IShizukuService.Stub.asInterface(binder).exit()
        } catch (_: android.os.DeadObjectException) {
            refresh()
        } catch (e: Exception) {
            manuallyStopped = false
            throw e
        }
    }

    suspend fun <T> streamProcess(command: String, block: suspend (java.io.InputStream, java.io.OutputStream) -> T): T =
        withContext(Dispatchers.IO) {
            val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: error("Shizuku 服务未连接")
            val proc = IShizukuService.Stub.asInterface(binder).newProcess(arrayOf("sh","-c",command), null, null)
            // The reader may be blocked in a native pipe read when the caller cancels.
            val cleanup = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    runCatching { proc.destroy() }
                }
            }
            try {
                val errors = async {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream)
                        .bufferedReader().use { drainProcessErrors(it) }
                }
                val result = android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream).use { input ->
                    android.os.ParcelFileDescriptor.AutoCloseOutputStream(proc.outputStream).use { out -> block(input,out) }
                }
                val errorText = errors.await()
                check(proc.waitFor() == 0) { errorText.ifBlank { "Shizuku 文件操作失败" } }
                result
            } finally {
                // Do not return (or surface a failure) while the remote process is still alive.
                withContext(NonCancellable) { cleanup.cancelAndJoin() }
            }
        }

    suspend fun runShell(command: String): Result<String> = try {
        Result.success(streamProcess(command) { input, output ->
            output.close()
            input.bufferedReader().readText()
        })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** 持续按行读取 Shizuku 特权 Shell 输出，用于 `getevent -l` 等长驻监听。 */
    suspend fun streamShellLines(command: String, onLine: (String) -> Unit): Result<Unit> = try {
        streamProcess(command) { input, output ->
            output.close()
            input.bufferedReader().use { reader ->
                    while (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive != false) {
                        val line = reader.readLine() ?: break
                        onLine(line)
                    }
                }
            }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun grantedApps(): List<ShizukuApp> = withContext(Dispatchers.IO) {
        if (OmniShizukuProvider.externalSession) return@withContext emptyList()
        val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: return@withContext emptyList()
        val service = IShizukuService.Stub.asInterface(binder)
        context.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .filter { it.packageName != context.packageName && it.requestedPermissions?.contains(CLIENT_PERMISSION) == true }
            .mapNotNull { pkg ->
                ensureActive()
                val info = pkg.applicationInfo ?: return@mapNotNull null
                val flags = service.getFlagsForUid(info.uid, MASK_PERMISSION)
                ShizukuApp(pkg.packageName, info.loadLabel(context.packageManager).toString(), info.uid, flags)
            }.sortedBy { it.label.lowercase() }
    }

    suspend fun changeAuthorization(app: ShizukuApp, decision: ShizukuDecision) = withContext(Dispatchers.IO) {
        val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: error("内置服务未连接")
        check(!OmniShizukuProvider.externalSession) { "外部授权请在对应管理器中操作" }
        val uid = context.packageManager.getApplicationInfo(app.packageName, 0).uid
        check(uid == app.uid) { "应用身份已变化，请刷新列表" }
        val service = IShizukuService.Stub.asInterface(binder)
        service.updateFlagsForUid(uid, MASK_PERMISSION, decision.flags)
        val actual = service.getFlagsForUid(uid, MASK_PERMISSION)
        check(actual == decision.flags) { "授权决定未生效（期望=${decision.flags}，实际=$actual）" }
    }

    private val wirelessLock = Mutex()

    suspend fun discoverPort(pairing: Boolean): Int = findLocalAdbPort(context, pairing)
        ?: error("未发现头显端口，请检查无线调试或手动填入系统显示的端口")

    suspend fun startAfterPairing(pairingPort: Int, onConnectPort: (Int) -> Unit = {}): String {
        if (adb.isLocalConnection) return startManagerService()
        val stalePorts = mutableSetOf<Int>()
        if (pairingPort in 1..65535) stalePorts += pairingPort
        var lastError: Throwable? = null
        // 配对完成后 adbd 可能会立即更换无线调试连接端口，mDNS 缓存可能短暂残留旧端口；
        // 遇到 ConnectException 时排除该旧端口并短暂等待后重新扫描。
        repeat(5) { attempt ->
            if (attempt > 0) delay(900)
            val endpoint = findLocalAdbEndpoint(context, pairing = false, excludedPorts = stalePorts)
                ?: findLocalAdbEndpoint(context, pairing = false, excludedPort = pairingPort)
            if (endpoint != null) {
                onConnectPort(endpoint.port)
                try {
                    return startWireless(endpoint.port, endpoint.host)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e
                    val isConnRefused = e is ConnectException || e.cause is ConnectException
                    if (isConnRefused) {
                        Log.w(TAG, "startAfterPairing: port ${endpoint.port} refused connection (stale), retrying...")
                        stalePorts += endpoint.port
                    } else {
                        throw e
                    }
                }
            }
        }
        if (lastError != null) throw lastError!!
        error("未找到连接端口。请确认「无线调试」已开启，或稍后点击重试。")
    }

    suspend fun exportRish(destination: android.net.Uri) = withContext(Dispatchers.IO) {
        val apk = context.applicationInfo.sourceDir
        check(apk.matches(Regex("[/a-zA-Z0-9._~+=-]+"))) { "无法定位 Rish 组件" }
        val script = "#!/system/bin/sh\n" +
            "CLASSPATH='$apk' exec /system/bin/app_process -Domniquest.manager.package=${context.packageName} " +
            "/system/bin rikka.shizuku.shell.ShizukuShellLoader \"$@\"\n"
        (context.contentResolver.openOutputStream(destination) ?: error("无法写入 Rish 脚本"))
            .bufferedWriter().use { it.write(script) }
    }

    fun openDebuggingSettings(): Result<Unit> = runCatching {
        // On Meta Quest (Horizon OS), Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS cannot open
        // directly; opening Android Settings' App Info page lets the user tap "Open" into full Android Settings.
        val isQuest = com.omniquest.app.nav.QuestNavState.isXrHeadset()
        if (isQuest) {
            val opened = com.omniquest.app.homescreen.openAndroidSettingsDetails(context)
            if (opened) return@runCatching
        }
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        runCatching { context.startActivity(devIntent) }
            .recoverCatching {
                if (!com.omniquest.app.homescreen.openAndroidSettingsDetails(context)) {
                    context.startActivity(
                        Intent(Settings.ACTION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                    )
                }
            }
            .getOrThrow()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun pairWireless(port: Int, code: String, preferredHost: String? = null): Unit = withContext(Dispatchers.IO) {
        val cleanCode = code.trim()
        require(port in 1..65535 && cleanCode.matches(Regex("[0-9]{6}"))) { "请输入系统显示的配对端口和六位配对码" }
        wirelessLock.withLock {
            val key = try {
                wirelessKey()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "pairWireless: failed to initialize AdbKey", e)
                throw IllegalStateException("初始化无线配对密钥失败（${e.javaClass.simpleName}）：${e.message ?: "请重试"}", e)
            }
            val hostsToTry = buildList {
                add(LOCAL_HOST)
                if (!preferredHost.isNullOrBlank() && preferredHost != LOCAL_HOST) {
                    add(preferredHost)
                }
            }
            var lastError: Throwable? = null
            for ((index, targetHost) in hostsToTry.withIndex()) {
                try {
                    Log.i(TAG, "pairWireless: attempting pairing on $targetHost:$port")
                    AdbPairingClient(targetHost, port, cleanCode, key).use { client ->
                        check(client.start()) { "无线调试配对失败，请确认系统配对弹窗未关闭并重新生成配对码" }
                    }
                    Log.i(TAG, "pairWireless: pairing succeeded on $targetHost:$port")
                    return@withLock
                } catch (e: ConnectException) {
                    Log.w(TAG, "pairWireless: connect failed on $targetHost:$port", e)
                    lastError = e
                    if (index < hostsToTry.lastIndex) continue
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "pairWireless: failed on $targetHost:$port", e)
                    throw mapPairingError(port, e)
                }
            }
            throw mapPairingError(port, lastError ?: ConnectException("Connection refused"))
        }
    }

    private fun mapPairingError(port: Int, e: Throwable): IllegalStateException = when (e) {
        is AdbInvalidPairingCodeException ->
            IllegalStateException(e.message ?: "配对码错误或已过期，请核对系统显示的六位配对码后重试", e)
        is ConnectException ->
            IllegalStateException("无法连接配对端口 $port，请确认系统的「使用配对码配对设备」弹窗仍处于打开状态，并核对端口是否已变化", e)
        is SocketTimeoutException ->
            IllegalStateException("连接配对端口 $port 超时，请重新打开系统配对弹窗后重试", e)
        is EOFException ->
            IllegalStateException("配对连接被系统提前关闭，请确认配对码未过期且系统配对弹窗保持打开", e)
        is SSLException ->
            IllegalStateException("无线配对 TLS 握手失败（${e.javaClass.simpleName}）：${e.message ?: "请重新生成配对码"}", e)
        is LinkageError ->
            IllegalStateException("无线配对原生组件加载失败（${e.javaClass.simpleName}）：${e.message ?: "未知错误"}", e)
        is IllegalStateException -> e
        else ->
            IllegalStateException("无线配对失败（${e.javaClass.simpleName}）：${e.message ?: "请重新生成配对码"}", e)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun startWireless(port: Int): String = startWireless(port, LOCAL_HOST)

    private suspend fun startWireless(port: Int, host: String): String = withContext(Dispatchers.IO) {
        require(port in 1..65535) { "请输入无线调试首页的连接端口" }
        wirelessLock.withLock {
            if (!OmniShizukuProvider.externalSession && Shizuku.pingBinder()) return@withLock verifyExistingService()
            val command = managerStarterCommand()
            val hostsToTry = buildList {
                add(LOCAL_HOST)
                if (host.isNotBlank() && host != LOCAL_HOST) add(host)
            }
            var lastConnectError: ConnectException? = null
            var connected = false
            for ((index, targetHost) in hostsToTry.withIndex()) {
                try {
                    Log.i(TAG, "startWireless: connecting to $targetHost:$port")
                    AdbClient(targetHost, port, wirelessKey()).use { client ->
                        client.connect()
                        val output = ByteArrayOutputStream()
                        client.shellCommand(command) { output.write(it) }
                        checkStarterOutput(output.toString(Charsets.UTF_8.name()))
                    }
                    connected = true
                    break
                } catch (e: ConnectException) {
                    Log.w(TAG, "startWireless: connect failed on $targetHost:$port", e)
                    lastConnectError = e
                    if (index < hostsToTry.lastIndex) continue
                } catch (e: SSLException) {
                    Log.e(TAG, "startWireless: TLS failed on $targetHost:$port", e)
                    throw IllegalStateException("无线调试未授权或密钥不匹配，请先完成无线配对（${e.message ?: e.javaClass.simpleName}）", e)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "startWireless: failed on $targetHost:$port", e)
                    throw IllegalStateException("无线启动失败（${e.javaClass.simpleName}）：${e.message ?: "请检查无线调试状态"}", e)
                }
            }
            if (!connected) {
                throw IllegalStateException(
                    "无法连接无线调试端口 $port，请确认「无线调试」已开启并核对首页端口",
                    lastConnectError
                )
            }
            awaitBinder(expectEmbedded = true).also {
                if (status.value.uid == 2000) preferences.edit().putBoolean("restore_with_root", false).apply()
            }
        }
    }

    private fun wirelessKey() = AdbKey(
        PreferenceAdbKeyStore(context.getSharedPreferences("shizuku_wireless_key", Context.MODE_PRIVATE)),
        "OmniQuest"
    )

    suspend fun startManagerService(): String = withContext(Dispatchers.IO) {
        wirelessLock.withLock {
            if (!OmniShizukuProvider.externalSession && Shizuku.pingBinder()) return@withLock verifyExistingService()
            check(adb.isLocalConnection) { "请先连接并授权头显本机 ADB" }
            val port = adb.localPort
            val output = adb.executeLocalShell(managerStarterCommand(), timeoutMs = 15_000).getOrThrow()
            checkStarterOutput(output)
            awaitBinder(expectEmbedded = true).also {
                if (port != null && !status.value.external) preferences.edit().putInt("authorized_local_port", port).apply()
                if (status.value.uid == 2000) preferences.edit().putBoolean("restore_with_root", false).apply()
            }
        }
    }

    private fun managerStarterCommand(): String {
        val source = context.applicationInfo.sourceDir
        val library = context.applicationInfo.nativeLibraryDir
        val packageName = context.packageName
        val safePath = Regex("[/a-zA-Z0-9._~+=-]+")
        check(source.startsWith("/data/app/") && source.matches(safePath) && library.matches(safePath)) {
            "无法定位已安装的 OmniQuest 服务组件"
        }
        // Legacy ADB shell channels can close their PTY before nohup reaches main().
        // Ignore SIGHUP in the parent so the child inherits it from the moment it is forked.
        return "trap '' HUP; CLASSPATH='$source' /system/bin/nohup /system/bin/app_process " +
            "-Domniquest.manager.package=$packageName -Dshizuku.library.path='$library' " +
            "/system/bin --nice-name=omniquest_shizuku rikka.shizuku.server.ShizukuService " +
            ">/dev/null 2>&1 </dev/null & " +
            "pid=\$!; sleep 0.3; kill -0 \"\$pid\" && echo '$STARTER_ACK'"
    }

    private fun checkStarterOutput(output: String) {
        check(output.lineSequence().any { it.trim() == STARTER_ACK }) {
            "Shizuku 启动进程未能保持运行。请确认头显本机 ADB 已授权后重试。"
        }
    }

    private suspend fun verifyExistingService(): String {
        refresh()
        val external = OmniShizukuProvider.externalSession
        // A prior failed shell probe sets status.connected=false; check the grant itself here.
        check(!external || canAccessBinder(true)) {
            "检测到外部 Shizuku 已运行，但 OmniQuest 尚未获得授权，请在外部管理器中授权后重试"
        }
        if (!probeShellUid()) {
            shellUnavailableBinder = Shizuku.getBinder()
            refresh()
            error("Shizuku 服务已连接，但 Shell 不可用，请重启 Shizuku 服务后重试")
        }
        if (shellUnavailableBinder != null) {
            shellUnavailableBinder = null
            refresh()
        }
        return "Shizuku 服务已连接"
    }

    private suspend fun awaitBinder(expectEmbedded: Boolean = false): String {
        repeat(48) {
            if (Shizuku.pingBinder()) {
                val external = OmniShizukuProvider.externalSession
                if (expectEmbedded && external) {
                    delay(250)
                    return@repeat
                }
                refresh()
                check(!external || canAccessBinder(true)) {
                    "检测到外部 Shizuku 已运行，但 OmniQuest 尚未获得授权，请在外部管理器中授权后重试"
                }
                if (probeShellUid()) {
                    if (shellUnavailableBinder != null) {
                        shellUnavailableBinder = null
                        refresh()
                    }
                    return "Shizuku 服务已连接"
                }
                if (external) {
                    shellUnavailableBinder = Shizuku.getBinder()
                    refresh()
                    error("Shizuku 服务已连接，但 Shell 不可用，请重启 Shizuku 服务后重试")
                }
            }
            delay(250)
        }
        refresh()
        Log.w(TAG, "Starter command completed but embedded Shizuku did not publish its binder")
        error("启动命令已发送，但内置 Shizuku 服务在 12 秒内未就绪。")
    }

    companion object {
        private const val TAG = "ShizukuController"
        private const val STARTER_ACK = "OMNIQUEST_SHIZUKU_PROCESS_STARTED"
        private val ROOT_LOCATIONS = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su")
        private const val LOCAL_HOST = "127.0.0.1"
        private const val CLIENT_PERMISSION = "moe.shizuku.manager.permission.API_V23"
        private const val MASK_PERMISSION = 6
    }
}

internal data class ShizukuApp(val packageName: String, val label: String, val uid: Int, val flags: Int)

internal enum class ShizukuDecision(val flags: Int, val label: String) {
    Allow(2, "始终允许"), Deny(4, "拒绝"), Clear(0, "清除决定")
}


// Keep only a short diagnostic, but always consume stderr to prevent pipe backpressure.
internal fun drainProcessErrors(reader: java.io.Reader): String {
    val message = StringBuilder()
    val buffer = CharArray(2048)
    while (true) {
        val n = reader.read(buffer)
        if (n < 0) return message.toString()
        message.append(buffer, 0, minOf(n, 4096 - message.length))
    }
}
