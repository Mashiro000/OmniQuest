package com.omniquest.app.homescreen

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.questui.QuestActivityIndicator
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Standalone resizable window that hosts a 2D app on an off-screen [VirtualDisplay]
 * with real-time on-device Depth Anything 2D->3D stereoscopic rendering (GLES3 + TFLite).
 * Closing this window destroys the virtual display AND force-stops the hosted app.
 */
class VirtualAppWindowActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PACKAGE = "virtual_pkg"
        const val EXTRA_ACTIVITY = "virtual_activity"
        const val EXTRA_LABEL = "virtual_label"

        private val DISPARITY_LEVELS = listOf(0.032f to "弱", 0.048f to "中", 0.070f to "强")

        internal fun launch(context: Context, app: LaunchableApp) {
            val pkg = app.component.packageName
            val intent = Intent(context, VirtualAppWindowActivity::class.java).apply {
                data = Uri.parse("omniquest-virtual://$pkg")
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
                putExtra(EXTRA_PACKAGE, pkg)
                putExtra(EXTRA_ACTIVITY, app.component.className)
                putExtra(EXTRA_LABEL, app.label)
            }
            context.startActivity(intent)
        }
    }

    private var targetPackage: String = ""
    private var session: VirtualAppSessionManager.VirtualAppSession? = null
    private var depthEstimator: MidasDepthEstimator? = null
    private var glViewRef: VirtualStereoGlView? = null
    private var closingExplicitly = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass(blurRadiusPx = 0)

        targetPackage = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val activityName = intent.getStringExtra(EXTRA_ACTIVITY).orEmpty()
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { targetPackage }

        if (targetPackage.isBlank() || activityName.isBlank()) {
            finish()
            return
        }

        val active = VirtualAppSessionManager.getOrCreateSession(targetPackage, activityName, label)
        session = active
        val estimator = MidasDepthEstimator(applicationContext)
        depthEstimator = estimator

        setContent {
            QuestTheme {
                VirtualAppWindowContent(
                    session = active,
                    estimator = estimator,
                    onCloseAndKillApp = { closeAndTerminate() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        glViewRef?.onResume()
    }

    override fun onPause() {
        glViewRef?.onPause()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val active = session
        if (active != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                VirtualAppSessionManager.sendKey(this, active, KeyEvent.KEYCODE_BACK)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        glViewRef?.releaseResources()
        glViewRef = null
        depthEstimator?.close()
        depthEstimator = null
        val pkg = targetPackage
        if (!isChangingConfigurations && pkg.isNotBlank()) {
            closingExplicitly = true
            VirtualAppSessionManager.closeSession(applicationContext, pkg)
        }
        super.onDestroy()
    }

    private fun closeAndTerminate() {
        if (closingExplicitly) return
        closingExplicitly = true
        val pkg = targetPackage
        if (pkg.isNotBlank()) {
            VirtualAppSessionManager.closeSession(applicationContext, pkg)
        }
        finishAndRemoveTask()
    }

    @SuppressLint("ClickableViewAccessibility")
    @Composable
    private fun VirtualAppWindowContent(
        session: VirtualAppSessionManager.VirtualAppSession,
        estimator: MidasDepthEstimator,
        onCloseAndKillApp: () -> Unit,
    ) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val resizeHandler = remember { Handler(Looper.getMainLooper()) }
        var pendingResize by remember { mutableStateOf<Runnable?>(null) }

        var loading by remember(session) { mutableStateOf(true) }
        var errorMessage by remember(session) { mutableStateOf<String?>(null) }
        var stereoMode by remember(session) { mutableStateOf(VirtualStereoMode.OFF) }
        var disparityIdx by remember(session) { mutableIntStateOf(1) }
        var disparityValue by remember(session) { mutableFloatStateOf(DISPARITY_LEVELS[1].first) }
        var modelStatus by remember(session) { mutableStateOf<String?>(null) }
        var modelLoading by remember(session) { mutableStateOf(false) }
        var inferenceMs by remember(session) { mutableLongStateOf(0L) }
        var backendLabel by remember(session) { mutableStateOf("") }

        DisposableEffect(Unit) {
            onDispose {
                pendingResize?.let { resizeHandler.removeCallbacks(it) }
                pendingResize = null
            }
        }

        val ensureModelLoaded: () -> Unit = {
            if (!estimator.isReady && !modelLoading) {
                modelLoading = true
                modelStatus = "正在初始化 3D 深度引擎…"
                scope.launch {
                    val directLoad = withContext(Dispatchers.IO) { estimator.loadBundledOrFile() }
                    if (directLoad.isSuccess) {
                        backendLabel = estimator.backendLabel
                        modelStatus = null
                    } else {
                        val fileResult = MidasDepthEstimator.downloadModelIfMissing(context) { pct ->
                            scope.launch(Dispatchers.Main) {
                                modelStatus = "正在下载深度模型 $pct%…"
                            }
                        }
                        fileResult.fold(
                            onSuccess = { file ->
                                val loadRes = withContext(Dispatchers.IO) { estimator.load(file) }
                                loadRes.fold(
                                    onSuccess = {
                                        backendLabel = estimator.backendLabel
                                        modelStatus = null
                                    },
                                    onFailure = { err ->
                                        modelStatus = "模型加载失败：${err.message ?: "未知错误"}"
                                    },
                                )
                            },
                            onFailure = { err ->
                                modelStatus = err.message ?: "模型下载失败"
                            },
                        )
                    }
                    modelLoading = false
                }
            }
        }

        val is3dActive = stereoMode != VirtualStereoMode.OFF
        val surfaceShape = RoundedCornerShape(26.dp)

        Box(modifier = Modifier.fillMaxSize()) {
            // GPU video + real-time depth-model stereo surface
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(surfaceShape)
                    .background(Color(0xFF0E1015), surfaceShape)
                    .border(
                        width = if (is3dActive) 1.5.dp else 0.75.dp,
                        color = if (is3dActive) {
                            Color(0xFF4DA3FF).copy(alpha = 0.85f)
                        } else {
                            Color.White.copy(alpha = 0.14f)
                        },
                        shape = surfaceShape,
                    ),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    update = { view ->
                        view.stereoMode = stereoMode
                        view.disparityStrength = disparityValue
                        view.requestRender()
                    },
                    factory = { ctx ->
                        VirtualStereoGlView(
                            context = ctx,
                            estimator = estimator,
                            onSurfaceReady = { surface, width, height ->
                                val (hiW, hiH, hiDpi) = VirtualAppSessionManager.computeHighResTarget(width, height)
                                session.width = hiW
                                session.height = hiH
                                session.dpi = hiDpi
                                loading = true
                                errorMessage = null
                                VirtualAppSessionManager.attachSurfaceAndStart(
                                    context = ctx,
                                    session = session,
                                    surface = surface,
                                    onReady = {
                                        loading = false
                                        errorMessage = null
                                    },
                                    onError = { msg ->
                                        loading = false
                                        errorMessage = msg
                                    },
                                )
                            },
                            onSurfaceSizeChanged = { width, height ->
                                val (hiW, hiH, hiDpi) = VirtualAppSessionManager.computeHighResTarget(width, height)
                                pendingResize?.let { resizeHandler.removeCallbacks(it) }
                                val task = Runnable {
                                    if (!session.closing) {
                                        VirtualAppSessionManager.resizeSession(session, hiW, hiH, hiDpi)
                                    }
                                }
                                pendingResize = task
                                resizeHandler.postDelayed(task, 120L)
                            },
                            onStatsUpdate = { ms, backend ->
                                inferenceMs = ms
                                backendLabel = backend
                            },
                        ).apply {
                            glViewRef = this
                            isClickable = true
                            isFocusable = true
                            isFocusableInTouchMode = true

                            var buttonDown = false
                            val forwardPointer: (MotionEvent, Int, Int, Int) -> Unit = { event, mappedAction, source, buttonState ->
                                val w = width.coerceAtLeast(1).toFloat()
                                val h = height.coerceAtLeast(1).toFloat()
                                val nx = (event.x / w).coerceIn(0f, 1f)
                                val ny = (event.y / h).coerceIn(0f, 1f)
                                VirtualAppSessionManager.sendTouch(
                                    context = ctx,
                                    session = session,
                                    action = mappedAction,
                                    normX = nx,
                                    normY = ny,
                                    source = source,
                                    buttonState = buttonState,
                                )
                            }

                            setOnTouchListener { v, event ->
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        buttonDown = true
                                        forwardPointer(event, MotionEvent.ACTION_DOWN, InputDevice.SOURCE_TOUCHSCREEN, 0)
                                        true
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        forwardPointer(event, MotionEvent.ACTION_MOVE, InputDevice.SOURCE_TOUCHSCREEN, 0)
                                        true
                                    }
                                    MotionEvent.ACTION_UP -> {
                                        buttonDown = false
                                        v.performClick()
                                        forwardPointer(event, MotionEvent.ACTION_UP, InputDevice.SOURCE_TOUCHSCREEN, 0)
                                        true
                                    }
                                    MotionEvent.ACTION_CANCEL -> {
                                        buttonDown = false
                                        forwardPointer(event, MotionEvent.ACTION_CANCEL, InputDevice.SOURCE_TOUCHSCREEN, 0)
                                        true
                                    }
                                    else -> false
                                }
                            }

                            // Quest 3 controller raycast clicks can arrive as generic mouse button/hover events.
                            setOnGenericMotionListener { _, event ->
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_BUTTON_PRESS -> {
                                        buttonDown = true
                                        forwardPointer(event, MotionEvent.ACTION_DOWN, InputDevice.SOURCE_MOUSE, MotionEvent.BUTTON_PRIMARY)
                                        true
                                    }
                                    MotionEvent.ACTION_BUTTON_RELEASE -> {
                                        buttonDown = false
                                        forwardPointer(event, MotionEvent.ACTION_UP, InputDevice.SOURCE_MOUSE, MotionEvent.BUTTON_PRIMARY)
                                        true
                                    }
                                    MotionEvent.ACTION_HOVER_MOVE -> {
                                        if (buttonDown) {
                                            forwardPointer(event, MotionEvent.ACTION_MOVE, InputDevice.SOURCE_MOUSE, MotionEvent.BUTTON_PRIMARY)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    else -> false
                                }
                            }
                        }
                    },
                )

                // Loading / error overlay
                if (loading || errorMessage != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xD90E1015)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(28.dp),
                        ) {
                            if (errorMessage == null) {
                                QuestActivityIndicator(size = 28.dp, animated = true)
                                Text(
                                    text = "正在虚拟屏中启动「${session.label}」…",
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            } else {
                                Text(
                                    text = errorMessage.orEmpty(),
                                    color = Color(0xFFFF8A80),
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

                // Top hover auto-expanding borderless control pill (consistent with OMNI Link DesktopCastWindowActivity)
                val opaqueSurfaceColor = Color(0xFF1C212A)
                val triggerHoverSource = remember { MutableInteractionSource() }
                val hoveringTrigger by triggerHoverSource.collectIsHoveredAsState()
                val barHoverSource = remember { MutableInteractionSource() }
                val hoveringBar by barHoverSource.collectIsHoveredAsState()
                var barVisible by remember { mutableStateOf(false) }
                var revealNonce by remember { mutableIntStateOf(0) }
                var hoveredTip by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(hoveringTrigger, hoveringBar, revealNonce) {
                    if (hoveringTrigger || hoveringBar) {
                        barVisible = true
                    } else if (barVisible) {
                        delay(2200L)
                        barVisible = false
                        hoveredTip = null
                    }
                }

                val liveStatusText = when {
                    modelStatus != null -> modelStatus.orEmpty()
                    is3dActive && inferenceMs > 0L -> "${stereoMode.shortLabel} · MiDaS $backendLabel ${inferenceMs}ms · 强度${DISPARITY_LEVELS[disparityIdx].second}"
                    is3dActive -> "${stereoMode.shortLabel} · 强度${DISPARITY_LEVELS[disparityIdx].second}"
                    else -> null
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (!barVisible) {
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .width(88.dp)
                                .height(22.dp)
                                .hoverable(triggerHoverSource)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    barVisible = true
                                    revealNonce++
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 52.dp, height = 5.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.58f)),
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 10.dp),
                    ) {
                        AnimatedVisibility(
                            visible = barVisible,
                            enter = slideInVertically(tween(180)) { -it } + fadeIn(tween(160)),
                            exit = slideOutVertically(tween(160)) { -it } + fadeOut(tween(140)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .shadow(
                                        14.dp,
                                        CircleShape,
                                        ambientColor = Color.Black.copy(alpha = 0.4f),
                                        spotColor = Color.Black.copy(alpha = 0.4f),
                                    )
                                    .clip(CircleShape)
                                    .background(opaqueSurfaceColor)
                                    .hoverable(barHoverSource)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VirtualTopPillIconButton(
                                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                    tip = "返回",
                                    onHoverChange = { h -> hoveredTip = if (h) "返回" else null },
                                    onClick = {
                                        revealNonce++
                                        VirtualAppSessionManager.sendKey(context, session, KeyEvent.KEYCODE_BACK)
                                    },
                                )
                                val modeTip = "3D 模式：${stereoMode.label}"
                                VirtualTopPillIconButton(
                                    icon = Icons.Rounded.ViewInAr,
                                    tip = modeTip,
                                    active = is3dActive,
                                    onHoverChange = { h -> hoveredTip = if (h) modeTip else null },
                                    onClick = {
                                        revealNonce++
                                        val next = stereoMode.next()
                                        stereoMode = next
                                        if (next.needsDepthModel) {
                                            ensureModelLoaded()
                                        }
                                    },
                                )
                                val disparityTip = "视差强度：${DISPARITY_LEVELS[disparityIdx].second}"
                                VirtualTopPillIconButton(
                                    icon = Icons.Rounded.Tune,
                                    tip = disparityTip,
                                    active = is3dActive,
                                    onHoverChange = { h -> hoveredTip = if (h) disparityTip else null },
                                    onClick = {
                                        revealNonce++
                                        val nextIdx = (disparityIdx + 1) % DISPARITY_LEVELS.size
                                        disparityIdx = nextIdx
                                        disparityValue = DISPARITY_LEVELS[nextIdx].first
                                    },
                                )
                                VirtualTopPillIconButton(
                                    icon = Icons.Rounded.Close,
                                    tip = "关闭应用",
                                    destructive = true,
                                    onHoverChange = { h -> hoveredTip = if (h) "关闭应用" else null },
                                    onClick = onCloseAndKillApp,
                                )
                            }
                        }

                        val pillMessage = when {
                            modelStatus != null -> modelStatus
                            barVisible && hoveredTip != null -> hoveredTip
                            barVisible && liveStatusText != null -> liveStatusText
                            else -> null
                        }
                        AnimatedVisibility(
                            visible = pillMessage != null && !loading && errorMessage == null,
                            enter = fadeIn(tween(110)),
                            exit = fadeOut(tween(90)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(opaqueSurfaceColor)
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (modelLoading) {
                                    QuestActivityIndicator(size = 13.dp, animated = true)
                                }
                                Text(
                                    text = pillMessage.orEmpty(),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun VirtualTopPillIconButton(
        icon: ImageVector,
        tip: String,
        active: Boolean = false,
        destructive: Boolean = false,
        onHoverChange: (Boolean) -> Unit,
        onClick: () -> Unit,
    ) {
        val source = remember { MutableInteractionSource() }
        val hovered by source.collectIsHoveredAsState()
        LaunchedEffect(hovered) { onHoverChange(hovered) }

        val bg by animateColorAsState(
            targetValue = when {
                destructive && hovered -> Color(0xFFFF4D4F)
                destructive -> Color(0xFFE53935)
                active -> Color(0x5538BDF8)
                hovered -> Color.White.copy(alpha = 0.22f)
                else -> Color.White.copy(alpha = 0.08f)
            },
            label = "VirtualTopPillBg",
        )
        val fg = when {
            destructive -> Color.White
            active -> Color(0xFF7DD3FC)
            else -> Color.White.copy(alpha = 0.94f)
        }

        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(bg)
                .hoverable(source)
                .clickable(interactionSource = source, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = tip, tint = fg, modifier = Modifier.size(20.dp))
        }
    }
}
