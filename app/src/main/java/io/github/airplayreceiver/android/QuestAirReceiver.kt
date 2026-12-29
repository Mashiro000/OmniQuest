package io.github.airplayreceiver.android

import android.content.Context
import android.net.wifi.WifiManager
import android.view.Surface
import io.github.airplayreceiver.protocol.*
import java.io.Closeable
import kotlin.math.log10

/** Window-owned receiver. No boot receiver or background advertising. */
internal class QuestAirReceiver(
    context: Context, private val name: String, private val hd: Boolean,
    private val targetFps: Int,
    private val status: (String) -> Unit, private val size: (Int, Int) -> Unit
) : ReceiverListener, Closeable {
    private val settings = ReceiverSettings(context)
    private val video = VideoRenderer()
    private val audio = AudioRenderer()
    private val lock = context.getSystemService(WifiManager::class.java).createMulticastLock("OmniLink:mirror")
    private var server: AirPlayServer? = null
    private var dns: MulticastDnsResponder? = null
    @Volatile private var remoteDb = 0f
    @Volatile private var gain = 1f
    @Volatile private var closed = false
    private var ready = ""

    fun start() {
        val network = NetworkAddresses.find() ?: error("请先连接无线局域网")
        lock.acquire()
        val config = ReceiverConfiguration(name, settings.deviceIdentifier(), settings.identitySeed(),
            if (hd) 1920 else 1280, if (hd) 1080 else 720, targetFps, 7000)
        video.setSizeListener { w,h -> size(w,h) }
        video.start()
        val receiver = AirPlayServer(config, this)
        server = receiver
        receiver.start()
        ready = "等待屏幕镜像 · ${network.address.hostAddress}:7000"
        val services = listOf(
            MulticastDnsResponder.Service(name, "_airplay._tcp.local", 7000, receiver.airPlayTxtRecord()),
            MulticastDnsResponder.Service(config.raopInstanceName(), "_raop._tcp.local", 7000, receiver.raopTxtRecord()))
        dns = MulticastDnsResponder(network.address, network.networkInterface, config.hostName(), services)
        dns!!.start()
        status(ready)
    }

    fun outputFrames() = video.outputFrames()
    fun surface(surface: Surface?) = video.setSurface(surface)
    fun volume(value: Float) {
        gain = value
        audio.setVolume(if (value <= 0) -144f else remoteDb + 20 * log10(value))
    }
    override fun onClientConnected(clientName: String?, clientModel: String?) = status("已连接 · ${clientName.orEmpty().take(50)}")
    override fun onClientDisconnected() {
        video.reset()
        audio.stop()
        size(0,0)
        status(ready)
    }
    override fun onMirroringStarted() = status("正在镜像")
    override fun onMirroringStopped() { video.reset(); size(0,0); status(ready) }
    override fun onVideoParameters(s: ByteArray, p: ByteArray, w: Int, h: Int) {
        if (!closed) { size(w,h); video.onParameters(s,p,w,h) }
    }
    override fun onVideoFrame(data: ByteArray, time: Long, key: Boolean) = video.onFrame(data,time,key)
    @Synchronized override fun onAudioStarted(type: Int, samples: Int, screen: Boolean) {
        if (!closed) { audio.start(type,samples,screen); volume(gain) }
    }
    override fun onAudioFrame(data: ByteArray, timestamp: Long) = audio.onFrame(data)
    override fun onAudioFlush() = audio.flush()
    override fun onAudioStopped() = audio.stop()
    override fun onVolume(db: Float) { remoteDb = db; volume(gain) }
    override fun onPhoto(image: ByteArray) { status("请使用控制中心的屏幕镜像") }
    override fun onPhotoStopped() = status(ready)
    override fun close() {
        closed = true
        dns?.stop()
        server?.stop()
        synchronized(this) { audio.stop() }
        video.stop()
        if (lock.isHeld) lock.release()
    }
}
