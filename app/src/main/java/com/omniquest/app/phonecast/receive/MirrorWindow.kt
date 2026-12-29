package com.omniquest.app.phonecast.receive

import android.app.Application
import android.content.Intent
import android.view.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import io.github.airplayreceiver.android.QuestAirReceiver
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One transport survives the hand-off from the discovery task to a native video task. */
@UnstableApi
internal class MirrorSession(private val app: Application, val protocol: String) {
    companion object {
        private val exclusive = Mutex()
        var current: MirrorSession? = null
            private set
        fun start(app: Application, mode: String): MirrorSession {
            current?.close()
            return MirrorSession(app,mode).also { current=it; it.receive() }
        }
    }

    val id = java.util.UUID.randomUUID().toString()
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val prefs = app.castPrefs()
    val awake = prefs.getBoolean("awake",true)
    val name = prefs.getString("name","OMNI Quest").orEmpty()
    val air = protocol==AIR
    private val hd = prefs.getBoolean("hd",true)
    val targetFps = if (prefs.getBoolean("highFps",true)) 60 else 30
    var picture by mutableStateOf(IntSize.Zero)
    var info by mutableStateOf("正在启动接收…")
    var stopped by mutableStateOf(false)
    var volume by mutableFloatStateOf(1f)
    var muted by mutableStateOf(false)
    var owner: QuestCastActivity? = null
    private var attached: Surface? = null
    private val apple = if (air) QuestAirReceiver(app,name,hd,targetFps,{info=it},{w,h->picture=IntSize(w,h)}) else null
    private val player = if (air) null else mirrorPlayer(app,prefs.getBoolean("fast",true))

    fun outputFrames(): Long {
        apple?.let { return it.outputFrames() }
        val counters = player?.videoDecoderCounters ?: return 0
        counters.ensureUpdated()
        return counters.renderedOutputBufferCount.toLong()
    }

    fun attach(surface: Surface) {
        if (stopped) return
        attached=surface
        if (android.os.Build.VERSION.SDK_INT >= 30 && surface.isValid) {
            runCatching { surface.setFrameRate(targetFps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
        }
        apple?.surface(surface)
        player?.setVideoSurface(surface)
    }

    fun detach(surface: Surface) {
        // Destruction of the outgoing panel can follow creation of its replacement.
        if (surface !== attached || stopped) return
        attached=null
        apple?.surface(null)
        player?.clearVideoSurface(surface)
    }

    fun updateVolume() {
        if (stopped) return
        val gain=if (muted) 0f else volume
        apple?.volume(gain)
        player?.volume=gain
    }

    private fun receive() {
        scope.launch {
            try {
                exclusive.withLock {
                    if (apple != null) {
                        try {
                            withContext(Dispatchers.IO) { apple.start() }
                            awaitCancellation()
                        } finally {
                            withContext(NonCancellable+Dispatchers.IO) { apple.close() }
                        }
                    } else if (player != null) {
                        player.addListener(object: Player.Listener {
                            // A waiting panel has no Surface. Use track metadata before the first frame.
                            override fun onTracksChanged(tracks: Tracks) {
                                if (picture != IntSize.Zero) return
                                for (group in tracks.groups) {
                                    if (group.type != C.TRACK_TYPE_VIDEO) continue
                                    for (i in 0 until group.length) {
                                        if (!group.isTrackSelected(i)) continue
                                        val f = group.getTrackFormat(i)
                                        if (f.width <= 0 || f.height <= 0) continue
                                        val w = (f.width * f.pixelWidthHeightRatio).toInt()
                                        picture = if (f.rotationDegrees % 180 == 0) IntSize(w,f.height)
                                            else IntSize(f.height,w)
                                        return
                                    }
                                }
                            }

                            override fun onVideoSizeChanged(videoSize: VideoSize) {
                                if (videoSize.width>0 && videoSize.height>0)
                                    picture=IntSize((videoSize.width*videoSize.pixelWidthHeightRatio).toInt(),videoSize.height)
                            }
                            override fun onPlayerError(error: PlaybackException) {
                                info="播放失败 · ${error.errorCodeName}"
                                stopped = true
                                picture = IntSize.Zero
                                this@launch.cancel()
                            }
                        })
                        mirror(app,hd,targetFps==60,player) { info=it }
                    }
                }
            } catch (e: CancellationException) {
                if (isActive) info="连接超时，请重试"
            } catch (e: Exception) {
                info=e.message?.take(140) ?: "连接中断"
            } finally {
                stopped=true
                picture=IntSize.Zero
                player?.release()
            }
        }
    }

    fun replacePanel(next: Intent) {
        val previous = owner ?: return
        owner = null
        previous.finishAndRemoveTask()
        scope.launch {
            delay(240)
            if (current !== this@MirrorSession || owner != null) return@launch
            try {
                app.startActivity(next)
                delay(6000)
            } finally {
                // No headless receiver if the OS refused to create the next task.
                if (owner == null && current === this@MirrorSession) close()
            }
        }
    }

    fun close() {
        if (current===this) current=null
        owner?.finishAndRemoveTask()
        owner=null
        stopped=true
        scope.cancel()
    }
}
