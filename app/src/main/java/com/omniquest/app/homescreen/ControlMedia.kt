package com.omniquest.app.homescreen

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import rikka.shizuku.ShizukuBinderWrapper

internal data class ControlMedia(
    val controller: MediaController,
    val title: String,
    val subtitle: String,
    val state: PlaybackState,
    val duration: Long,
    val cover: android.graphics.Bitmap?,
) {
    val playing get() = state.state == PlaybackState.STATE_PLAYING
    fun supports(action: Long) = state.actions and action != 0L
    val positionMs: Long?
        get() {
            if (duration <= 0 || state.position < 0) return null
            val elapsed = if (playing && state.lastPositionUpdateTime > 0)
                (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0) else 0
            return (state.position + (elapsed * state.playbackSpeed).toLong()).coerceIn(0L, duration)
        }
}

// Only the session lookup needs privileged access. Transport commands target the selected token.
internal class ControlMediaReader(private val context: Context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val service by lazy {
        val raw = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, Context.MEDIA_SESSION_SERVICE) as IBinder
        Class.forName("android.media.session.ISessionManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, ShizukuBinderWrapper(raw))
    }
    private val getSessions by lazy {
        Class.forName("android.media.session.ISessionManager")
            .getMethod("getSessions", ComponentName::class.java, Int::class.javaPrimitiveType)
    }
    private var reported = false

    fun read(privileged: Boolean): Result<ControlMedia?> = runCatching {
        val controllers = if (privileged) {
            val tokens = getSessions.invoke(service, null, Process.myUserHandle().hashCode()) as List<*>
            tokens.filterIsInstance<MediaSession.Token>().map { MediaController(context, it) }
        } else {
            manager!!.getActiveSessions(null)
        }
        val selected = controllers.mapNotNull { controller ->
            val state = controller.playbackState ?: return@mapNotNull null
            if (state.state !in listOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_PAUSED,
                    PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING)) return@mapNotNull null
            controller to state
        }.maxWithOrNull(compareBy({ it.second.state == PlaybackState.STATE_PLAYING }, { it.second.lastPositionUpdateTime }))
        selected?.let { (controller, state) ->
            val data = controller.metadata
            val description = data?.description
            val source = runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(controller.packageName, 0)).toString()
            }.getOrDefault(controller.packageName)
            val title = data?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
                .ifBlank { description?.title?.toString().orEmpty() }.ifBlank { source }
            val artist = data?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
                .ifBlank { description?.subtitle?.toString().orEmpty() }
                .ifBlank { if (title == source) "" else source }
            ControlMedia(controller, title, artist, state,
                data?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0, description?.iconBitmap)
        }
    }.onSuccess { reported = false }.onFailure {
        if (!reported) Log.w("ControlMedia", "Media sessions unavailable", it)
        reported = true
    }
}
