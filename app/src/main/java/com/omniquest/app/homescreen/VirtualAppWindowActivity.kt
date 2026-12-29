package com.omniquest.app.homescreen

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.questui.QuestActivityIndicator
import dev.questui.QuestOrnamentToolbar
import dev.questui.QuestSelectionItem
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import metavrx.layout.compose.SpatialScene
import metavrx.layout.window.compose.layout.OffsetStep
import metavrx.layout.window.compose.layout.WindowAnchor
import metavrx.layout.window.compose.layout.WindowEdge
import metavrx.layout.window.compose.layout.WindowModifier
import metavrx.layout.window.compose.layout.anchor
import metavrx.layout.window.compose.layout.offset
import metavrx.layout.window.compose.layout.size

/**
 * Standalone resizable window that hosts a 2D app on an off-screen [VirtualDisplay]
 * with real-time on-device MiDaS 2D->3D stereoscopic rendering (GLES3 + TFLite).
 * Closing this window destroys the virtual display AND force-stops the hosted app.
 */
class VirtualAppWindowActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PACKAGE = "virtual_pkg"
        const val EXTRA_ACTIVITY = "virtual_activity"
        const val EXTRA_LABEL = "virtual_label"

        private val OrnamentShadowPadding = 16.dp
        private val OrnamentOuterGap = 17.dp
        private val DISPARITY_LEVELS = listOf(0.016f to "弱", 0.028f to "中", 0.042f to "强")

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
                SpatialScene {
                    VirtualAppWindowContent(
                        session = active,
                        estimator = estimator,
                        onCloseAndKillApp = { closeAndTerminate() },
                    )
                }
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
                modelStatus = "正在加载 MiDaS 深度模型…"
                scope.launch {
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
                    modelLoading = false
                }
            }
        }

        val is3dActive = stereoMode != VirtualStereoMode.OFF
        val surfaceShape = RoundedCornerShape(26.dp)

        Box(modifier = Modifier.fillMaxSize()) {
            // GPU video + real-time MiDaS stereo surface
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
                            val forwardPointer: (MotionEvent, Int) -> Unit = { event, mappedAction ->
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
                                )
                            }

                            setOnTouchListener { v, event ->
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        buttonDown = true
                                        forwardPointer(event, MotionEvent.ACTION_DOWN)
                                        true
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        forwardPointer(event, MotionEvent.ACTION_MOVE)
                                        true
                                    }
                                    MotionEvent.ACTION_UP -> {
                                        buttonDown = false
                                        v.performClick()
                                        forwardPointer(event, MotionEvent.ACTION_UP)
                                        true
                                    }
                                    MotionEvent.ACTION_CANCEL -> {
                                        buttonDown = false
                                        forwardPointer(event, MotionEvent.ACTION_CANCEL)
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
                                        forwardPointer(event, MotionEvent.ACTION_DOWN)
                                        true
                                    }
                                    MotionEvent.ACTION_BUTTON_RELEASE -> {
                                        buttonDown = false
                                        forwardPointer(event, MotionEvent.ACTION_UP)
                                        true
                                    }
                                    MotionEvent.ACTION_HOVER_MOVE -> {
                                        if (buttonDown) {
                                            forwardPointer(event, MotionEvent.ACTION_MOVE)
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

                // Live 3D mode / MiDaS status pill
                AnimatedVisibility(
                    visible = (is3dActive || modelStatus != null) && !loading && errorMessage == null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp),
                ) {
                    val statusText = when {
                        modelStatus != null -> modelStatus.orEmpty()
                        inferenceMs > 0L -> "${stereoMode.shortLabel} · MiDaS $backendLabel ${inferenceMs}ms · 强度${DISPARITY_LEVELS[disparityIdx].second}"
                        else -> "${stereoMode.shortLabel} · 强度${DISPARITY_LEVELS[disparityIdx].second}"
                    }
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xCC12161F))
                            .border(0.75.dp, Color(0xFF4DA3FF).copy(alpha = 0.65f), CircleShape)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (modelLoading) {
                            QuestActivityIndicator(size = 14.dp, animated = true)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.ViewInAr,
                                contentDescription = null,
                                tint = Color(0xFF5FB0FF),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Text(
                            text = statusText,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Fixed-size external bottom Ornament toolbar (anchored 17dp below window edge)
            val items: List<Triple<ImageVector, String, () -> Unit>> = listOf(
                Triple(Icons.AutoMirrored.Rounded.ArrowBack, "返回") {
                    VirtualAppSessionManager.sendKey(context, session, KeyEvent.KEYCODE_BACK)
                },
                Triple(Icons.Rounded.ViewInAr, if (is3dActive) "关闭 3D 视差" else "开启 3D 视差") {
                    val next = if (is3dActive) VirtualStereoMode.OFF else VirtualStereoMode.SBS
                    stereoMode = next
                    if (next != VirtualStereoMode.OFF) {
                        ensureModelLoaded()
                    }
                },
                Triple(Icons.Rounded.Tune, "视差强度：${DISPARITY_LEVELS[disparityIdx].second}") {
                    val nextIdx = (disparityIdx + 1) % DISPARITY_LEVELS.size
                    disparityIdx = nextIdx
                    disparityValue = DISPARITY_LEVELS[nextIdx].first
                },
                Triple(Icons.Rounded.Close, "关闭应用") {
                    onCloseAndKillApp()
                },
            )
            val slotWidth = 54.dp
            val toolbarWidth = (items.size * 54 + 24).dp

            HomeAccessory(
                key = "virtual-app-ornament-${session.packageName}",
                placement = externalBottomOrnamentPlacement(toolbarWidth, HomeToolbarHeight),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                QuestOrnamentToolbar(
                    modifier = Modifier
                        .width(toolbarWidth)
                        .shadow(12.dp, CircleShape),
                    color = Color(0xF024201D),
                    horizontalPadding = 12.dp,
                ) {
                    items.forEachIndexed { idx, (icon, label, action) ->
                        val isStereo = idx == 1
                        val isClose = idx == 3
                        QuestSelectionItem(
                            selected = isStereo && is3dActive,
                            label = label,
                            onClick = action,
                            modifier = Modifier
                                .width(slotWidth)
                                .height(48.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isStereo && is3dActive) Color(0xFF0A84FF).copy(alpha = 0.85f)
                                    else Color.Transparent
                                ),
                        ) { active ->
                            Icon(
                                imageVector = icon,
                                contentDescription = label,
                                tint = when {
                                    isClose -> Color(0xFFFF6961)
                                    isStereo && is3dActive -> Color.White
                                    active -> Color.White
                                    else -> Color.White.copy(alpha = 0.85f)
                                },
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun externalBottomOrnamentPlacement(accessoryWidth: Dp, accessoryHeight: Dp): WindowModifier {
        val toolbarBottomY = -(OrnamentOuterGap + HomeToolbarHeight)
        val centerY = toolbarBottomY + accessoryHeight / 2
        return WindowModifier.size(
            accessoryWidth + OrnamentShadowPadding * 2,
            accessoryHeight + OrnamentShadowPadding * 2,
        )
            .anchor(WindowAnchor(parent = WindowEdge.Bottom, child = WindowEdge.Center))
            .offset(x = 0.dp, y = centerY, z = OffsetStep.Near)
    }
}
