package com.omniquest.app.omnifiles

import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuSurface
import com.omniquest.core.designsystem.VisionPopoverOpenSpring
import com.omniquest.core.designsystem.VisionPopoverCloseTween
import com.omniquest.core.designsystem.visionPopoverOpacity
import com.omniquest.core.designsystem.visionPopoverScale
import com.omniquest.core.designsystem.drawMenuBackdropCutoutAndShadow
import com.omniquest.core.designsystem.visionPopoverGlassFinish
import com.omniquest.core.designsystem.rememberVisionPopoverHazeStyle
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.questui.QuestSelectionItem
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 严格遵循 QuestUI（visionOS for Quest）规范的空间无色玻璃菜单与弹性弹窗体系：
 * - 无色实时 Haze 模糊 + 外侧柔和悬浮阴影 + 无边框无高光
 * - 自动适配窗口剩余高度，超出一屏时可滚动并显示居中短胶囊滚动条
 * - 长按文件菜单根据周围空间智能停靠（优先右侧 → 左侧 → 下方 → 上方）并带平滑弹性过渡
 */

private const val TagMenuTransitionMillis = 300

/**
 * 居中弹窗容器（与文件夹页面切换完全一致的 visionOS 空间纵深上浮/下沉 + 光学模糊过渡）：
 * - 打开（上浮）：0.94 -> 1.0 微幅放大 + 14px -> 0px 光学去模糊 + 淡入
 * - 关闭（下沉）：1.0 -> 0.94 微幅回退 + 0px -> 14px 光学模糊 + 淡出
 */
@Composable
internal fun OmniAnimatedModalOverlay(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    var mounted by remember { mutableStateOf(visible) }
    val scaleAnim = remember { Animatable(0.94f) }
    val alphaAnim = remember { Animatable(0f) }
    val blurAnim = remember { Animatable(14f) }

    LaunchedEffect(visible) {
        if (visible) {
            if (!mounted) {
                scaleAnim.snapTo(0.94f)
                blurAnim.snapTo(14f)
                alphaAnim.snapTo(0f)
            }
            mounted = true
            launch { scaleAnim.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }
            launch { blurAnim.animateTo(0f, tween(320, easing = FastOutSlowInEasing)) }
            launch { alphaAnim.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }
        } else if (mounted) {
            val sJob = launch { scaleAnim.animateTo(0.94f, tween(260, easing = FastOutSlowInEasing)) }
            val bJob = launch { blurAnim.animateTo(14f, tween(240, easing = FastOutSlowInEasing)) }
            val aJob = launch { alphaAnim.animateTo(0f, tween(240, easing = FastOutSlowInEasing)) }
            aJob.join()
            sJob.cancel()
            bJob.cancel()
            mounted = false
        }
    }

    if (!mounted) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.22f * alphaAnim.value.coerceIn(0f, 1f)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismissRequest
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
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
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            content = content
        )
    }
}

internal data class OmniInlineMenuAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

@Composable
internal fun OmniVisionMenuInlineActions(
    actions: List<OmniInlineMenuAction>,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        actions.forEach { action ->
            QuestSelectionItem(
                selected = false,
                label = action.label,
                onClick = action.onClick,
                role = Role.Button,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = action.label,
                    tint = Color.White.copy(alpha = 0.96f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * 菜单内联子页面切换容器：完全复用文件夹页面切换的空间纵深「上浮 / 下沉 + 光学模糊」过渡：
 * - 进入子页面（inSubpage = true，如点击「标签」）：旧页 1.0 -> 0.94 下沉微缩虚化，新页 1.06 -> 1.0 收拢清晰淡入
 * - 返回主菜单（inSubpage = false，如点击「< 标签」）：旧页 1.0 -> 1.06 放大虚化淡出，主菜单 0.94 -> 1.0 上浮清晰淡入
 */
@Composable
internal fun OmniMenuDepthSubpage(
    inSubpage: Boolean,
    mainContent: @Composable ColumnScope.() -> Unit,
    subpageContent: @Composable ColumnScope.() -> Unit
) {
    AnimatedContent(
        targetState = inSubpage,
        transitionSpec = {
            (fadeIn(animationSpec = tween(TagMenuTransitionMillis, easing = FastOutSlowInEasing)) togetherWith
                fadeOut(animationSpec = tween(TagMenuTransitionMillis, easing = FastOutSlowInEasing)))
                .using(SizeTransform(clip = true) { _, _ ->
                    tween(TagMenuTransitionMillis, easing = FastOutSlowInEasing)
                })
        },
        label = "MenuDepthSubpage"
    ) { showSub ->
        val transScale by transition.animateFloat(
            transitionSpec = { tween(TagMenuTransitionMillis, easing = FastOutSlowInEasing) },
            label = "MenuSubpageScale"
        ) { state ->
            when (state) {
                EnterExitState.PreEnter -> if (inSubpage) 1.06f else 0.94f
                EnterExitState.Visible -> 1f
                EnterExitState.PostExit -> if (inSubpage) 0.94f else 1.06f
            }
        }
        val transBlurPx by transition.animateFloat(
            transitionSpec = { tween(TagMenuTransitionMillis, easing = FastOutSlowInEasing) },
            label = "MenuSubpageBlur"
        ) { state ->
            when (state) {
                EnterExitState.Visible -> 0f
                else -> 12f
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = transScale
                    scaleY = transScale
                    transformOrigin = TransformOrigin.Center
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && transBlurPx > 0.3f) {
                        renderEffect = android.graphics.RenderEffect
                            .createBlurEffect(transBlurPx, transBlurPx, android.graphics.Shader.TileMode.CLAMP)
                            .asComposeRenderEffect()
                    }
                },
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (showSub) subpageContent() else mainContent()
        }
    }
}

/**
 * 菜单内联二级「标签」子面板：直接在原下拉/长按菜单内部原地切换，不关闭原面板也不从屏幕中央弹窗。
 */
@Composable
internal fun OmniVisionTagSubmenuContent(
    activeTagNames: Set<String>,
    onToggleTag: (OmniFileTag) -> Unit,
    onBack: () -> Unit
) {
    val backSource = remember { MutableInteractionSource() }
    val backHovered by backSource.collectIsHoveredAsState()
    val backFocused by backSource.collectIsFocusedAsState()
    val backPressed by backSource.collectIsPressedAsState()
    val backBg by animateColorAsState(
        targetValue = when {
            backPressed -> Color.White.copy(alpha = 0.24f)
            backHovered || backFocused -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        animationSpec = tween(110),
        label = "TagSubmenuBackBg"
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(CircleShape)
                .background(backBg)
                .hoverable(backSource)
                .clickable(
                    interactionSource = backSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onBack
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = "返回",
                tint = Color.White.copy(alpha = 0.78f),
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "标签",
                color = Color.White.copy(alpha = 0.96f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }

        OmniVisionMenuDivider()

        OmniFileTag.entries.forEach { tag ->
            val checked = tag.name in activeTagNames
            val source = remember { MutableInteractionSource() }
            val hovered by source.collectIsHoveredAsState()
            val focused by source.collectIsFocusedAsState()
            val pressed by source.collectIsPressedAsState()
            val rowBg by animateColorAsState(
                targetValue = when {
                    pressed -> Color.White.copy(alpha = 0.24f)
                    hovered || focused -> Color.White.copy(alpha = 0.14f)
                    else -> Color.Transparent
                },
                animationSpec = tween(110),
                label = "TagSubmenuRowBg"
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(rowBg)
                    .hoverable(source)
                    .clickable(
                        interactionSource = source,
                        indication = null,
                        role = Role.Button,
                        onClick = { onToggleTag(tag) }
                    )
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(tag.color)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = tag.label,
                    color = Color.White.copy(alpha = 0.96f),
                    fontSize = 15.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                if (checked) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.96f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * 长按文件智能停靠上下文菜单：
 * - 不再重复绘制文件图标副本（原网格/列表中的真实图标会原地平滑浮起高亮）
 * - 菜单自动检测被长按图标四周的可用空白区域，优先停靠左侧/右侧，空间不足时再放下方/上方
 * - 菜单高度自适应窗口高度，放不下时平滑滚动并显示居中短胶囊滚动条
 */
@Composable
internal fun OmniFileContextMenuOverlay(
    entry: OmniFileEntry?,
    anchorBounds: Rect?,
    hazeState: HazeState,
    inTrash: Boolean,
    isFavoriteFolder: Boolean,
    canShowEnclosingFolder: Boolean,
    activeTags: Set<String>,
    onDismiss: () -> Unit,
    onQuickLook: (OmniFileEntry) -> Unit,
    onOpenWith: (OmniFileEntry) -> Unit,
    onInstallApk: (OmniFileEntry) -> Unit,
    onExtractZip: (OmniFileEntry) -> Unit,
    onCopy: (OmniFileEntry) -> Unit,
    onMove: (OmniFileEntry) -> Unit,
    onCopyPath: (OmniFileEntry) -> Unit,
    onGetInfo: (OmniFileEntry) -> Unit,
    onRename: (OmniFileEntry) -> Unit,
    onCompress: (OmniFileEntry) -> Unit,
    onDuplicate: (OmniFileEntry) -> Unit,
    onShowInEnclosingFolder: (OmniFileEntry) -> Unit,
    onToggleFavorite: (OmniFileEntry) -> Unit,
    onToggleTag: (OmniFileEntry, OmniFileTag) -> Unit,
    onMoveToTrash: (OmniFileEntry) -> Unit,
    onRestoreFromTrash: (OmniFileEntry) -> Unit,
    onDeletePermanently: (OmniFileEntry) -> Unit,
) {
    var lastEntry by remember { mutableStateOf(entry) }
    var lastBounds by remember { mutableStateOf(anchorBounds) }
    if (entry != null) {
        lastEntry = entry
        lastBounds = anchorBounds
    }

    var showingTagsSubmenu by remember(lastEntry?.path) { mutableStateOf(false) }

    var mounted by remember { mutableStateOf(entry != null) }
    var openedAtMs by remember { mutableStateOf(0L) }
    var animatedEntryPath by remember { mutableStateOf<String?>(null) }
    val progress = remember { Animatable(0f) }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(entry?.path, menuSize.height > 0) {
        if (entry != null) {
            if (!mounted) {
                openedAtMs = SystemClock.uptimeMillis()
                progress.snapTo(0f)
                animatedEntryPath = null
                mounted = true
            }
            if (menuSize.height > 0 && animatedEntryPath != entry.path) {
                animatedEntryPath = entry.path
                progress.snapTo(0f)
                progress.animateTo(1f, VisionPopoverOpenSpring)
            }
        } else if (mounted) {
            animatedEntryPath = null
            progress.animateTo(0f, VisionPopoverCloseTween)
            mounted = false
            showingTagsSubmenu = false
            menuSize = IntSize.Zero
        }
    }

    val current = lastEntry
    if (!mounted || current == null) return

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val rootW = constraints.maxWidth.toFloat()
        val rootH = constraints.maxHeight.toFloat()
        val marginPx = with(density) { 18.dp.toPx() }
        val gapPx = with(density) { 12.dp.toPx() }
        val menuWidthDp = 264.dp
        val menuW = with(density) { menuWidthDp.toPx() }
        val menuH = if (menuSize.height > 0) menuSize.height.toFloat() else with(density) { 380.dp.toPx() }
        val menuCornerPx = with(density) { 26.dp.toPx() }
        val blurPx = with(density) { 26.dp.toPx() }
        val shadowOffsetY = with(density) { 8.dp.toPx() }

        val anchor = lastBounds ?: Rect(rootW * 0.42f, rootH * 0.35f, rootW * 0.56f, rootH * 0.55f)
        val spaceLeft = anchor.left - gapPx - marginPx
        val spaceRight = rootW - (anchor.right + gapPx) - marginPx
        val spaceBelow = rootH - (anchor.bottom + gapPx) - marginPx

        val menuX: Float
        val menuY: Float
        val menuPivotX: Float
        val menuPivotY: Float
        val menuMaxHeightPx: Float

        // 智能选择菜单停靠方向：优先右侧/左侧空白较大的那一边，其次下方/上方
        // 锚点严格锁定在最靠近浮起卡片的那一角（如左侧停靠锁右上角 (1, 0)，右侧停靠锁左上角 (0, 0)）
        when {
            spaceRight >= menuW && spaceRight >= spaceLeft -> {
                menuX = anchor.right + gapPx
                menuMaxHeightPx = (rootH - marginPx * 2f).coerceAtLeast(200f)
                menuY = anchor.top.coerceIn(marginPx, (rootH - minOf(menuH, menuMaxHeightPx) - marginPx).coerceAtLeast(marginPx))
                menuPivotX = 0f
                menuPivotY = ((anchor.top - menuY) / minOf(menuH, menuMaxHeightPx).coerceAtLeast(1f)).coerceIn(0f, 0.92f)
            }
            spaceLeft >= menuW -> {
                menuX = (anchor.left - gapPx - menuW).coerceAtLeast(marginPx)
                menuMaxHeightPx = (rootH - marginPx * 2f).coerceAtLeast(200f)
                menuY = anchor.top.coerceIn(marginPx, (rootH - minOf(menuH, menuMaxHeightPx) - marginPx).coerceAtLeast(marginPx))
                menuPivotX = 1f
                menuPivotY = ((anchor.top - menuY) / minOf(menuH, menuMaxHeightPx).coerceAtLeast(1f)).coerceIn(0f, 0.92f)
            }
            spaceRight >= menuW -> {
                menuX = anchor.right + gapPx
                menuMaxHeightPx = (rootH - marginPx * 2f).coerceAtLeast(200f)
                menuY = anchor.top.coerceIn(marginPx, (rootH - minOf(menuH, menuMaxHeightPx) - marginPx).coerceAtLeast(marginPx))
                menuPivotX = 0f
                menuPivotY = ((anchor.top - menuY) / minOf(menuH, menuMaxHeightPx).coerceAtLeast(1f)).coerceIn(0f, 0.92f)
            }
            spaceBelow >= with(density) { 200.dp.toPx() } -> {
                menuX = (anchor.center.x - menuW / 2f).coerceIn(marginPx, (rootW - menuW - marginPx).coerceAtLeast(marginPx))
                menuY = anchor.bottom + gapPx
                menuMaxHeightPx = (rootH - menuY - marginPx).coerceAtLeast(180f)
                menuPivotX = ((anchor.center.x - menuX) / menuW).coerceIn(0.12f, 0.88f)
                menuPivotY = 0f
            }
            else -> {
                menuX = (anchor.center.x - menuW / 2f).coerceIn(marginPx, (rootW - menuW - marginPx).coerceAtLeast(marginPx))
                menuMaxHeightPx = (anchor.top - gapPx - marginPx).coerceAtLeast(180f)
                menuY = (anchor.top - gapPx - minOf(menuH, menuMaxHeightPx)).coerceAtLeast(marginPx)
                menuPivotX = ((anchor.center.x - menuX) / menuW).coerceIn(0.12f, 0.88f)
                menuPivotY = 1f
            }
        }

        val curAlpha = visionPopoverOpacity(progress.value)
        val curMenuScale = visionPopoverScale(progress.value)
        val menuMaxHeightDp = with(density) { menuMaxHeightPx.toDp() }

        val fullMenuW = if (menuSize.width > 0) menuSize.width.toFloat() else menuW
        val fullMenuH = if (menuSize.height > 0) menuSize.height.toFloat() else 0f
        val liveMenuW = fullMenuW * curMenuScale
        val liveMenuH = fullMenuH * curMenuScale
        val liveMenuLeft = menuX + fullMenuW * menuPivotX * (1f - curMenuScale)
        val liveMenuTop = menuY + fullMenuH * menuPivotY * (1f - curMenuScale)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    if (liveMenuW > 1f && liveMenuH > 1f && curAlpha > 0.01f) {
                        drawMenuBackdropCutoutAndShadow(
                            left = liveMenuLeft,
                            top = liveMenuTop,
                            width = liveMenuW,
                            height = liveMenuH,
                            cornerPx = menuCornerPx * curMenuScale,
                            alpha = curAlpha,
                            blurPx = blurPx,
                            shadowOffsetY = shadowOffsetY
                        )
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        // 防止长按松手瞬间触发背景点击导致菜单立即关闭
                        if (SystemClock.uptimeMillis() - openedAtMs > 260L) {
                            onDismiss()
                        }
                    }
                )
        ) {
            // 菜单实时 Haze 背景（每帧按实时经过区域采样）
            val popoverHazeStyle = rememberVisionPopoverHazeStyle()
            if (liveMenuW > 1f && liveMenuH > 1f) {
                val liveMenuCorner = (26f * curMenuScale).dp
                val liveMenuShape = RoundedCornerShape(liveMenuCorner)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(liveMenuLeft.roundToInt(), liveMenuTop.roundToInt()) }
                        .size(with(density) { liveMenuW.toDp() }, with(density) { liveMenuH.toDp() })
                        .clip(liveMenuShape)
                        .hazeEffect(
                            state = hazeState,
                            style = popoverHazeStyle
                        ) { alpha = curAlpha }
                        .visionPopoverGlassFinish(cornerRadius = liveMenuCorner, alpha = curAlpha)
                )
            }

            // 智能停靠上下文菜单内容（支持在原面板内平滑切换至「标签」二级子菜单）
            OmniVisionMenuSurface(
                hazeState = hazeState,
                hazeAlpha = curAlpha,
                drawOwnBackdrop = false,
                drawOwnHaze = false,
                maxHeight = menuMaxHeightDp,
                animateContentSize = false,
                modifier = Modifier
                    .offset { IntOffset(menuX.roundToInt(), menuY.roundToInt()) }
                    .width(menuWidthDp)
                    .onSizeChanged { menuSize = it }
                    .graphicsLayer {
                        scaleX = curMenuScale
                        scaleY = curMenuScale
                        alpha = curAlpha
                        transformOrigin = TransformOrigin(menuPivotX, menuPivotY)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                OmniMenuDepthSubpage(
                    inSubpage = showingTagsSubmenu,
                    subpageContent = {
                        OmniVisionTagSubmenuContent(
                            activeTagNames = activeTags,
                            onToggleTag = { tag -> onToggleTag(current, tag) },
                            onBack = { showingTagsSubmenu = false }
                        )
                    },
                    mainContent = {
                        if (!inTrash) {
                            OmniVisionMenuInlineActions(
                                actions = listOf(
                                    OmniInlineMenuAction("复制", Icons.Rounded.ContentCopy) { onCopy(current) },
                                    OmniInlineMenuAction("移动", Icons.AutoMirrored.Rounded.DriveFileMove) { onMove(current) },
                                    OmniInlineMenuAction("复制路径", Icons.Rounded.IosShare) { onCopyPath(current) },
                                )
                            )
                            OmniVisionMenuDivider()

                            OmniVisionMenuRow(
                                label = if (current.isDirectory) "打开文件夹" else "快速查看",
                                leadingIcon = Icons.Rounded.Visibility,
                                onClick = { onQuickLook(current) }
                            )
                            OmniVisionMenuRow(
                                label = "打开方式",
                                leadingIcon = Icons.Rounded.OpenInNew,
                                onClick = { onOpenWith(current) }
                            )
                            if (current.isApkPackage) {
                                OmniVisionMenuRow(
                                    label = "用 InstallerX 安装",
                                    leadingIcon = Icons.Rounded.InstallMobile,
                                    onClick = { onInstallApk(current) }
                                )
                            }
                            if (current.isArchive && current.extension == "zip") {
                                OmniVisionMenuRow(
                                    label = "解压到当前目录",
                                    leadingIcon = Icons.Rounded.Archive,
                                    onClick = { onExtractZip(current) }
                                )
                            }

                            OmniVisionMenuDivider()

                            OmniVisionMenuRow(
                                label = "显示简介",
                                leadingIcon = Icons.Rounded.Info,
                                onClick = { onGetInfo(current) }
                            )
                            OmniVisionMenuRow(
                                label = "重命名",
                                leadingIcon = Icons.Rounded.DriveFileRenameOutline,
                                onClick = { onRename(current) }
                            )
                            OmniVisionMenuRow(
                                label = "压缩",
                                leadingIcon = Icons.Rounded.FolderZip,
                                onClick = { onCompress(current) }
                            )
                            OmniVisionMenuRow(
                                label = "制作副本",
                                leadingIcon = Icons.Rounded.FileCopy,
                                onClick = { onDuplicate(current) }
                            )

                            if (canShowEnclosingFolder || current.isDirectory) {
                                OmniVisionMenuDivider()
                                if (canShowEnclosingFolder) {
                                    OmniVisionMenuRow(
                                        label = "在所在文件夹中显示",
                                        leadingIcon = Icons.Rounded.FolderOpen,
                                        onClick = { onShowInEnclosingFolder(current) }
                                    )
                                }
                                if (current.isDirectory) {
                                    OmniVisionMenuRow(
                                        label = if (isFavoriteFolder) "从个人收藏移除" else "添加到个人收藏",
                                        leadingIcon = Icons.Rounded.Star,
                                        onClick = { onToggleFavorite(current) }
                                    )
                                }
                            }

                            OmniVisionMenuDivider()

                            OmniVisionMenuRow(
                                label = "标签",
                                leadingIcon = Icons.AutoMirrored.Rounded.Label,
                                showChevron = true,
                                onClick = { showingTagsSubmenu = true }
                            )
                            OmniVisionMenuRow(
                                label = if (current.path.onPhone()) "从手机永久删除" else "移到最近删除",
                                leadingIcon = Icons.Rounded.DeleteOutline,
                                destructive = true,
                                onClick = { onMoveToTrash(current) }
                            )
                        } else {
                            OmniVisionMenuRow(
                                label = "放回原处",
                                leadingIcon = Icons.Rounded.Restore,
                                onClick = { onRestoreFromTrash(current) }
                            )
                            OmniVisionMenuRow(
                                label = "显示简介",
                                leadingIcon = Icons.Rounded.Info,
                                onClick = { onGetInfo(current) }
                            )
                            OmniVisionMenuDivider()
                            OmniVisionMenuRow(
                                label = "彻底删除",
                                leadingIcon = Icons.Rounded.DeleteOutline,
                                destructive = true,
                                onClick = { onDeletePermanently(current) }
                            )
                        }
                    }
                )
            }
        }
    }
}
