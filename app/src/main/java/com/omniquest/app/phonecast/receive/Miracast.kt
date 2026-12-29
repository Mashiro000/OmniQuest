package com.omniquest.app.phonecast.receive

import android.content.Context
import android.net.Uri
import android.net.wifi.p2p.*
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ts.TsExtractor
import com.omniquest.app.OmniContainer
import kotlinx.coroutines.*
import java.net.*
import kotlin.coroutines.resume

@UnstableApi
internal class TransportStream(private val udp: DatagramSocket, private val peer: InetAddress): BaseDataSource(true) {
    private val packet = DatagramPacket(ByteArray(65535),65535)
    private var offset = 0
    private var limit = 0
    override fun getUri(): Uri = Uri.parse("udp://localhost:${udp.localPort}")
    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }
    override fun read(buffer: ByteArray, pos: Int, length: Int): Int {
        if (length == 0) return 0
        while (offset >= limit) {
            packet.length = packet.data.size
            udp.receive(packet)
            if (packet.address != peer) continue
            val payload = tsPayload(packet.data,packet.length) ?: continue
            offset = payload.first
            limit = payload.last+1
        }
        val n = minOf(length,limit-offset)
        packet.data.copyInto(buffer,pos,offset,offset+n)
        offset += n
        bytesTransferred(n)
        return n
    }
    override fun close() { transferEnded() }
}

@UnstableApi
internal fun mirrorPlayer(context: Context, fast: Boolean): ExoPlayer {
    val load = DefaultLoadControl.Builder().setBufferDurationsMs(
        if(fast) 250 else 900, 2200, if(fast) 80 else 350, if(fast) 180 else 650).build()
    return ExoPlayer.Builder(context).setLoadControl(load).build()
}

private suspend fun action(block: (WifiP2pManager.ActionListener) -> Unit) =
    withTimeout(6000) {
        suspendCancellableCoroutine<Int> { cont ->
            block(object: WifiP2pManager.ActionListener {
                override fun onSuccess() = cont.resume(-1)
                override fun onFailure(reason: Int) = cont.resume(reason)
            })
        }
    }

@UnstableApi
internal suspend fun mirror(context: Context, hd: Boolean, highFps: Boolean, player: ExoPlayer, status: (String)->Unit) {
    val sh = OmniContainer.get(context).shizuku
    check(sh.status.value.connected) { "请先启动内置 Shizuku" }
    val manager = context.getSystemService(WifiP2pManager::class.java) ?: error("设备未提供 Wi-Fi Direct")
    val channel = manager.initialize(context, Looper.getMainLooper(), null) ?: error("Wi-Fi Direct 不可用")
    suspend fun advertise(mode: String) {
        val cmd = "CLASSPATH='${context.applicationInfo.sourceDir}' app_process /system/bin ${WfdAdvertise::class.java.name} $mode"
        check(sh.runShell(cmd).getOrThrow().contains("WFD_OK")) { "系统未允许无线显示广播" }
    }
    suspend fun group() = withTimeout(5000) {
        suspendCancellableCoroutine<WifiP2pGroup?> { c -> manager.requestGroupInfo(channel) { c.resume(it) } }
    }
    var started = false
    var joined = false
    var approverDaemonJob: Job? = null
    try {
        // Clear any stale P2P group or old approver left from a previous attempt
        runCatching { sh.runShell("pkill -f '[W]fdAdvertise approve' 2>/dev/null || true") }
        if (group() != null) {
            runCatching { action { manager.removeGroup(channel, it) } }
            delay(400)
        }
        started = true
        advertise("on")

        var name = "Quest"
        manager.requestDeviceInfo(channel) { it?.deviceName?.takeIf(String::isNotBlank)?.let { n -> name=n } }
        // Start P2P discovery (and API 33+ listen) from our app which holds NEARBY_WIFI_DEVICES
        val discoverCode = action { manager.discoverPeers(channel, it) }
        check(discoverCode == -1 || discoverCode == 2) { "无法发现无线设备 ($discoverCode)，请检查附近设备权限" }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            runCatching { action { manager.startListening(channel, it) } }
        }

        val approvedMacs = mutableSetOf<String>()
        var attempt = 0
        var peer: InetAddress? = null
        var peerRtspPort = 7236
        while (peer == null) {
            if (++attempt % 30 == 0) {
                runCatching { action { manager.discoverPeers(channel, it) } }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    runCatching { action { manager.startListening(channel, it) } }
                }
            }
            // Attach ExternalApprover for every discovered unicast peer MAC so Quest auto-accepts
            // Samsung DeX / Miracast invitations with ZERO ugly system dialog!
            runCatching {
                manager.requestPeers(channel) { list ->
                    list?.deviceList?.forEach { dev ->
                        val mac = dev.deviceAddress?.lowercase() ?: return@forEach
                        if (mac.matches(Regex("^([0-9a-f]{2}:){5}[0-9a-f]{2}$")) && approvedMacs.add(mac)) {
                            val cmd = "nohup env CLASSPATH='${context.applicationInfo.sourceDir}' app_process /system/bin ${WfdAdvertise::class.java.name} approve $mac >/dev/null 2>&1 &"
                            CoroutineScope(Dispatchers.IO).launch { runCatching { sh.runShell(cmd) } }
                        }
                    }
                }
            }
            delay(1000)
            val g = group()
            if (g == null) {
                status("等待无线投屏（支持 Samsung DeX）· $name")
                continue
            }
            joined = true
            status("已建立直连，正在获取发送端地址…")
            if (!g.isGroupOwner) {
                g.owner?.wfdInfo?.controlPort?.takeIf { it in 1024..65535 }?.let { peerRtspPort = it }
                peer = withTimeout(5000) {
                    suspendCancellableCoroutine<InetAddress?> { c ->
                        manager.requestConnectionInfo(channel) { c.resume(it.groupOwnerAddress) }
                    }
                }
            } else if (g.clientList.isNotEmpty()) {
                g.clientList.firstOrNull()?.wfdInfo?.controlPort?.takeIf { it in 1024..65535 }?.let { peerRtspPort = it }
                val iface = g.getInterface()
                require(iface.matches(Regex("[a-zA-Z0-9_.-]+")))
                val rows = sh.runShell("ip -4 neigh show dev $iface").getOrThrow().lines()
                val match = rows.firstOrNull { row -> g.clientList.any { row.contains(it.deviceAddress,true) } }
                    ?: rows.singleOrNull { it.contains("lladdr") && !it.contains("FAILED") }
                peer = match?.substringBefore(' ')?.let { InetAddress.getByName(it) }
            }
        }
        val host = peer
        status("连接 ${host.hostAddress}:$peerRtspPort")
        withContext(Dispatchers.IO) {
            val udp = DatagramSocket(null)
            var tcp = Socket()
            val closer = launch(start=CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { udp.close(); runCatching { tcp.close() } }
            }
            try {
                udp.receiveBufferSize = 2*1024*1024
                udp.soTimeout = 15000
                for (port in 19000..19100 step 2) {
                    try { udp.bind(InetSocketAddress(port)); break } catch (_: BindException) {}
                }
                check(udp.isBound) { "接收端口已占用" }

                // Samsung DeX / Smart View may take 1-2s after P2P link-up to bind RTSP port (7236 or 7250)
                val candidatePorts = listOf(peerRtspPort, 7236, 7250).distinct()
                var connected = false
                var lastErr: Exception? = null
                for (retry in 0 until 5) {
                    for (p in candidatePorts) {
                        val s = Socket()
                        try {
                            s.soTimeout = 75000
                            s.connect(InetSocketAddress(host, p), 3500)
                            tcp = s
                            connected = true
                            break
                        } catch (e: Exception) {
                            lastErr = e
                            runCatching { s.close() }
                        }
                    }
                    if (connected) break
                    delay(700)
                }
                if (!connected) throw (lastErr ?: java.io.IOException("无法连接发送端 RTSP 端口"))

                val source = ProgressiveMediaSource.Factory({ TransportStream(udp,host) },
                    androidx.media3.extractor.ExtractorsFactory { arrayOf(TsExtractor(TsExtractor.MODE_SINGLE_PMT,0, 188*100)) })
                    .createMediaSource(MediaItem.fromUri("udp://localhost:${udp.localPort}/live.ts"))
                WfdSession(udp.localPort,hd,highFps).run(tcp.getInputStream(),tcp.getOutputStream()) {
                    launch(Dispatchers.Main) {
                        status("等待视频 · ${host.hostAddress}")
                        player.setMediaSource(source)
                        player.prepare()
                        player.play()
                    }
                }
            } finally {
                udp.close()
                runCatching { tcp.close() }
                closer.cancel()
            }
        }
        status("发送端已断开")
    } finally {
        withContext(NonCancellable) {
            approverDaemonJob?.cancel()
            runCatching { sh.runShell("pkill -f '[W]fdAdvertise approve' 2>/dev/null || true") }
            if (started) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    runCatching { action { manager.stopListening(channel, it) } }
                }
                runCatching { action { manager.stopPeerDiscovery(channel,it) } }
                if (joined) runCatching { action { manager.removeGroup(channel,it) } }
                runCatching { advertise("off") }
            }
            channel.close()
        }
    }
}
