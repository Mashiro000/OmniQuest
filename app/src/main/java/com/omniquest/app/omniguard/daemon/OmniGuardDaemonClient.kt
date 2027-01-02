package com.omniquest.app.omniguard.daemon

import android.content.Context
import android.os.Process
import com.omniquest.app.omniguard.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

internal data class DaemonEndpoint(
    val pid: Int,
    val port: Int,
    val token: String,
    val startedAtMs: Long
)

internal data class WakeupStat(val count: Int, val caller: String?)

/**
 * App 侧与 Shell 常驻守护进程（omniquest_guard）的本地 Socket 客户端：
 * - 通过 Shizuku 或本地 ADB 启动/探测独立 shell UID 进程
 * - 读取 0600 落盘的 endpoint.json 后通过 127.0.0.1 认证连接通信
 * - 维护长连接订阅流，实时接收 EngineState 与唤醒链 GuardEvent
 */
internal class OmniGuardDaemonClient(
    private val context: Context,
    private val runShell: suspend (String, Long) -> Result<String>,
    private val isPrivilegedConnected: () -> Boolean,
    private val onStateUpdate: (EngineState, Map<String, WakeupStat>) -> Unit,
    private val onLiveEvent: (GuardEvent) -> Unit
) {
    private val connectMutex = Mutex()
    private val userId: Int = Process.myUserHandle().hashCode().takeIf { it in 0..999 } ?: 0
    private val stateDirPath: String = OmniGuardDaemonMain.stateDirectoryFor(context.packageName).absolutePath

    @Volatile private var endpoint: DaemonEndpoint? = null
    @Volatile private var subscriberJob: Job? = null
    @Volatile private var subscriberSocket: Socket? = null

    suspend fun ensureConnectedAndRunning(
        scope: CoroutineScope,
        startIfMissing: Boolean,
        configToPush: OmniGuardConfig? = null
    ): Result<EngineState> = connectMutex.withLock {
        if (!isPrivilegedConnected()) {
            endpoint = null
            return@withLock Result.failure(IllegalStateException("特权通道未连接（请先授权 Shizuku 或本地 ADB）"))
        }

        // 1. Try existing endpoint first
        val existing = endpoint ?: readEndpointFromShell()
        if (existing != null) {
            val pingRes = sendCommand(existing, JSONObject().put("cmd", "ping"), timeoutMs = 2_500)
            if (pingRes.isSuccess) {
                endpoint = existing
                val state = parseStateFromReply(pingRes.getOrThrow())
                onStateUpdate(state, parseWakeupsFromReply(pingRes.getOrThrow()))
                if (configToPush != null) {
                    sendCommand(existing, JSONObject().put("cmd", "push_config").put("config", encodeConfigJson(configToPush)))
                }
                ensureSubscriber(scope, existing)
                return@withLock Result.success(state)
            }
        }

        if (!startIfMissing) {
            endpoint = null
            return@withLock Result.failure(IllegalStateException("Shell 守护进程尚未启动"))
        }

        // 2. Spawn shell-UID daemon via app_process (works over both Shizuku and local ADB)
        val launchRes = launchDaemonProcess()
        if (launchRes.isFailure) {
            return@withLock Result.failure(launchRes.exceptionOrNull() ?: IllegalStateException("无法启动 Shell 守护进程"))
        }

        // 3. Wait for endpoint.json to appear and accept connections (up to 6s)
        var readyEndpoint: DaemonEndpoint? = null
        repeat(24) {
            delay(250L)
            val ep = readEndpointFromShell() ?: return@repeat
            val ping = sendCommand(ep, JSONObject().put("cmd", "ping"), timeoutMs = 2_000)
            if (ping.isSuccess) {
                readyEndpoint = ep
                endpoint = ep
                val reply = ping.getOrThrow()
                if (configToPush != null) {
                    sendCommand(ep, JSONObject().put("cmd", "push_config").put("config", encodeConfigJson(configToPush)))
                }
                val state = parseStateFromReply(reply)
                onStateUpdate(state, parseWakeupsFromReply(reply))
                ensureSubscriber(scope, ep)
                return@withLock Result.success(state)
            }
        }
        Result.failure(IllegalStateException("Shell 守护进程启动超时（6 秒内未就绪）"))
    }

    suspend fun pushConfig(config: OmniGuardConfig): Result<EngineState> {
        val ep = endpoint ?: return Result.failure(IllegalStateException("守护进程未连接"))
        return sendCommand(ep, JSONObject().put("cmd", "push_config").put("config", encodeConfigJson(config)))
            .map { parseStateFromReply(it) }
    }

    suspend fun enrollBatch(
        pkgs: Set<String>,
        entry: GuardEntry
    ): Result<Pair<Set<String>, Map<String, OriginalAppState>>> {
        val ep = endpoint ?: return Result.failure(IllegalStateException("守护进程未连接"))
        return sendCommand(
            ep,
            JSONObject()
                .put("cmd", "enroll_batch")
                .put("pkgs", JSONArray(pkgs.sorted()))
                .put("entry", encodeEntryJson(entry)),
            timeoutMs = 30_000
        ).map { reply ->
            val enrolledArr = reply.optJSONArray("enrolled") ?: JSONArray()
            val enrolled = buildSet {
                for (i in 0 until enrolledArr.length()) add(enrolledArr.optString(i))
            }
            val origObj = reply.optJSONObject("originals")
            val originals = buildMap {
                if (origObj != null) {
                    val keys = origObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, decodeOriginalJson(origObj.optJSONObject(k)))
                    }
                }
            }
            enrolled to originals
        }
    }

    suspend fun enroll(pkg: String, entry: GuardEntry): Result<Pair<GuardActionResult, OriginalAppState?>> {
        val ep = endpoint ?: return Result.failure(IllegalStateException("守护进程未连接"))
        return sendCommand(
            ep,
            JSONObject().put("cmd", "enroll").put("pkg", pkg).put("entry", encodeEntryJson(entry)),
            timeoutMs = 10_000
        ).map { reply ->
            val outcome = GuardOutcome.entries.firstOrNull { it.name == reply.optString("outcome") } ?: GuardOutcome.FAILED
            val orig = reply.optJSONObject("original")?.let(::decodeOriginalJson)
            GuardActionResult(pkg, outcome, reply.optString("detail")) to orig
        }
    }

    suspend fun unenroll(pkg: String): Result<GuardActionResult> {
        val ep = endpoint ?: return Result.failure(IllegalStateException("守护进程未连接"))
        return sendCommand(ep, JSONObject().put("cmd", "unenroll").put("pkg", pkg), timeoutMs = 10_000).map { reply ->
            val outcome = GuardOutcome.entries.firstOrNull { it.name == reply.optString("outcome") } ?: GuardOutcome.FAILED
            GuardActionResult(pkg, outcome, reply.optString("detail"))
        }
    }

    suspend fun enforceNow(
        pkgs: Set<String>,
        reason: String,
        launchTarget: String?,
        forceStop: Boolean = true
    ): Result<GuardBatchSummary> {
        val ep = endpoint ?: return Result.failure(IllegalStateException("守护进程未连接"))
        val req = JSONObject()
            .put("cmd", "enforce_now")
            .put("pkgs", JSONArray(pkgs.sorted()))
            .put("reason", reason)
            .put("forceStop", forceStop)
        if (!launchTarget.isNullOrBlank()) req.put("launchTarget", launchTarget)
        return sendCommand(ep, req, timeoutMs = 20_000).map { reply ->
            decodeBatchSummaryJson(reply.getJSONObject("summary"))
        }
    }

    suspend fun restoreAll(): Result<GuardBatchSummary> {
        val ep = endpoint ?: return Result.failure(IllegalStateException("守护进程未连接"))
        return sendCommand(ep, JSONObject().put("cmd", "restore_all"), timeoutMs = 30_000).map { reply ->
            decodeBatchSummaryJson(reply.getJSONObject("summary"))
        }
    }

    suspend fun fetchEvents(limit: Int = 200): Result<List<GuardEvent>> {
        val ep = endpoint ?: return Result.failure(IllegalStateException("守护进程未连接"))
        return sendCommand(ep, JSONObject().put("cmd", "get_events").put("limit", limit), timeoutMs = 5_000).map { reply ->
            val arr = reply.optJSONArray("events") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(decodeEventJson(it)) }
                }
            }
        }
    }

    suspend fun clearEvents(): Result<Unit> {
        val ep = endpoint ?: return Result.success(Unit)
        return sendCommand(ep, JSONObject().put("cmd", "clear_events")).map { Unit }
    }

    suspend fun stopDaemon() {
        val ep = endpoint
        disconnectSubscriber()
        endpoint = null
        if (ep != null) {
            runCatching { sendCommand(ep, JSONObject().put("cmd", "shutdown"), timeoutMs = 2_000) }
        }
    }

    fun disconnectSubscriber() {
        subscriberJob?.cancel()
        subscriberJob = null
        runCatching { subscriberSocket?.close() }
        subscriberSocket = null
    }

    private fun ensureSubscriber(scope: CoroutineScope, ep: DaemonEndpoint) {
        if (subscriberJob?.isActive == true && endpoint == ep) return
        disconnectSubscriber()
        subscriberJob = scope.launch(Dispatchers.IO) {
            try {
                val sock = Socket()
                subscriberSocket = sock
                sock.connect(InetSocketAddress("127.0.0.1", ep.port), 3_000)
                val writer = PrintWriter(BufferedWriter(OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8)), true)
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                writer.println(JSONObject().put("cmd", "subscribe").put("token", ep.token).toString())
                while (isActive && !sock.isClosed) {
                    val line = reader.readLine() ?: break
                    val msg = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    when (msg.optString("type")) {
                        "state" -> onStateUpdate(parseStateFromReply(msg), parseWakeupsFromReply(msg))
                        "event" -> msg.optJSONObject("event")?.let { onLiveEvent(decodeEventJson(it)) }
                    }
                }
            } catch (_: CancellationException) {
                throw CancellationException()
            } catch (_: Throwable) {
                if (endpoint == ep) endpoint = null
            } finally {
                runCatching { subscriberSocket?.close() }
                subscriberSocket = null
            }
        }
    }

    private suspend fun launchDaemonProcess(): Result<Unit> {
        val apkPath = context.applicationInfo.sourceDir
        val safePath = Regex("[/a-zA-Z0-9._~+=-]+")
        if (!apkPath.startsWith("/data/app/") || !apkPath.matches(safePath)) {
            return Result.failure(IllegalStateException("无法定位 OmniQuest APK 路径"))
        }
        val pkg = context.packageName
        val cmd = "trap '' HUP; CLASSPATH='$apkPath' /system/bin/nohup /system/bin/app_process " +
            "-Domniquest.manager.package=$pkg -Domniquest.guard.user=$userId " +
            "/system/bin --nice-name=omniquest_guard com.omniquest.app.omniguard.daemon.OmniGuardDaemonMain " +
            ">/dev/null 2>&1 </dev/null & " +
            "pid=\$!; sleep 0.25; kill -0 \"\$pid\" && echo 'OMNIGUARD_DAEMON_STARTED'"
        val out = runShell(cmd, 8_000L)
        return out.mapCatching { text ->
            check(text.contains("OMNIGUARD_DAEMON_STARTED")) { "守护进程启动后立即退出" }
        }
    }

    private suspend fun readEndpointFromShell(): DaemonEndpoint? {
        val raw = runShell("cat '$stateDirPath/endpoint.json' 2>/dev/null", 3_000L).getOrNull()?.trim()
            ?.takeIf { it.startsWith("{") } ?: return null
        return runCatching {
            val o = JSONObject(raw)
            val pid = o.optInt("pid", -1)
            val port = o.optInt("port", -1)
            val token = o.optString("token")
            if (pid > 1 && port in 1..65535 && token.isNotBlank()) {
                DaemonEndpoint(pid, port, token, o.optLong("startedAtMs", 0L))
            } else null
        }.getOrNull()
    }

    private suspend fun sendCommand(
        ep: DaemonEndpoint,
        payload: JSONObject,
        timeoutMs: Int = 5_000
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", ep.port), timeoutMs.coerceAtMost(3_000))
                sock.soTimeout = timeoutMs
                val writer = PrintWriter(BufferedWriter(OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8)), true)
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                payload.put("token", ep.token)
                writer.println(payload.toString())
                val line = reader.readLine() ?: error("守护进程连接已断开")
                val reply = JSONObject(line)
                if (!reply.optBoolean("ok", true) && reply.has("error")) {
                    error(reply.optString("error"))
                }
                reply
            }
        }
    }

    private fun parseStateFromReply(reply: JSONObject): EngineState {
        val s = reply.optJSONObject("state") ?: return EngineState()
        val visArr = s.optJSONArray("visiblePackages")
        val visible = buildSet {
            if (visArr != null) for (i in 0 until visArr.length()) add(visArr.optString(i))
        }
        val backoffArr = s.optJSONArray("backoffPackages")
        val backoff = buildSet {
            if (backoffArr != null) for (i in 0 until backoffArr.length()) add(backoffArr.optString(i))
        }
        return EngineState(
            runState = EngineRunState.entries.firstOrNull { it.name == s.optString("runState") } ?: EngineRunState.RUNNING,
            modeLabel = s.optString("modeLabel"),
            stopReason = null,
            daemonPid = s.optInt("daemonPid", -1).takeIf { it > 0 },
            eventStreamActive = s.optBoolean("eventStreamActive", false),
            screenOff = s.optBoolean("screenOff", false),
            foregroundPackage = s.optString("foregroundPackage"),
            visiblePackages = visible,
            blockedWakeupsLastHour = s.optInt("blockedWakeupsLastHour", 0),
            managedCount = s.optInt("managedCount", 0),
            backoffPackages = backoff,
            updatedAtMs = s.optLong("updatedAtMs", System.currentTimeMillis())
        )
    }

    private fun parseWakeupsFromReply(reply: JSONObject): Map<String, WakeupStat> {
        val w = reply.optJSONObject("wakeups") ?: return emptyMap()
        return buildMap {
            val keys = w.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val item = w.optJSONObject(pkg) ?: continue
                put(pkg, WakeupStat(item.optInt("count", 0), item.optString("caller").takeIf { it.isNotBlank() }))
            }
        }
    }
}
