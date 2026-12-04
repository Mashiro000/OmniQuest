package com.omniquest.core.system

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Environment
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.json.JSONObject
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.model.ConnectedRemoteDevice
import com.omniquest.core.model.DeviceTelemetry
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Local LAN Companion & Wireless Cast Web Server.
 * Provides PIN-authenticated browser/phone/PC management for Quest.
 */
class CompanionRemoteServer(
    private val context: Context,
    private val gateway: QuestCommandGateway,
    private val telemetryProvider: () -> DeviceTelemetry,
    private val appLauncher: (String) -> Result<Unit>,
    private val latestCastJpegProvider: () -> ByteArray?
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private var server: InternalHttpServer? = null

    private val sessions = ConcurrentHashMap<String, ConnectedRemoteDevice>()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _connectedDevices = MutableStateFlow<List<ConnectedRemoteDevice>>(emptyList())
    val connectedDevices: StateFlow<List<ConnectedRemoteDevice>> = _connectedDevices.asStateFlow()

    @Volatile
    private var pinCode: String = ""

    @Volatile
    var certificateFingerprint: String = ""
        private set

    @Volatile
    var port: Int = 8765

    @Synchronized
    fun start(listenPort: Int, pin: String): Result<Unit> = runCatching {
        require(listenPort in 1024..65535) { "端口须在 1024–65535 之间" }
        require(pin.length == 6 && pin.all { it in '0'..'9' } && pin != "246810") {
            "请在设备配对页生成新的 6 位 PIN"
        }
        stop()
        port = listenPort
        pinCode = pin
        val s = InternalHttpServer(listenPort)
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "omniquest_companion_tls"
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                    .setCertificateSubject(javax.security.auth.x500.X500Principal("CN=OmniQuest Companion"))
                    .build())
                generateKeyPair()
            }
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        managers.init(store, null)
        val tls = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
        s.makeSecure(tls.serverSocketFactory, arrayOf("TLSv1.3", "TLSv1.2"))
        certificateFingerprint = MessageDigest.getInstance("SHA-256")
            .digest(store.getCertificate(alias).encoded).joinToString(":") { "%02X".format(it) }
        s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        server = s
        _isRunning.value = true
    }

    @Synchronized
    fun stop() {
        runCatching { server?.stop() }
        server = null
        pinCode = ""
        certificateFingerprint = ""
        sessions.clear()
        _connectedDevices.value = emptyList()
        _isRunning.value = false
    }

    fun revokeDevice(token: String) {
        sessions.remove(token)
        _connectedDevices.value = sessions.values.toList()
    }

    fun revokeAll() {
        sessions.clear()
        _connectedDevices.value = emptyList()
    }

    private fun sharedFile(path: String): File? = runCatching {
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val file = File(path.ifBlank { root.path }).canonicalFile
        file.takeIf { it.toPath().startsWith(root.toPath()) }
    }.getOrNull()

    private inner class InternalHttpServer(port: Int) : NanoHTTPD(port) {
        private val pairingLock = Any()
        private var retryWindowStart = 0L
        private var pairAttempts = 0

        private fun acceptPairing(pin: String): Boolean = synchronized(pairingLock) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - retryWindowStart >= 60_000) {
                retryWindowStart = now
                pairAttempts = 0
            }
            if (pairAttempts >= 8) return@synchronized false
            pairAttempts++
            pinCode.isNotEmpty() && MessageDigest.isEqual(pin.toByteArray(), pinCode.toByteArray())
        }
        override fun serve(session: IHTTPSession): Response {
            val uri = session.uri
            val method = session.method
            if (method == Method.POST && session.headers["content-type"]?.startsWith("application/x-www-form-urlencoded") == true) {
                val length = session.headers["content-length"]?.toIntOrNull()
                if (length == null || length !in 0..16_384) {
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Invalid request")
                }
                try {
                    session.parseBody(mutableMapOf())
                } catch (_: Exception) {
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Invalid request")
                }
            }
            val params = session.parms
            val clientIp = session.remoteIpAddress ?: "unknown"

            // Public UI page & pairing endpoint
            if (uri == "/" || uri == "/index.html") {
                return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", buildWebConsoleHtml())
            }
            if (uri == "/api/pair" && method == Method.POST) {
                val suppliedPin = params["pin"].orEmpty()
                val deviceName = params["name"].orEmpty().take(64).ifBlank { "Browser ($clientIp)" }
                if (!acceptPairing(suppliedPin)) {
                    return newFixedLengthResponse(Response.Status.UNAUTHORIZED, "application/json", """{"error":"PIN 错误或尝试次数过多"}""")
                }
                val token = UUID.randomUUID().toString()
                val dev = ConnectedRemoteDevice(
                    token = token,
                    deviceName = deviceName,
                    ipAddress = clientIp,
                    connectedAtMs = System.currentTimeMillis(),
                    lastActiveMs = System.currentTimeMillis()
                )
                sessions[token] = dev
                _connectedDevices.value = sessions.values.toList()
                return newFixedLengthResponse(Response.Status.OK, "application/json", JSONObject().put("token", token).put("device", deviceName).toString())
            }

            // Auth check for all /api/* endpoints
            val token = session.headers["x-omni-token"].orEmpty()
            val device = sessions[token]?.takeIf { it.ipAddress == clientIp }
                ?: return newFixedLengthResponse(Response.Status.UNAUTHORIZED, "application/json", """{"error":"未授权，请先输入头显端配对 PIN 码"}""")
            sessions.replace(token, device, device.copy(lastActiveMs = System.currentTimeMillis()))

            return when {
                uri == "/api/telemetry" -> {
                    val data = json.encodeToString(telemetryProvider())
                    newFixedLengthResponse(Response.Status.OK, "application/json", data)
                }
                uri == "/api/input" && method == Method.POST -> {
                    val text = params["text"].orEmpty()
                    val res = runBlocking { gateway.inputText(text) }
                    val ok = res.isSuccess
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":$ok,"msg":"${res.getOrElse { it.message }.orEmpty().replace("\"", "'")}"}""")
                }
                uri == "/api/clipboard" && method == Method.POST -> {
                    val text = params["text"].orEmpty()
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("OmniQuestRemote", text))
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
                }
                uri == "/api/clipboard" && method == Method.GET -> {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"text":${json.encodeToString(text)}}""")
                }
                uri == "/api/launch" && method == Method.POST -> {
                    val pkg = params["pkg"].orEmpty()
                    val ok = appLauncher(pkg).isSuccess
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":$ok}""")
                }
                uri == "/api/stop" && method == Method.POST -> {
                    val pkg = params["pkg"].orEmpty()
                    val ok = runBlocking { gateway.forceStopPackage(pkg).isSuccess }
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":$ok}""")
                }
                uri == "/api/screenshot" && method == Method.POST -> {
                    val out = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "OmniQuest_Remote_${System.currentTimeMillis()}.png")
                    val res = runBlocking { gateway.takeScreenshot(out.absolutePath) }
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":${res.isSuccess},"path":"${out.absolutePath}"}""")
                }
                uri == "/api/files" && method == Method.GET -> {
                    val path = params["path"].orEmpty().ifBlank { Environment.getExternalStorageDirectory().absolutePath }
                    val dir = sharedFile(path)?.takeIf { it.isDirectory }
                        ?: return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Path unavailable")
                    val items = dir.listFiles()?.take(200)?.map {
                        """{"name":${json.encodeToString(it.name)},"path":${json.encodeToString(it.absolutePath)},"dir":${it.isDirectory},"size":${it.length()}}"""
                    }.orEmpty().joinToString(",")
                    newFixedLengthResponse(Response.Status.OK, "application/json", """{"path":${json.encodeToString(path)},"items":[$items]}""")
                }
                uri == "/api/file/download" && method == Method.GET -> {
                    val file = sharedFile(params["path"].orEmpty())
                    if (file != null && file.isFile) {
                        newFixedLengthResponse(Response.Status.OK, "application/octet-stream", FileInputStream(file), file.length())
                    } else {
                        newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not Found")
                    }
                }
                uri == "/api/cast/frame.jpg" -> {
                    val frame = latestCastJpegProvider()
                    if (frame != null) {
                        newFixedLengthResponse(Response.Status.OK, "image/jpeg", frame.inputStream(), frame.size.toLong())
                    } else {
                        newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", "Cast inactive")
                    }
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json", """{"error":"Not Found"}""")
            }
        }
    }

    private fun buildWebConsoleHtml(): String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>OmniQuest 远程空间控制台</title>
<style>
body{margin:0;font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display",sans-serif;background:radial-gradient(circle at top,#1c2536,#0c1018);color:#f3f6fb;min-height:100vh;padding:24px;box-sizing:border-box}
.glass{background:rgba(255,255,255,0.08);backdrop-filter:blur(24px);border:1px solid rgba(255,255,255,0.16);border-radius:24px;padding:20px;margin-bottom:16px}
.row{display:flex;gap:12px;flex-wrap:wrap;align-items:center}
input,button{border-radius:999px;border:1px solid rgba(255,255,255,0.2);padding:10px 16px;font-size:14px;background:rgba(255,255,255,0.1);color:#fff}
button{background:#0A84FF;border:none;cursor:pointer;font-weight:600}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:12px}
.metric{background:rgba(255,255,255,0.06);border-radius:16px;padding:14px}
.val{font-size:22px;font-weight:600;margin-top:4px;color:#64D2FF}
#castImg{width:100%;max-width:720px;border-radius:16px;display:none;margin-top:12px;border:1px solid rgba(255,255,255,0.2)}
</style>
</head>
<body>
<div class="glass">
  <h2 style="margin:0 0 8px">OmniQuest 跨设备互联控制台</h2>
  <div id="pairBox" class="row">
    <input id="pin" placeholder="输入头显端 6 位配对 PIN" />
    <input id="devName" placeholder="本机名称 (如 MacBook / iPhone)" />
    <button onclick="pair()">配对连接</button>
  </div>
  <div id="statusMsg" style="margin-top:8px;opacity:.8;font-size:13px"></div>
</div>
<div id="dashboard" style="display:none">
  <div class="glass">
    <h3 style="margin-top:0">实时设备状态</h3>
    <div class="grid" id="metrics"></div>
  </div>
  <div class="glass">
    <h3 style="margin-top:0">远程键盘输入 & 剪贴板同步 & 快捷控制</h3>
    <div class="row">
      <input id="remoteText" style="flex:1;min-width:220px" placeholder="输入要发送到 Quest 的文字或剪贴板内容" />
      <button onclick="sendInput()">远程输入文字</button>
      <button onclick="syncClip()">同步到头显剪贴板</button>
      <button onclick="screenshot()">远程截图</button>
      <button onclick="toggleCast()">观看无线投屏</button>
    </div>
    <img id="castImg" />
  </div>
</div>
<script>
let token=''; let castTimer=null;
async function pair(){
  const pin=document.getElementById('pin').value;
  const name=document.getElementById('devName').value||'Web Client';
  const r=await fetch('/api/pair',{method:'POST',body:new URLSearchParams({pin,name})});
  const j=await r.json();
  if(j.token){token=j.token;document.getElementById('pairBox').style.display='none';document.getElementById('dashboard').style.display='block';document.getElementById('statusMsg').innerText='已授权连接: '+j.device;pollTelemetry();setInterval(pollTelemetry,2500);}
  else{document.getElementById('statusMsg').innerText=j.error||'配对失败';}
}
async function pollTelemetry(){
  if(!token)return;
  const r=await fetch('/api/telemetry',{headers:{'x-omni-token':token}});
  if(!r.ok)return;
  const t=await r.json();
  document.getElementById('metrics').innerHTML=
    '<div class="metric">电量<div class="val">'+t.batteryPercent+'%</div></div>'+
    '<div class="metric">CPU / 频率<div class="val">'+(t.cpuUsagePercent == null ? "暂不可用" : Math.round(t.cpuUsagePercent)+"%")+' · '+t.cpuFreqMhz+'MHz</div></div>'+
    '<div class="metric">温度<div class="val">'+t.batteryTempC.toFixed(1)+'°C</div></div>'+
    '<div class="metric">刷新率<div class="val">'+Math.round(t.currentRefreshRateHz)+' Hz</div></div>'+
    '<div class="metric">前台应用<div class="val" id="foregroundApp" style="font-size:15px"></div></div>'+
    '<div class="metric">ADB 状态<div class="val" style="font-size:16px">'+t.adbState+'</div></div>';
  document.getElementById('foregroundApp').textContent=t.foregroundAppLabel;
}
async function sendInput(){const v=document.getElementById('remoteText').value;await fetch('/api/input',{method:'POST',headers:{'x-omni-token':token},body:new URLSearchParams({text:v})});}
async function syncClip(){const v=document.getElementById('remoteText').value;await fetch('/api/clipboard',{method:'POST',headers:{'x-omni-token':token},body:new URLSearchParams({text:v})});}
async function screenshot(){const r=await fetch('/api/screenshot',{method:'POST',headers:{'x-omni-token':token}});const j=await r.json();alert(j.ok?'截图已保存: '+j.path:'截图失败（请确认头显端 ADB 已连接）');}
let frameUrl=null, framePending=false;
function toggleCast(){
  const img=document.getElementById('castImg');
  if(castTimer){
    clearInterval(castTimer);castTimer=null;img.style.display='none';img.removeAttribute('src');
    if(frameUrl){URL.revokeObjectURL(frameUrl);frameUrl=null;}
    return;
  }
  img.style.display='block';
  castTimer=setInterval(async ()=>{
    if(framePending)return;
    framePending=true;
    try {
      const r=await fetch('/api/cast/frame.jpg',{headers:{'x-omni-token':token},cache:'no-store'});
      if(r.status!==200)return;
      const frame=await r.blob();
      if(!castTimer)return;
      if(frameUrl)URL.revokeObjectURL(frameUrl);
      frameUrl=URL.createObjectURL(frame);img.src=frameUrl;
    } finally {framePending=false;}
  },250);
}
</script>
</body>
</html>
    """.trimIndent()
}
