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
import kotlinx.coroutines.Dispatchers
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
        if (method !in setOf("sendEmbeddedBinder", "sendUserService")) return null
        val sender = Binder.getCallingUid()
        if ((sender != 2000 && sender != 0) || extras == null) return null
        extras.classLoader = BinderContainer::class.java.classLoader
        @Suppress("DEPRECATION")
        val container = extras.getParcelable<BinderContainer>(BINDER_EXTRA) ?: return null
        val binder = container.binder ?: return null
        val owner = context ?: return null
        if (method == "sendEmbeddedBinder") {
            Handler(Looper.getMainLooper()).post { Shizuku.onBinderReceived(binder, owner.packageName) }
            return Bundle()
        }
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
        private const val BINDER_EXTRA = "moe.shizuku.privileged.api.intent.extra.BINDER"
    }
}

internal data class ShizukuStatus(
    val connected: Boolean = false,
    val uid: Int? = null,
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

    fun setStartOnLocalAdb(enabled: Boolean) {
        preferences.edit().putBoolean("start_on_local_adb", enabled).apply()
        autoStart.value = enabled
    }

    suspend fun observeLocalAdbAutoStart() {
        combine(autoStart, adb.connectionState) { enabled, connection ->
            enabled && connection == AdbConnectionState.CONNECTED && adb.isLocalConnection
        }.distinctUntilChanged().collect { ready ->
            autoStartError.value = null
            if (!ready || Shizuku.pingBinder()) return@collect
            autoStarting.value = true
            try {
                startManagerService()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Automatic start over local ADB failed", e)
                autoStartError.value = e.message ?: "本机 ADB 自动启动失败"
            } finally {
                autoStarting.value = false
            }
        }
    }

    fun hasRootLauncher(): Boolean = ROOT_LOCATIONS.any { java.io.File(it).canExecute() }

    suspend fun startRoot(): String = withContext(Dispatchers.IO) {
        wirelessLock.withLock {
            check(!Shizuku.pingBinder()) { "请先停止当前 Shizuku 服务" }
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
            awaitBinder().also {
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

    private val onBinder = Shizuku.OnBinderReceivedListener { refresh() }
    private val onDisconnect = Shizuku.OnBinderDeadListener { refresh() }
    init {
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDisconnect)
    }

    fun refresh() {
        val connected = Shizuku.pingBinder()
        state.value = ShizukuStatus(
            connected = connected,
            uid = if (connected) runCatching { Shizuku.getUid() }.getOrNull()?.takeIf { it >= 0 } else null,
            api = if (connected) runCatching { Shizuku.getVersion() }.getOrNull()?.takeIf { it > 0 } else null
        )
    }

    fun stopService(): Result<Unit> = runCatching {
        cancelRecovery()
        try {
            val binder = Shizuku.getBinder() ?: error("内置服务未连接")
            IShizukuService.Stub.asInterface(binder).exit()
        } catch (_: android.os.DeadObjectException) {
            refresh()
        }
    }

    suspend fun runShell(command: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: error("Shizuku 服务未连接")
            val service = IShizukuService.Stub.asInterface(binder)
            val proc = service.newProcess(arrayOf("sh", "-c", command), null, null)
            try {
                val out = android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream)
                    .bufferedReader().use { it.readText() }
                val err = android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream)
                    .bufferedReader().use { it.readText() }
                val exitCode = proc.waitFor()
                if (exitCode != 0) {
                    error(err.ifBlank { out.ifBlank { "Shizuku shell exit code $exitCode" } })
                }
                out
            } finally {
                runCatching { proc.outputStream?.close() }
                runCatching { proc.destroy() }
            }
        }
    }

    /** 持续按行读取 Shizuku 特权 Shell 输出，用于 `getevent -l` 等长驻监听。 */
    suspend fun streamShellLines(command: String, onLine: (String) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: error("Shizuku 服务未连接")
            val service = IShizukuService.Stub.asInterface(binder)
            val proc = service.newProcess(arrayOf("sh", "-c", command), null, null)
            try {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream)
                    .bufferedReader().use { reader ->
                        while (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive != false) {
                            val line = reader.readLine() ?: break
                            onLine(line)
                        }
                    }
            } finally {
                runCatching { proc.outputStream?.close() }
                runCatching { proc.destroy() }
            }
        }
    }

    suspend fun grantedApps(): List<ShizukuApp> = withContext(Dispatchers.IO) {
        val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: return@withContext emptyList()
        val service = IShizukuService.Stub.asInterface(binder)
        context.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .filter { it.packageName != context.packageName && it.requestedPermissions?.contains(CLIENT_PERMISSION) == true }
            .mapNotNull { pkg ->
                val info = pkg.applicationInfo ?: return@mapNotNull null
                val flags = service.getFlagsForUid(info.uid, MASK_PERMISSION)
                ShizukuApp(pkg.packageName, info.loadLabel(context.packageManager).toString(), info.uid, flags)
            }.sortedBy { it.label.lowercase() }
    }

    suspend fun changeAuthorization(app: ShizukuApp, decision: ShizukuDecision) = withContext(Dispatchers.IO) {
        val binder = Shizuku.getBinder()?.takeIf { it.pingBinder() } ?: error("内置服务未连接")
        val uid = context.packageManager.getApplicationInfo(app.packageName, 0).uid
        check(uid == app.uid) { "应用身份已变化，请刷新列表" }
        val service = IShizukuService.Stub.asInterface(binder)
        service.updateFlagsForUid(uid, MASK_PERMISSION, decision.flags)
        check(service.getFlagsForUid(uid, MASK_PERMISSION) == decision.flags) { "授权决定未生效" }
    }

    private val wirelessLock = Mutex()

    suspend fun discoverPort(pairing: Boolean): Int = findLocalAdbPort(context, pairing)
        ?: error("未发现头显端口，请检查无线调试或手动填入系统显示的端口")

    suspend fun startAfterPairing(pairingPort: Int, onConnectPort: (Int) -> Unit = {}): String {
        if (adb.isLocalConnection) return startManagerService()
        repeat(3) { attempt ->
            val endpoint = findLocalAdbEndpoint(context, pairing = false, excludedPort = pairingPort)
            if (endpoint != null) {
                onConnectPort(endpoint.port)
                return startWireless(endpoint.port, endpoint.host)
            }
            if (attempt < 2) delay(900)
        }
        error("未找到连接端口。请填写「无线调试」首页显示的连接端口，再点击启动。")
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
            if (Shizuku.pingBinder()) return@withLock "Shizuku 服务已连接"
            val command = managerStarterCommand()
            try {
                Log.i(TAG, "startWireless: connecting to $host:$port")
                AdbClient(host, port, wirelessKey()).use { client ->
                    client.connect()
                    val output = ByteArrayOutputStream()
                    client.shellCommand(command) { output.write(it) }
                    checkStarterOutput(output.toString(Charsets.UTF_8.name()))
                }
            } catch (e: ConnectException) {
                Log.e(TAG, "startWireless: connect failed on $host:$port", e)
                throw IllegalStateException("无法连接无线调试端口 $port，请确认「无线调试」已开启并核对首页端口", e)
            } catch (e: SSLException) {
                Log.e(TAG, "startWireless: TLS failed on $host:$port", e)
                throw IllegalStateException("无线调试未授权或密钥不匹配，请先完成无线配对（${e.message ?: e.javaClass.simpleName}）", e)
            } catch (e: Throwable) {
                Log.e(TAG, "startWireless: failed on $host:$port", e)
                throw IllegalStateException("无线启动失败（${e.javaClass.simpleName}）：${e.message ?: "请检查无线调试状态"}", e)
            }
            awaitBinder().also {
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
            if (Shizuku.pingBinder()) return@withLock "Shizuku 服务已连接"
            check(adb.isLocalConnection) { "请先连接并授权头显本机 ADB" }
            val output = adb.executeLocalShell(managerStarterCommand(), timeoutMs = 15_000).getOrThrow()
            checkStarterOutput(output)
            awaitBinder().also {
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

    private suspend fun awaitBinder(): String {
        repeat(20) {
            if (Shizuku.pingBinder()) {
                refresh()
                return "Shizuku 服务已连接"
            }
            delay(250)
        }
        refresh()
        Log.w(TAG, "Starter command completed but embedded Shizuku did not publish its binder")
        error("启动命令已发送，但内置 Shizuku 服务在 5 秒内未就绪。")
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
