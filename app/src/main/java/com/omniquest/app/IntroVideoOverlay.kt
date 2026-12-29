package com.omniquest.app

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

private const val INTRO_ASSET_URI = "asset:///intro/prism_intro.mp4"
private const val INTRO_CROSSFADE_MS = 750
private val SeamlessEase = CubicBezierEasing(0.37f, 0f, 0.63f, 1f)

/**
 * 首次完成引导后的启动演示视频层。
 *
 * 使用 [TextureView]（而非 SurfaceView）承载 ExoPlayer 输出，以便与下方已经提前挂载好的
 * 真实主界面做像素级 alpha 交叉淡出，在视频尾帧与主界面完全对齐时实现无缝衔接。
 */
@OptIn(UnstableApi::class)
@Composable
internal fun IntroVideoOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnFinished by rememberUpdatedState(onFinished)

    val overlayAlpha = remember { Animatable(1f) }
    var firstFrameRendered by remember { mutableStateOf(false) }
    var startFade by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var videoWidth by remember { mutableIntStateOf(1600) }
    var videoHeight by remember { mutableIntStateOf(900) }
    var textureRef by remember { mutableStateOf<TextureView?>(null) }

    val player = remember(context) {
        ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ false
            )
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                setMediaItem(MediaItem.fromUri(Uri.parse(INTRO_ASSET_URI)))
                playWhenReady = true
                prepare()
            }
    }

    fun applyCenterCrop(view: TextureView?, vw: Int, vh: Int) {
        if (view == null || view.width <= 0 || view.height <= 0 || vw <= 0 || vh <= 0) return
        val viewW = view.width.toFloat()
        val viewH = view.height.toFloat()
        val videoAspect = vw.toFloat() / vh.toFloat()
        val viewAspect = viewW / viewH
        val (scaleX, scaleY) = if (videoAspect > viewAspect) {
            (videoAspect / viewAspect) to 1f
        } else {
            1f to (viewAspect / videoAspect)
        }
        val matrix = Matrix().apply {
            setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        }
        view.setTransform(matrix)
    }

    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoWidth = size.width
                    videoHeight = size.height
                    applyCenterCrop(textureRef, size.width, size.height)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    // 停留在尾帧等待淡出完成，不清空画面
                    player.playWhenReady = false
                    startFade = true
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!completed) {
                    completed = true
                    currentOnFinished()
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (!startFade) player.pause()
                Lifecycle.Event.ON_RESUME -> if (!startFade && !completed) player.play()
                else -> Unit
            }
        }
        player.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.clearVideoTextureView(textureRef)
            player.release()
        }
    }

    // 提前在尾帧前 INTRO_CROSSFADE_MS 启动交叉淡出，与下方实时渲染的主界面无缝融合
    LaunchedEffect(player, firstFrameRendered) {
        if (!firstFrameRendered) {
            // 兜底：若设备解码首帧极慢，避免永久卡住
            delay(3_000L)
            if (!firstFrameRendered && !completed) {
                completed = true
                currentOnFinished()
            }
            return@LaunchedEffect
        }
        while (!startFade && !completed) {
            val duration = player.duration
            val position = player.currentPosition
            if (duration > 0L && duration != C.TIME_UNSET) {
                val remaining = duration - position
                if (remaining <= INTRO_CROSSFADE_MS.toLong()) {
                    startFade = true
                    break
                }
            }
            delay(16L)
        }
    }

    LaunchedEffect(startFade) {
        if (!startFade || completed) return@LaunchedEffect
        overlayAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = INTRO_CROSSFADE_MS, easing = SeamlessEase)
        )
        if (!completed) {
            completed = true
            currentOnFinished()
        }
    }

    // 播放过程中拦截返回键，避免误触中断开场体验；若用户在淡出前按返回则平滑淡出
    BackHandler(enabled = !startFade) {
        startFade = true
    }

    val videoRevealAlpha = remember { Animatable(0f) }
    LaunchedEffect(firstFrameRendered) {
        if (firstFrameRendered) {
            videoRevealAlpha.animateTo(1f, tween(durationMillis = 160, easing = SeamlessEase))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .background(Color(0xFF17172D))
            // 播放期间吞掉点击/悬停事件，避免穿透到下层主界面
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = videoRevealAlpha.value },
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = false
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            applyCenterCrop(this@apply, videoWidth, videoHeight)
                        }

                        override fun onSurfaceTextureSizeChanged(
                            surface: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            applyCenterCrop(this@apply, videoWidth, videoHeight)
                        }

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                    }
                    textureRef = this
                    player.setVideoTextureView(this)
                }
            },
            onRelease = { view ->
                player.clearVideoTextureView(view)
                if (textureRef === view) textureRef = null
            }
        )
    }
}
