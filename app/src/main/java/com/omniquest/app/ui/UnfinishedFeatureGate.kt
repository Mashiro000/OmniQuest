package com.omniquest.app.ui

import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LockClock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.omniquest.app.BuildConfig
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.core.designsystem.LocalSpatialHazeState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniVisionMenuSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val UNFINISHED_CONFIRM_COUNTDOWN_SECONDS = 3

/**
 * 进程内记录本次启动会话中已确认过风险提示的未完成模块。
 * 不写入磁盘持久化，确保每次重启应用后仍会提醒用户。
 */
internal object UnfinishedFeatureGateState {
    private var confirmedKeys by mutableStateOf(emptySet<String>())

    fun isConfirmed(key: String): Boolean = key in confirmedKeys

    fun confirm(key: String) {
        confirmedKeys = confirmedKeys + key
    }
}

/**
 * 未完成功能醒目拦截弹窗：
 * - 覆盖「智能优化」「垃圾清理」「清理工具」「空间透镜」
 * - 明确提示当前处于未完成状态、仍需多次测试，建议用户请勿使用
 * - 确认按钮强制 15 秒单调时钟倒计时，倒计时结束前禁用点击并拦截下层所有交互
 */
@Composable
internal fun UnfinishedFeatureGate(
    featureKey: String,
    featureName: String,
    content: @Composable () -> Unit
) {
    if (BuildConfig.DEBUG || UnfinishedFeatureGateState.isConfirmed(featureKey)) {
        content()
        return
    }

    var remainingSeconds by remember(featureKey) {
        mutableIntStateOf(UNFINISHED_CONFIRM_COUNTDOWN_SECONDS)
    }
    val deadlineElapsedMs = remember(featureKey) {
        SystemClock.elapsedRealtime() + UNFINISHED_CONFIRM_COUNTDOWN_SECONDS * 1_000L
    }

    val scaleAnim = remember(featureKey) { Animatable(0.95f) }
    val alphaAnim = remember(featureKey) { Animatable(0f) }
    val blurAnim = remember(featureKey) { Animatable(12f) }

    LaunchedEffect(featureKey) {
        launch { scaleAnim.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) }
        launch { blurAnim.animateTo(0f, tween(280, easing = FastOutSlowInEasing)) }
        launch { alphaAnim.animateTo(1f, tween(240, easing = FastOutSlowInEasing)) }
    }

    LaunchedEffect(featureKey, deadlineElapsedMs) {
        while (true) {
            val leftMs = deadlineElapsedMs - SystemClock.elapsedRealtime()
            if (leftMs <= 0L) {
                remainingSeconds = 0
                break
            }
            val nextSeconds = ((leftMs + 999L) / 1_000L).toInt()
                .coerceIn(1, UNFINISHED_CONFIRM_COUNTDOWN_SECONDS)
            remainingSeconds = nextSeconds
            val waitMs = (leftMs - (nextSeconds - 1) * 1_000L).coerceIn(50L, 1_000L)
            delay(waitMs)
        }
    }

    fun leaveToSafeSection() {
        QuestNavState.navigate(TopLevelCategory.Overview, "apps")
    }

    BackHandler(enabled = true) { leaveToSafeSection() }

    val tokens = LocalSpatialTokens.current
    val hazeState = LocalSpatialHazeState.current
    val isDark = tokens.isDark
    val unlocked = remainingSeconds == 0

    val textPrimary = if (isDark) Color.White.copy(alpha = 0.96f) else Color(0xFF0F172A)
    val textSecondary = if (isDark) Color.White.copy(alpha = 0.78f) else Color(0xFF334155)
    val warnAccent = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val dangerAccent = if (isDark) Color(0xFFF87171) else Color(0xFFDC2626)
    val warnSurface = if (isDark) Color(0xFFF59E0B).copy(alpha = 0.14f) else Color(0xFFF59E0B).copy(alpha = 0.12f)
    val warnBorder = warnAccent.copy(alpha = if (isDark) 0.48f else 0.42f)
    val cancelBg = if (isDark) Color.White.copy(alpha = 0.12f) else Color(0xFF0F172A).copy(alpha = 0.08f)
    val confirmBg = when {
        unlocked -> if (isDark) Color(0xFFF59E0B).copy(alpha = 0.92f) else Color(0xFFD97706)
        else -> if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFF0F172A).copy(alpha = 0.06f)
    }
    val confirmBorder = when {
        unlocked -> warnAccent.copy(alpha = 0.85f)
        else -> if (isDark) Color.White.copy(alpha = 0.14f) else Color(0xFF0F172A).copy(alpha = 0.12f)
    }
    val confirmText = when {
        unlocked -> Color(0xFF111827)
        else -> if (isDark) Color.White.copy(alpha = 0.45f) else Color(0xFF475569).copy(alpha = 0.65f)
    }

    val progress = 1f - (remainingSeconds.toFloat() / UNFINISHED_CONFIRM_COUNTDOWN_SECONDS.toFloat())

    Dialog(
        onDismissRequest = ::leaveToSafeSection,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.let { w ->
                w.setDimAmount(0f)
                w.setLayout(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(featureKey) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                        }
                    }
                }
                .background(Color.Black.copy(alpha = (if (isDark) 0.56f else 0.36f) * alphaAnim.value.coerceIn(0f, 1f)))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
        OmniVisionMenuSurface(
            hazeState = hazeState,
            cornerRadius = 28.dp,
            drawOwnBackdrop = false,
            modifier = Modifier
                .widthIn(min = 380.dp, max = 500.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                    alpha = alphaAnim.value.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin.Center
                    val b = blurAnim.value
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && b > 0.3f) {
                        renderEffect = android.graphics.RenderEffect
                            .createBlurEffect(b, b, android.graphics.Shader.TileMode.CLAMP)
                            .asComposeRenderEffect()
                    }
                }
                .border(1.5.dp, warnBorder, RoundedCornerShape(28.dp))
                .background(tokens.panelBaseColor.copy(alpha = 0.96f), RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(warnSurface)
                        .border(1.5.dp, warnBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = warnAccent,
                        modifier = Modifier.size(34.dp)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "未完成功能 · 请勿使用",
                        color = dangerAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    )
                    Text(
                        text = "「$featureName」尚未完成",
                        color = textPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(warnSurface)
                        .border(1.dp, warnBorder.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "智能优化、垃圾清理、清理工具与空间透镜目前仍处于未完成状态，还需要多次测试和修复才可以使用。",
                        color = textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "当前可能存在扫描耗时过长、重复扫描或清理异常等问题，强烈建议你现阶段请勿使用这些功能。",
                        color = textSecondary,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp
                    )
                }

                // 倒计时进度条
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (unlocked) warnAccent else dangerAccent.copy(alpha = 0.85f))
                    )
                }

                Spacer(Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(cancelBg)
                            .clickable(onClick = ::leaveToSafeSection),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "返回其他功能",
                            color = textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1.25f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(confirmBg)
                            .border(1.dp, confirmBorder, RoundedCornerShape(14.dp))
                            .semantics { if (!unlocked) disabled() }
                            .clickable(enabled = unlocked) {
                                if (remainingSeconds <= 0) {
                                    UnfinishedFeatureGateState.confirm(featureKey)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (!unlocked) {
                                Icon(
                                    imageVector = Icons.Rounded.LockClock,
                                    contentDescription = null,
                                    tint = confirmText,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = if (unlocked) "确认仍要使用" else "确认（${remainingSeconds}s）",
                                color = confirmText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
    }
}
