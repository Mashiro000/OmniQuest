package com.omniquest.app.phonecast

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaScannerConnection
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhonelinkOff
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import dev.questui.QuestActivityIndicator
import dev.questui.QuestTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.omniquest.app.OmniContainer
import com.omniquest.app.homescreen.HomeAccessory
import com.omniquest.app.homescreen.HomeToolbarHeight
import dev.questui.QuestOrnamentToolbar
import dev.questui.QuestSelectionItem
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import metavrx.layout.compose.SpatialScene
import metavrx.layout.window.compose.layout.OffsetStep
import metavrx.layout.window.compose.layout.WindowAnchor
import metavrx.layout.window.compose.layout.WindowEdge
import metavrx.layout.window.compose.layout.WindowModifier
import metavrx.layout.window.compose.layout.anchor
import metavrx.layout.window.compose.layout.offset
import metavrx.layout.window.compose.layout.size

/**
 * Standalone, freely resizable VisionOS window hosting a single live scrcpy phone app (or full mirror / camera PiP).
 * Supports multiple concurrent instances via `FLAG_ACTIVITY_NEW_DOCUMENT | FLAG_ACTIVITY_MULTIPLE_TASK`.
 */
open class PhoneAppWindowActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SESSION_ID = "omnilink_session_id"
    }

    private var sessionId: String = ""
    private var activeSession: ScrcpySession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass(blurRadiusPx = 0)

        sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val controller = OmniContainer.get(this).phoneCast
        activeSession = controller.getSession(sessionId)

        if (activeSession == null) {
            finish()
            return
        }

        setContent {
            QuestTheme {
                SpatialScene {
                    PhoneAppWindowContent(
                        controller = controller,
                        session = activeSession!!,
                        onCloseWindow = {
                            controller.closeSession(sessionId)
                            finish()
                        }
                    )
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val session = activeSession
        if (session != null && (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_DOWN) session.sendBack()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && sessionId.isNotBlank()) {
            OmniContainer.get(this).phoneCast.closeSession(sessionId)
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun PhoneAppWindowContent(
    controller: PhoneCastController,
    session: ScrcpySession,
    onCloseWindow: () -> Unit
) {
    val sessionState by session.state.collectAsState()
    val config by controller.config.collectAsState()
    val phoneRuntime by controller.runtime.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var showAspectPrompt by remember { mutableStateOf(false) }
    var showDpiPrompt by remember { mutableStateOf(false) }
    var showTextInputPrompt by remember { mutableStateOf(false) }
    var moreExpanded by remember { mutableStateOf(false) }
    var stoppingApp by remember { mutableStateOf(false) }
    var textInputDraft by remember { mutableStateOf("") }
    var windowToast by remember { mutableStateOf<String?>(null) }
    val videoViewRef = remember { arrayOfNulls<android.view.View>(1) }

    val resolutionSteps = remember { listOf(854 to "480p", 960 to "540p", 1280 to "720p", 1600 to "900p", 1920 to "1080p", 2560 to "1440p", 0 to "原画") }
    val fpsSteps = remember { listOf(30, 45, 60, 90, 120, 0) }
    var resSliderIdx by remember(config.maxSize) {
        val idx = resolutionSteps.indexOfFirst { it.first == config.maxSize }.let { if (it >= 0) it else 1 }
        mutableStateOf(idx.toFloat())
    }
    var fpsSliderIdx by remember(config.maxFps) {
        val idx = fpsSteps.indexOfFirst { it == config.maxFps }.let { if (it >= 0) it else 2 }
        mutableStateOf(idx.toFloat())
    }

    LaunchedEffect(windowToast) {
        if (windowToast != null) {
            delay(2600L)
            windowToast = null
        }
    }

    fun saveScreenshot(bmp: Bitmap) {
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "OmniLink"
                    ).apply { mkdirs() }
                    val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val outFile = File(dir, "OmniLink_$ts.png")
                    FileOutputStream(outFile).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                    bmp.recycle()
                    MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("image/png"), null)
                    outFile.name
                }.getOrNull()
            }
            windowToast = if (savedPath != null) "已截屏：Pictures/OmniLink/$savedPath" else "截屏保存失败"
        }
    }

    fun captureScreenshot() {
        when (val videoView = videoViewRef[0]) {
            is TextureView -> {
                val bitmap = videoView.bitmap
                if (bitmap == null) windowToast = "截屏失败：当前无画面"
                else saveScreenshot(bitmap)
            }
            is SurfaceView -> {
                val bounds = videoView.holder.surfaceFrame
                if (!videoView.holder.surface.isValid || bounds.isEmpty) {
                    windowToast = "截屏失败：当前无画面"
                    return
                }
                val bitmap = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(videoView, bitmap, { result ->
                        if (result == PixelCopy.SUCCESS) saveScreenshot(bitmap)
                        else {
                            bitmap.recycle()
                            windowToast = "截屏失败：当前无画面"
                        }
                    }, Handler(Looper.getMainLooper()))
                } catch (_: IllegalArgumentException) {
                    bitmap.recycle()
                    windowToast = "截屏失败：当前无画面"
                }
            }
            else -> windowToast = "截屏失败：当前无画面"
        }
    }

    fun stopAppAndCloseWindow() {
        if (stoppingApp) return
        stoppingApp = true
        scope.launch {
            controller.stopWindowApp(session.sessionId)
                .onSuccess { onCloseWindow() }
                .onFailure { windowToast = it.message ?: "关闭软件失败" }
            stoppingApp = false
        }
    }

    fun toggleRecording() {
        if (sessionState.isRecording) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) { session.stopRecording() }
                if (saved != null) {
                    MediaScannerConnection.scanFile(context, arrayOf(saved.absolutePath), arrayOf("video/mp4"), null)
                    windowToast = "录屏已保存：Movies/OmniLink/${saved.name}"
                } else {
                    windowToast = "录屏已停止"
                }
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "OmniLink"
            ).apply { mkdirs() }
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val outFile = File(dir, "OmniLink_$ts.mp4")
            session.startRecording(outFile)
                .onSuccess { windowToast = "开始录屏（MP4）" }
                .onFailure { windowToast = "录屏启动失败：${it.message}" }
        }
    }

    // Always auto-adapt virtual display resolution to the exact Quest window size in SINGLE_APP mode (350ms debounce)
    LaunchedEffect(containerSize, sessionState.connected) {
        if (!sessionState.connected || session.mode != PhoneSessionMode.SINGLE_APP) return@LaunchedEffect
        if (containerSize.width < 200 || containerSize.height < 200) return@LaunchedEffect
        delay(350L)
        val maxEdge = if (config.maxSize > 0) config.maxSize else 1920
        val w = containerSize.width.toFloat()
        val h = containerSize.height.toFloat()
        val scale = minOf(maxEdge / maxOf(w, h), 1.0f)
        val targetW = ((w * scale).toInt().coerceIn(360, maxEdge) and 0xFFF8)
        val targetH = ((h * scale).toInt().coerceIn(360, maxEdge) and 0xFFF8)
        if (kotlin.math.abs(targetW - sessionState.videoWidth) >= 24 ||
            kotlin.math.abs(targetH - sessionState.videoHeight) >= 24
        ) {
            session.resizeVirtualDisplay(targetW, targetH, PhoneAspectMode.FLEX_WINDOW)
        }
    }

    DisposableEffect(session) {
        onDispose { session.attachSurface(null) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .onSizeChanged { containerSize = it }
    ) {
        val ratio = when {
            session.mode == PhoneSessionMode.FULL_MIRROR && sessionState.connected && sessionState.videoWidth > 0 && sessionState.videoHeight > 0 ->
                sessionState.videoWidth.toFloat() / sessionState.videoHeight.toFloat()
            session.mode == PhoneSessionMode.FULL_MIRROR ->
                phoneRuntime.phoneScreenWidth.toFloat() / phoneRuntime.phoneScreenHeight.coerceAtLeast(1).toFloat()
            sessionState.videoWidth > 0 && sessionState.videoHeight > 0 ->
                sessionState.videoWidth.toFloat() / sessionState.videoHeight.toFloat()
            else -> 4f / 3f
        }

        val cornerRadius = if (session.mode == PhoneSessionMode.FULL_MIRROR) 32.dp else 24.dp
        val density = androidx.compose.ui.platform.LocalDensity.current
        val cornerPx = with(density) { cornerRadius.toPx() }
        val surfaceModifier = if (session.mode == PhoneSessionMode.SINGLE_APP) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxHeight()
                .aspectRatio(ratio.coerceIn(0.35f, 3.0f), matchHeightConstraintsFirst = true)
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = surfaceModifier,
                factory = { ctx ->
                    val videoView = if (session.mode == PhoneSessionMode.FULL_MIRROR) {
                        SurfaceView(ctx).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) {
                                    session.attachSurface(holder.surface)
                                }

                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    session.attachSurface(null)
                                }
                            })
                        }
                    } else {
                        TextureView(ctx).apply {
                            isOpaque = true
                            var attachedSurface: Surface? = null
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                    attachedSurface?.release()
                                    val surface = Surface(st)
                                    attachedSurface = surface
                                    session.attachSurface(surface)
                                }

                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    session.attachSurface(null)
                                    attachedSurface?.release()
                                    attachedSurface = null
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = session.onVideoTextureUpdated()
                            }
                        }
                    }
                    videoViewRef[0] = videoView
                    videoView.apply {
                        outlineProvider = object : android.view.ViewOutlineProvider() {
                            override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                                outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                            }
                        }
                        clipToOutline = true
                        setOnTouchListener { v, event ->
                            val vw = v.width.coerceAtLeast(1)
                            val vh = v.height.coerceAtLeast(1)
                            val st = session.state.value
                            val sx = st.videoWidth.coerceAtLeast(1)
                            val sy = st.videoHeight.coerceAtLeast(1)
                            val actionMasked = event.actionMasked
                            val pointerIndex = event.actionIndex
                            val pointerId = event.getPointerId(pointerIndex).toLong()
                            val px = (event.getX(pointerIndex) / vw * sx).toInt()
                            val py = (event.getY(pointerIndex) / vh * sy).toInt()
                            val pressure = if (actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_POINTER_UP) 0f else 1f
                            when (actionMasked) {
                                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                                    session.sendTouch(MotionEvent.ACTION_DOWN, pointerId, px, py, pressure)
                                MotionEvent.ACTION_MOVE -> {
                                    for (i in 0 until event.pointerCount) {
                                        val id = event.getPointerId(i).toLong()
                                        val mx = (event.getX(i) / vw * sx).toInt()
                                        val my = (event.getY(i) / vh * sy).toInt()
                                        session.sendTouch(MotionEvent.ACTION_MOVE, id, mx, my, 1f)
                                    }
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL ->
                                    session.sendTouch(MotionEvent.ACTION_UP, pointerId, px, py, 0f)
                            }
                            true
                        }
                        setOnGenericMotionListener { v, event ->
                            if (event.action == MotionEvent.ACTION_SCROLL) {
                                val vw = v.width.coerceAtLeast(1)
                                val vh = v.height.coerceAtLeast(1)
                                val st = session.state.value
                                val px = (event.x / vw * st.videoWidth).toInt()
                                val py = (event.y / vh * st.videoHeight).toInt()
                                val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 2.5f
                                val hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL) * 2.5f
                                session.sendScroll(px, py, hScroll, vScroll)
                                true
                            } else false
                        }
                    }
                }
            )

            // Loading / error overlay
            if (!sessionState.firstFrameRendered || sessionState.error != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xCC14171F))
                        .padding(horizontal = 28.dp, vertical = 22.dp)
                ) {
                    if (sessionState.error == null) {
                        QuestActivityIndicator(size = 32.dp, animated = true)
                    }
                    Text(
                        text = sessionState.error ?: sessionState.statusMessage,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (sessionState.error != null) {
                        TextButton(onClick = session::restartStream) { Text("重试") }
                    }
                }
            }
        }

        // Optional minimal top-right live telemetry badge
        if (config.showLiveStatsBadge && sessionState.connected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "${session.appLabel} · ${sessionState.videoWidth}×${sessionState.videoHeight} · ${sessionState.fps.toInt()} FPS · ${sessionState.codecLabel}",
                    color = Color(0xE6FFFFFF),
                    fontSize = 12.sp
                )
            }
        }

        // Live recording badge (top-center)
        if (sessionState.isRecording) {
            val mins = sessionState.recordingDurationSec / 60
            val secs = sessionState.recordingDurationSec % 60
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
                    .clip(CircleShape)
                    .background(Color(0xD9DC2626))
                    .clickable { toggleRecording() }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.FiberManualRecord,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    text = "REC %02d:%02d · 点击停止".format(mins, secs),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Brief VisionOS toast feedback (screenshot / recording saved)
        if (windowToast != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp)
                    .clip(CircleShape)
                    .background(Color(0xE61C1E26))
                    .border(1.dp, Color(0x33FFFFFF), CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = windowToast!!,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // External Compact VisionOS Ornament - Symbol Toolbar (3-4 buttons by default to stay completely clear
        // of Horizon OS resize corners & drag handle; tapping "More" expands an upward floating action menu!)
        val primaryItems = buildList<Triple<ImageVector, String, () -> Unit>> {
            add(Triple(Icons.AutoMirrored.Rounded.ArrowBack, "返回") {
                moreExpanded = false
                session.sendBack()
            })
            if (session.mode != PhoneSessionMode.SINGLE_APP) {
                add(Triple(Icons.Rounded.Home, "主页") {
                    moreExpanded = false
                    session.sendHome()
                })
                add(Triple(Icons.Rounded.CropSquare, "最近") {
                    moreExpanded = false
                    session.sendRecents()
                })
            } else {
                add(Triple(Icons.Rounded.Tune, "DPI (${sessionState.currentDpi})") {
                    moreExpanded = false
                    showDpiPrompt = true
                })
            }
            add(Triple(Icons.Rounded.MoreHoriz, "更多") { moreExpanded = !moreExpanded })
        }

        data class MenuTile(
            val icon: ImageVector,
            val label: String,
            val active: Boolean = false,
            val danger: Boolean = false,
            val onClick: () -> Unit
        )

        val gridTiles = buildList {
            add(MenuTile(Icons.Rounded.PhotoCamera, "截屏") {
                moreExpanded = false
                captureScreenshot()
            })
            add(
                MenuTile(
                    icon = if (sessionState.isRecording) Icons.Rounded.StopCircle else Icons.Rounded.FiberManualRecord,
                    label = if (sessionState.isRecording) "停止录屏" else "录制屏幕",
                    active = sessionState.isRecording,
                    danger = sessionState.isRecording
                ) {
                    moreExpanded = false
                    toggleRecording()
                }
            )
            add(MenuTile(Icons.Rounded.Folder, "文件管理") {
                moreExpanded = false
                controller.openPhoneFileManager(context)
            })
            add(MenuTile(Icons.Rounded.Terminal, "ADB 终端") {
                moreExpanded = false
                controller.openPhoneTerminal(context)
            })
            add(
                MenuTile(
                    icon = Icons.Rounded.PhonelinkOff,
                    label = if (sessionState.screenOff) "点亮手机屏" else "关闭手机屏",
                    active = sessionState.screenOff
                ) {
                    moreExpanded = false
                    val turnOn = sessionState.screenOff
                    session.sendDisplayPower(turnOn)
                    windowToast = if (turnOn) "已点亮手机物理屏幕" else "已关闭手机屏幕（不影响互联）"
                }
            )
            if (sessionState.relaysPhoneAudio) {
                add(
                    MenuTile(
                        icon = if (sessionState.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        label = if (sessionState.muted) "取消静音" else "静音",
                        active = sessionState.muted
                    ) {
                        val nextMute = !sessionState.muted
                        session.setMuted(nextMute)
                        if (session.packageName.isNotBlank()) {
                            controller.updateAppProfile(session.packageName) { it.copy(muted = nextMute) }
                        }
                        moreExpanded = false
                    }
                )
            }
            if (session.mode != PhoneSessionMode.SINGLE_APP) {
                add(MenuTile(Icons.Rounded.ScreenRotation, "旋转屏幕") {
                    moreExpanded = false
                    session.sendRotate()
                })
            }
            add(MenuTile(Icons.Rounded.Keyboard, "输入文字") {
                moreExpanded = false
                showTextInputPrompt = true
            })
            if (session.mode != PhoneSessionMode.SINGLE_APP) {
                add(MenuTile(Icons.Rounded.Notifications, "通知栏") {
                    moreExpanded = false
                    session.sendExpandNotifications()
                })
            }
            if (session.mode == PhoneSessionMode.SINGLE_APP) {
                add(MenuTile(Icons.Rounded.AspectRatio, "窗口比例") {
                    moreExpanded = false
                    showAspectPrompt = true
                })
            }
        }

        if (moreExpanded) {
            HomeAccessory(
                key = "phone-quick-controls-${session.sessionId}",
                placement = externalQuickControlsPlacement(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                val menuShape = RoundedCornerShape(26.dp)
                val panelBaseColor = Color(0xFF1E1B19)
                val panelHaze = remember { HazeState() }
                var preview by remember { mutableStateOf<Pair<ImageBitmap, IntSize>?>(null) }
                LaunchedEffect(Unit) {
                    var copyPending = false
                    val handler = Handler(Looper.getMainLooper())
                    while (true) {
                        val view = videoViewRef[0]
                        if (view != null && view.width > 0 && view.height > 0) {
                            val viewSize = IntSize(view.width, view.height)
                            val height = (view.height * 240f / view.width).roundToInt().coerceIn(1, 480)
                            when (view) {
                                is TextureView -> if (view.isAvailable) {
                                    view.getBitmap(240, height)?.let {
                                        preview = it.asImageBitmap() to viewSize
                                    }
                                }
                                is SurfaceView -> if (!copyPending && view.holder.surface.isValid) {
                                    val bitmap = Bitmap.createBitmap(240, height, Bitmap.Config.ARGB_8888)
                                    copyPending = true
                                    try {
                                        PixelCopy.request(view, bitmap, { result ->
                                            copyPending = false
                                            if (result == PixelCopy.SUCCESS) {
                                                preview = bitmap.asImageBitmap() to viewSize
                                            } else bitmap.recycle()
                                        }, handler)
                                    } catch (_: IllegalArgumentException) {
                                        copyPending = false
                                        bitmap.recycle()
                                    }
                                }
                            }
                        }
                        delay(250)
                    }
                }
                Box(
                    Modifier
                        .width(QuickControlsWidth)
                        .height(QuickControlsHeight)
                        .shadow(18.dp, menuShape)
                        .clip(menuShape)
                ) {
                    Box(
                        Modifier.matchParentSize().hazeSource(panelHaze).drawBehind {
                            drawRect(panelBaseColor)
                            val (image, videoSize) = preview ?: return@drawBehind
                            if (containerSize.width <= 0 || containerSize.height <= 0) return@drawBehind
                            val left = (containerSize.width - size.width) / 2
                            val top = containerSize.height - size.height +
                                (OrnamentOuterGap - QuickControlsGap).toPx()
                            val videoLeft = (containerSize.width - videoSize.width) / 2f
                            val videoTop = (containerSize.height - videoSize.height) / 2f
                            val srcLeft = left.coerceAtLeast(videoLeft)
                            val srcTop = top.coerceAtLeast(videoTop)
                            val srcRight = (left + size.width).coerceAtMost(videoLeft + videoSize.width)
                            val srcBottom = (top + size.height).coerceAtMost(videoTop + videoSize.height)
                            if (srcRight <= srcLeft || srcBottom <= srcTop) return@drawBehind
                            val scaleX = image.width.toFloat() / videoSize.width
                            val scaleY = image.height.toFloat() / videoSize.height
                            val x = ((srcLeft - videoLeft) * scaleX).toInt().coerceIn(0, image.width - 1)
                            val y = ((srcTop - videoTop) * scaleY).toInt().coerceIn(0, image.height - 1)
                            drawImage(
                                image,
                                srcOffset = IntOffset(x, y),
                                srcSize = IntSize(
                                    ((srcRight - srcLeft) * scaleX).roundToInt().coerceIn(1, image.width - x),
                                    ((srcBottom - srcTop) * scaleY).roundToInt().coerceIn(1, image.height - y)
                                ),
                                dstOffset = IntOffset((srcLeft - left).roundToInt(), (srcTop - top).roundToInt()),
                                dstSize = IntSize((srcRight - srcLeft).roundToInt(), (srcBottom - srcTop).roundToInt())
                            )
                        }
                    )
                    Column(
                        modifier = Modifier
                            .matchParentSize()
                            .hazeEffect(
                                state = panelHaze,
                                style = HazeStyle(
                                    backgroundColor = panelBaseColor,
                                    blurRadius = 26.dp,
                                    tints = listOf(HazeTint(panelBaseColor.copy(alpha = 0.45f))),
                                    noiseFactor = 0f
                                )
                            )
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Live telemetry strip so user immediately sees real resolution & FPS changes
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "快捷控制",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${sessionState.videoWidth}×${sessionState.videoHeight} · ${sessionState.fps.toInt()} FPS · ${sessionState.codecLabel}",
                                color = Color(0xB3FFFFFF),
                                fontSize = 11.sp
                            )
                        }

                        if (sessionState.relaysPhoneAudio) {
                            Text("窗口音量", color = Color.White, fontSize = 12.sp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0x1CFFFFFF))
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                QuestSlider(
                                    value = sessionState.windowVolume,
                                    onValueChange = session::setWindowVolume,
                                    valueRange = 0f..1f,
                                    size = QuestSliderSize.Regular,
                                    minimum = {
                                        QuestSymbolButton(
                                            onClick = { session.setWindowVolume(sessionState.windowVolume - 0.05f) },
                                            size = QuestSymbolButtonSize.Small,
                                            contentDescription = "减小音量"
                                        ) { tint ->
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                                                contentDescription = null,
                                                tint = tint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    },
                                    maximum = {
                                        QuestSymbolButton(
                                            onClick = { session.setWindowVolume(sessionState.windowVolume + 0.05f) },
                                            size = QuestSymbolButtonSize.Small,
                                            contentDescription = "增大音量"
                                        ) { tint ->
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                                contentDescription = null,
                                                tint = tint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else if (config.audioEnabled && session.mode != PhoneSessionMode.CAMERA_PIP) {
                            Text("手机声音由另一个窗口播放", color = Color.White, fontSize = 12.sp)
                        }

                        // Quick Cast Settings (Resolution & FPS sliders — live hot-apply on release!)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0x18FFFFFF))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val curResIdx = kotlin.math.round(resSliderIdx).toInt().coerceIn(0, resolutionSteps.lastIndex)
                            val curResPair = resolutionSteps[curResIdx]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("清晰度", color = Color(0xD9FFFFFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(curResPair.second, color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            QuestSlider(
                                value = resSliderIdx,
                                onValueChange = { resSliderIdx = it },
                                onValueChangeFinished = {
                                    val chosen = resolutionSteps[kotlin.math.round(resSliderIdx).toInt().coerceIn(0, resolutionSteps.lastIndex)]
                                    val autoBitrate = when (chosen.first) {
                                        854 -> 3
                                        960 -> 4
                                        1280 -> 6
                                        1600 -> 8
                                        1920 -> 12
                                        2560 -> 20
                                        else -> 16
                                    }
                                    controller.updateConfig {
                                        it.copy(
                                            qualityPreset = PhoneQualityPreset.CUSTOM,
                                            maxSize = chosen.first,
                                            bitrateMbps = autoBitrate
                                        )
                                    }
                                },
                                valueRange = 0f..(resolutionSteps.lastIndex.toFloat()),
                                steps = resolutionSteps.size - 2,
                                size = QuestSliderSize.Small,
                                modifier = Modifier.fillMaxWidth()
                            )

                            val curFpsIdx = kotlin.math.round(fpsSliderIdx).toInt().coerceIn(0, fpsSteps.lastIndex)
                            val curFpsVal = fpsSteps[curFpsIdx]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("帧率上限", color = Color(0xD9FFFFFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(if (curFpsVal == 0) "跟随源画面" else "$curFpsVal FPS", color = Color(0xFF34D399), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            QuestSlider(
                                value = fpsSliderIdx,
                                onValueChange = { fpsSliderIdx = it },
                                onValueChangeFinished = {
                                    val chosenFps = fpsSteps[kotlin.math.round(fpsSliderIdx).toInt().coerceIn(0, fpsSteps.lastIndex)]
                                    controller.updateConfig {
                                        it.copy(
                                            qualityPreset = PhoneQualityPreset.CUSTOM,
                                            maxFps = chosenFps
                                        )
                                    }
                                },
                                valueRange = 0f..(fpsSteps.lastIndex.toFloat()),
                                steps = fpsSteps.size - 2,
                                size = QuestSliderSize.Small,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // 2-Column Action Grid
                        gridTiles.chunked(2).forEach { rowTiles ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowTiles.forEach { tile ->
                                    val tileBg = when {
                                        tile.danger -> Color(0x45EF4444)
                                        tile.active -> Color(0x383B82F6)
                                        else -> Color(0x18FFFFFF)
                                    }
                                    val tint = if (tile.danger) Color(0xFFFF9B9B) else Color.White
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(13.dp))
                                            .background(tileBg)
                                            .clickable(onClick = tile.onClick)
                                            .padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        Icon(
                                            imageVector = tile.icon,
                                            contentDescription = tile.label,
                                            tint = tint,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Text(
                                            text = tile.label,
                                            color = tint,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (rowTiles.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }

                        if (session.mode == PhoneSessionMode.SINGLE_APP) {
                            TextButton(
                                enabled = !stoppingApp,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = ::stopAppAndCloseWindow
                            ) {
                                Text(if (stoppingApp) "正在关闭软件…" else "关闭软件", color = Color(0xFFFF8A8A))
                            }
                        }

                        // Bottom full-width Close Window pill (12dp radius)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0x28FF5252))
                                .clickable {
                                    moreExpanded = false
                                    onCloseWindow()
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭窗口",
                                tint = Color(0xFFFF8A8A),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "关闭窗口",
                                color = Color(0xFFFF8A8A),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Fixed-size external bottom Ornament pill (NEVER resizes SpatialWindow -> zero lag!)
        val slotWidth = 52.dp
        val toolbarWidth = (primaryItems.size * 52 + 24).dp

        HomeAccessory(
            key = "phone-ornament-${session.sessionId}",
            placement = externalBottomOrnamentPlacement(toolbarWidth, HomeToolbarHeight),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            QuestOrnamentToolbar(
                modifier = Modifier
                    .width(toolbarWidth)
                    .shadow(12.dp, CircleShape),
                color = Color(0xF024201D),
                horizontalPadding = 12.dp
            ) {
                primaryItems.forEachIndexed { idx, (icon, label, action) ->
                    val isMore = idx == primaryItems.lastIndex
                    QuestSelectionItem(
                        selected = isMore && moreExpanded,
                        label = label,
                        onClick = action,
                        modifier = Modifier
                            .width(slotWidth)
                            .height(48.dp)
                    ) { active ->
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = if (active || (isMore && moreExpanded)) Color.White else Color(0xEBFFFFFF),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }

    // Aspect Ratio & Virtual Display Size Picker (QuestPrompt)
    if (showAspectPrompt) {
        OmniLinkPromptDialog(
            title = "窗口比例与虚拟屏布局",
            message = "切换后立即热更新手机虚拟副屏比例（${session.appLabel}）",
            onDismissRequest = { showAspectPrompt = false },
            actions = PhoneAspectMode.entries.map { mode ->
                OmniLinkAction(
                    label = if (mode == sessionState.aspectMode) "✓ ${mode.label}" else mode.label,
                    primary = mode == sessionState.aspectMode,
                    onClick = {
                        session.resizeVirtualDisplay(mode.defaultWidth, mode.defaultHeight, mode)
                        if (session.packageName.isNotBlank()) {
                            controller.updateAppProfile(session.packageName) { it.copy(aspectMode = mode) }
                        }
                        showAspectPrompt = false
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showAspectPrompt = false })
        )
    }

    // Live DPI Picker (instant tablet / phone UI density switch, remembered per app)
    if (showDpiPrompt) {
        val dpiOptions = listOf(
            120 to "120 DPI（超大视野平板）",
            140 to "140 DPI（平板双栏推荐）",
            160 to "160 DPI（紧凑桌面）",
            200 to "200 DPI（Quest 原生一致）",
            260 to "260 DPI（手机标准）",
            320 to "320 DPI（手机大字）"
        )
        OmniLinkPromptDialog(
            title = "实时切换虚拟屏 DPI",
            message = "调低 DPI 可直接触发 App 平板双栏布局，即时生效且按应用记住（当前 ${sessionState.currentDpi} DPI）",
            onDismissRequest = { showDpiPrompt = false },
            actions = dpiOptions.map { (dpi, label) ->
                OmniLinkAction(
                    label = if (dpi == sessionState.currentDpi) "✓ $label" else label,
                    primary = dpi == sessionState.currentDpi,
                    onClick = {
                        showDpiPrompt = false
                        scope.launch {
                            session.updateVirtualDisplayDpi(dpi)
                                .onSuccess { appliedDpi ->
                                    controller.updateAppProfile(session.packageName) { it.copy(customDpi = appliedDpi) }
                                }
                                .onFailure { windowToast = it.message ?: "切换 DPI 失败" }
                        }
                    }
                )
            } + OmniLinkAction(label = "取消", onClick = { showDpiPrompt = false })
        )
    }

    // Seamless Chinese / Emoji Text Input Modal
    if (showTextInputPrompt) {
        OmniLinkPromptDialog(
            title = "向手机输入文字",
            message = "支持中英文与 Emoji，点击发送后直接上屏到当前输入框",
            onDismissRequest = { showTextInputPrompt = false },
            content = {
                QuestTextField(
                    value = textInputDraft,
                    onValueChange = { textInputDraft = it },
                    label = "输入要发送的文字",
                    placeholder = "输入要发送的文字...",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            actions = listOf(
                OmniLinkAction(
                    label = "发送并粘贴",
                    primary = true,
                    onClick = {
                        if (textInputDraft.isNotBlank()) {
                            session.sendTextOrClipboardPaste(textInputDraft)
                            textInputDraft = ""
                        }
                        showTextInputPrompt = false
                    }
                ),
                OmniLinkAction(label = "取消", onClick = { showTextInputPrompt = false })
            )
        )
    }
}

class PhoneMirrorWindowActivity : PhoneAppWindowActivity()

private val OrnamentShadowPadding = 16.dp
private val QuickControlsWidth = 326.dp
private val QuickControlsHeight = 460.dp
private val QuickControlsGap = 17.dp
private val OrnamentOuterGap = 28.dp // 与左侧 TabBar (RailGap = 28.dp) 间隔完全一致

private fun externalBottomOrnamentPlacement(accessoryWidth: Dp, accessoryHeight: Dp): WindowModifier {
    // Keep the bottom of the toolbar anchored at -(OrnamentOuterGap + HomeToolbarHeight) below the parent bottom edge,
    // so when the "More" menu expands UPWARD, the toolbar pill itself stays rock-steady in place!
    val toolbarBottomY = -(OrnamentOuterGap + HomeToolbarHeight)
    val centerY = toolbarBottomY + accessoryHeight / 2
    return WindowModifier.size(
        accessoryWidth + OrnamentShadowPadding * 2,
        accessoryHeight + OrnamentShadowPadding * 2
    )
        .anchor(WindowAnchor(parent = WindowEdge.Bottom, child = WindowEdge.Center))
        .offset(x = 0.dp, y = centerY, z = OffsetStep.Near)
}

private fun externalQuickControlsPlacement(): WindowModifier =
    WindowModifier.size(
        QuickControlsWidth + OrnamentShadowPadding * 2,
        QuickControlsHeight + OrnamentShadowPadding * 2
    )
        .anchor(WindowAnchor(parent = WindowEdge.Bottom, child = WindowEdge.Center))
        .offset(
            x = 0.dp,
            y = QuickControlsHeight / 2 - OrnamentOuterGap + QuickControlsGap,
            z = OffsetStep.Near
        )
