package com.omniquest.app.omnifiles

import com.omniquest.core.designsystem.rememberVisionFloatingCardBaseColor
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniAnchoredVisionMenu
import com.omniquest.core.designsystem.visionPopoverGlassFinish
import com.omniquest.core.designsystem.rememberVisionPopoverHazeStyle
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.omniquest.app.OmniContainer
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.openToolWindow
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.questui.QuestButton
import dev.questui.QuestButtonShape
import dev.questui.QuestButtonSize
import dev.questui.QuestCheckbox
import dev.questui.QuestDropdownButton
import dev.questui.QuestDropdownSize
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestSeparator
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

private val VisionAccentBlue = Color(0xFF42A5F5)
private val PopoverSurface = Color(0xE8323640)

private enum class DragNavTarget { BACK, FORWARD }

private class OmniDropPage(val locationId: String, val viewMode: OmniFileViewMode) {
    var viewport: LayoutCoordinates? = null
    val folders = linkedMapOf<String, Pair<OmniFileEntry, LayoutCoordinates>>()
}


/**
 * OmniFiles（文件管理）主界面 — 基于 QuestUI（visionOS for Quest）组件库，
 * 复刻 Apple visionOS Files 的侧边栏、路径下拉菜单、视图/排序浮层、图标/列表/分栏三视图与完整文件操作。
 */
@Composable
fun OmniFilesScreen(modifier: Modifier = Modifier, phoneRequest: Int? = null, initialFolder: String? = null) {
    val context = LocalContext.current
    val container = remember(context) { OmniContainer.get(context) }
    val controller = remember(context, container) { OmniFilesController(context, container.shizuku) }
    LaunchedEffect(initialFolder) {
        val root = android.os.Environment.getExternalStorageDirectory().path
        if (initialFolder != null && (initialFolder == root || initialFolder.startsWith("$root/")) &&
            java.io.File(initialFolder).canonicalPath == initialFolder) controller.openFolder(initialFolder)
    }

    val runtime by container.phoneCast.runtime.collectAsState()
    val device=runtime.activeDevice?.takeIf { runtime.connected }
    LaunchedEffect(device?.id,phoneRequest) {
        controller.deviceChanged(device?.id)
        if (device!=null && phoneRequest!=null) controller.navigateTo(OmniFileLocation.PhoneDevice(device.id,device.model))
    }
    val config by controller.config.collectAsState()
    val location by controller.location.collectAsState()
    val rawEntries by controller.entries.collectAsState()
    val pageSnapshot by controller.pageSnapshot.collectAsState()
    val loading by controller.loading.collectAsState()
    val shizukuStatus by controller.shizukuStatus.collectAsState()
    val clipboard by controller.clipboard.collectAsState()
    val externalStorages by controller.externalStorages.collectAsState()
    val storageSummary by controller.storageSummary.collectAsState()
    val toast by controller.toastMessage.collectAsState()
    val transferProgress by controller.transferProgress.collectAsState()
    val undoMoveCount by controller.undoMoveCount.collectAsState()
    val activeConflict by controller.activeConflict.collectAsState()
    val canGoBack by controller.canGoBack.collectAsState()
    val canGoForward by controller.canGoForward.collectAsState()
    val navDirection by controller.navDirection.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var selectMode by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf(setOf<String>()) }

    var showSidebarMenu by remember { mutableStateOf(false) }
    var showFolderMenu by remember { mutableStateOf(false) }
    var showViewMenu by remember { mutableStateOf(false) }
    var showTransferMenu by remember { mutableStateOf(false) }
    var showSelectMoreMenu by remember { mutableStateOf(false) }
    var showCompactOverflowMenu by remember { mutableStateOf(false) }
    var compactSearchExpanded by remember { mutableStateOf(false) }
    var inlineRenamingPath by remember { mutableStateOf<String?>(null) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var actionTargetEntry by remember { mutableStateOf<OmniFileEntry?>(null) }
    var actionTargetBounds by remember { mutableStateOf<Rect?>(null) }
    var showTagPickerPaths by remember { mutableStateOf<List<String>?>(null) }

    // 长按拖放 + 悬停文件夹/前进后退闪烁自动导航（Spring-Loaded Folder & Nav）状态
    var draggingEntry by remember { mutableStateOf<OmniFileEntry?>(null) }
    var suppressItemClickUntilMs by remember { mutableStateOf(0L) }
    var dragPointerRootPos by remember { mutableStateOf(Offset.Zero) }
    var activeDropPage by remember { mutableStateOf<OmniDropPage?>(null) }
    var hoveredDropFolder by remember { mutableStateOf<OmniFileEntry?>(null) }
    var dropFlashBright by remember { mutableStateOf(false) }
    var hoveredNavTarget by remember { mutableStateOf<DragNavTarget?>(null) }
    var navFlashBright by remember { mutableStateOf(false) }
    val sidebarDropTargets = remember { linkedMapOf<String, Pair<OmniFileLocation, LayoutCoordinates>>() }
    var sidebarViewportCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var hoveredSidebarLocation by remember { mutableStateOf<OmniFileLocation?>(null) }
    var sidebarFlashBright by remember { mutableStateOf(false) }

    // 切换目录时清空旧目录的文件夹命中框（保留 draggingEntry 以便跨目录持续拖动不自动放下）
    LaunchedEffect(location.id) {
        selectMode = false
        selectedPaths = emptySet()
        inlineRenamingPath = null
        hoveredDropFolder = null
        dropFlashBright = false
        navFlashBright = false
        sidebarFlashBright = false
    }

    // 切换视图模式时清空旧视图的文件夹命中框，避免残留坐标干扰拖放命中
    LaunchedEffect(config.viewMode) {
        hoveredDropFolder = null
        dropFlashBright = false
    }

    // 悬停在顶部「后退 / 前进」按钮上方：等待 700ms -> 图标闪烁两次 -> 自动后退/前进（保持拖动状态）
    LaunchedEffect(hoveredNavTarget, draggingEntry?.path, location.id) {
        val navTarget = hoveredNavTarget
        val dragging = draggingEntry
        navFlashBright = false
        if (navTarget == null || dragging == null) return@LaunchedEffect
        if (navTarget == DragNavTarget.BACK && !canGoBack) return@LaunchedEffect
        if (navTarget == DragNavTarget.FORWARD && !canGoForward) return@LaunchedEffect
        delay(700L)
        repeat(2) {
            navFlashBright = true
            delay(140L)
            navFlashBright = false
            delay(120L)
        }
        navFlashBright = true
        delay(90L)
        navFlashBright = false
        if (navTarget == DragNavTarget.BACK && canGoBack) {
            controller.goBack()
        } else if (navTarget == DragNavTarget.FORWARD && canGoForward) {
            controller.goForward()
        }
    }

    LaunchedEffect(Unit) {
        com.omniquest.app.OmniContainer.get(context).phoneCast.ensureAutoConnect()
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2400L)
            controller.clearToast()
        }
    }

    LaunchedEffect(transferProgress == null) {
        if (transferProgress == null) {
            showTransferMenu = false
        }
    }

    val visibleEntries = remember(rawEntries, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) rawEntries
        else rawEntries.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.appDisplayName?.contains(q, ignoreCase = true) == true
        }
    }

    val openEntry: (OmniFileEntry) -> Unit = { entry ->
        if (android.os.SystemClock.uptimeMillis() >= suppressItemClickUntilMs &&
            actionTargetEntry == null &&
            draggingEntry == null
        ) {
            if (selectMode) {
                selectedPaths = if (entry.path in selectedPaths) selectedPaths - entry.path else selectedPaths + entry.path
            } else if (entry.isDirectory) {
                controller.openFolder(entry.path, entry.name)
            } else if (entry.isApkPackage) {
                if (entry.path.onPhone()) com.omniquest.app.phonecast.startImport(context,apk=entry.path.remotePath())
                else container.installerX.launchInstallerWithPaths(listOf(entry.path))
            } else if (entry.path.onPhone()) {
                OmniFileInfoWindowActivity.open(context,entry)
            } else if (entry.isImage) {
                OmniImageViewerWindowActivity.open(context, entry)
            } else if (entry.isArchive) {
                actionTargetEntry = entry
            } else {
                OmniFileInfoWindowActivity.open(context, entry)
            }
        }
    }

    val windowHaze = remember { HazeState() }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var sidebarMoreBounds by remember { mutableStateOf<Rect?>(null) }
    var backButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var forwardButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var folderButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var viewButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var transferButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var selectMoreBounds by remember { mutableStateOf<Rect?>(null) }
    var compactMoreBounds by remember { mutableStateOf<Rect?>(null) }

    val createInlineFolder: () -> Unit = {
        controller.createUntitledFolder { created ->
            inlineRenamingPath = created.path
        }
    }

    val topContentPadding = 88.dp
    val dropTopInset = with(LocalDensity.current) { topContentPadding.toPx() }

    fun dropPageAt(position: Offset): OmniDropPage? {
        val page = activeDropPage ?: return null
        val root = rootCoords?.takeIf { it.isAttached } ?: return null
        val viewport = page.viewport?.takeIf { it.isAttached } ?: return null
        if (!isCurrentFileDropPage(page.locationId, controller.location.value.id, controller.pageSnapshot.value.location.id) ||
            page.viewMode != controller.config.value.viewMode
        ) return null
        val bounds = root.localBoundingBoxOf(viewport, clipBounds = true)
        return page.takeIf { bounds.contains(position) && position.y >= bounds.top + dropTopInset }
    }

    fun visibleDropFolders(position: Offset): List<OmniFileEntry> {
        val page = dropPageAt(position) ?: return emptyList()
        val root = rootCoords?.takeIf { it.isAttached } ?: return emptyList()
        return page.folders.values.mapNotNull { (folder, coordinates) ->
            folder.takeIf {
                coordinates.isAttached &&
                    root.localBoundingBoxOf(coordinates, clipBounds = true).contains(position)
            }
        }
    }

    fun dropFolderAt(position: Offset, source: OmniFileEntry): OmniFileEntry? =
        visibleDropFolders(position).singleOrNull()?.takeIf { canMoveIntoFileFolder(source.path, it.path) }

    fun sidebarDropLocationAt(position: Offset): OmniFileLocation? {
        val root = rootCoords?.takeIf { it.isAttached } ?: return null
        val viewport = sidebarViewportCoords?.takeIf { it.isAttached } ?: return null
        if (!root.localBoundingBoxOf(viewport, clipBounds = true).contains(position)) return null
        return sidebarDropTargets.values.firstOrNull { (loc, coords) ->
            coords.isAttached &&
                (loc is OmniFileLocation.Trash || controller.directoryPathForLocation(loc) != null) &&
                root.localBoundingBoxOf(coords, clipBounds = true).contains(position)
        }?.first
    }

    val updateDragHover: (Offset) -> Unit = { rootPos ->
        dragPointerRootPos = rootPos
        val dragging = draggingEntry
        if (dragging == null) {
            hoveredNavTarget = null
            hoveredDropFolder = null
            hoveredSidebarLocation = null
        } else {
            val sidebarTarget = sidebarDropLocationAt(rootPos)
            if (sidebarTarget != null) {
                hoveredSidebarLocation = sidebarTarget
                hoveredNavTarget = null
                hoveredDropFolder = null
            } else if (backButtonBounds?.contains(rootPos) == true && canGoBack) {
                hoveredSidebarLocation = null
                hoveredNavTarget = DragNavTarget.BACK
                hoveredDropFolder = null
            } else if (forwardButtonBounds?.contains(rootPos) == true && canGoForward) {
                hoveredSidebarLocation = null
                hoveredNavTarget = DragNavTarget.FORWARD
                hoveredDropFolder = null
            } else {
                hoveredSidebarLocation = null
                hoveredNavTarget = null
                hoveredDropFolder = dropFolderAt(rootPos, dragging)
            }
        }
    }

    val finishDrag: (Offset?) -> Unit = { releasePosition ->
        if (releasePosition != null) updateDragHover(releasePosition)
        val dragging = draggingEntry
        val targetFolder = hoveredDropFolder
        val sidebarTarget = hoveredSidebarLocation
        val navTarget = hoveredNavTarget
        if (dragging != null && releasePosition != null) {
            if (sidebarTarget != null) {
                if (sidebarTarget is OmniFileLocation.Trash) {
                    controller.moveToTrash(listOf(dragging.path))
                } else {
                    val targetDirPath = controller.directoryPathForLocation(sidebarTarget)
                    if (targetDirPath != null && canMoveIntoFileFolder(dragging.path, targetDirPath)) {
                        if (isCrossDeviceFileTransfer(dragging.path, targetDirPath)) {
                            controller.copyEntriesToDirectory(listOf(dragging.path), targetDirPath)
                        } else {
                            controller.moveEntriesToDirectory(listOf(dragging.path), targetDirPath)
                        }
                    }
                }
            } else if (dropPageAt(releasePosition) != null) {
                if (targetFolder != null && targetFolder.path != dragging.path) {
                    if (isCrossDeviceFileTransfer(dragging.path, targetFolder.path)) {
                        controller.copyEntriesToDirectory(listOf(dragging.path), targetFolder.path)
                    } else {
                        controller.moveEntriesToDirectory(listOf(dragging.path), targetFolder.path)
                    }
                } else if (navTarget == null && visibleDropFolders(releasePosition).isEmpty()) {
                    val curDir = controller.currentDirectoryPath()
                    if (curDir != null && File(dragging.path).parent != curDir && controller.location.value !is OmniFileLocation.Trash) {
                        if (isCrossDeviceFileTransfer(dragging.path, curDir)) {
                            controller.copyEntriesToDirectory(listOf(dragging.path), curDir)
                        } else {
                            controller.moveEntriesToDirectory(listOf(dragging.path), curDir)
                        }
                    }
                }
            }
        }
        draggingEntry = null
        suppressItemClickUntilMs = android.os.SystemClock.uptimeMillis() + 400L
        hoveredDropFolder = null
        dropFlashBright = false
        hoveredSidebarLocation = null
        sidebarFlashBright = false
        hoveredNavTarget = null
        navFlashBright = false
    }

    // 悬停在左侧边栏目标（我的 Quest / 手机设备 / 下载等）上方：等待 750ms -> 闪烁两次 -> 自动进入（保持拖动状态）
    LaunchedEffect(hoveredSidebarLocation?.id, draggingEntry?.path, location.id) {
        val target = hoveredSidebarLocation
        val dragging = draggingEntry
        sidebarFlashBright = false
        if (target == null || dragging == null || target.id == location.id || target is OmniFileLocation.Trash) return@LaunchedEffect
        delay(750L)
        repeat(2) {
            sidebarFlashBright = true
            delay(140L)
            sidebarFlashBright = false
            delay(120L)
        }
        sidebarFlashBright = true
        delay(90L)
        sidebarFlashBright = false
        if (sidebarDropLocationAt(dragPointerRootPos)?.id == target.id) {
            controller.navigateTo(target)
        }
    }

    // 悬停在目标文件夹上方：等待 750ms -> 仅图标闪烁两次 -> 自动进入该文件夹（保持拖动状态不放下）
    LaunchedEffect(hoveredDropFolder?.path, draggingEntry?.path, location.id, config.viewMode) {
        val target = hoveredDropFolder
        val dragging = draggingEntry
        dropFlashBright = false
        if (target == null || dragging == null || target.path == dragging.path) return@LaunchedEffect
        delay(750L)
        repeat(2) {
            dropFlashBright = true
            delay(140L)
            dropFlashBright = false
            delay(120L)
        }
        dropFlashBright = true
        delay(90L)
        dropFlashBright = false
        if (dropFolderAt(dragPointerRootPos, dragging)?.path == target.path) {
            controller.openFolder(target.path, target.name)
        }
    }

    val currentDragHover by rememberUpdatedState(updateDragHover)
    val currentFinishDrag by rememberUpdatedState(finishDrag)
    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { rootCoords = it }
            .pointerInput(Unit) {
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (draggingEntry != null) {
                                val change = event.changes.singleOrNull()
                                when {
                                    change == null -> currentFinishDrag(null)
                                    change.pressed -> currentDragHover(change.position)
                                    event.type == PointerEventType.Release && !change.isConsumed &&
                                        change.changedToUpIgnoreConsumed() -> currentFinishDrag(change.position)
                                    else -> currentFinishDrag(null)
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                } finally {
                    if (draggingEntry != null) currentFinishDrag(null)
                }
            }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(windowHaze)
        ) {
            // ================= 左侧边栏（visionOS Files Sidebar）=================
            OmniFilesSidebar(
                config = config,
                currentLocation = location,
                externalStorages = externalStorages,
                device = device,
                showMoreMenu = showSidebarMenu,
                hoveredDropLocationId = hoveredSidebarLocation?.id,
                dropFlashBright = sidebarFlashBright,
                onViewportPositioned = { sidebarViewportCoords = it },
                onDropTargetPositioned = { loc, coords ->
                    if (coords == null) sidebarDropTargets.remove(loc.id)
                    else sidebarDropTargets[loc.id] = loc to coords
                },
                onToggleMoreMenu = { showSidebarMenu = it },
                onMoreButtonPositioned = { coords ->
                    rootCoords?.let { root ->
                        if (root.isAttached && coords.isAttached) {
                            sidebarMoreBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                        }
                    }
                },
                onSelectLocation = { controller.navigateTo(it) },
                onToggleSection = { section ->
                    controller.updateConfig { cfg ->
                        when (section) {
                            "fav" -> cfg.copy(favoritesExpanded = !cfg.favoritesExpanded)
                            "devices" -> cfg.copy(devicesExpanded = !cfg.devicesExpanded)
                            "loc" -> cfg.copy(locationsExpanded = !cfg.locationsExpanded)
                            else -> cfg.copy(tagsExpanded = !cfg.tagsExpanded)
                        }
                    }
                }
            )

            // 细分隔线
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(Color.White.copy(alpha = 0.08f))
            )

            // ================= 右侧主内容区（顶部 Haze 渐进式模糊，Offscreen + DstOut 消除底层清晰重影）=================
            val contentHaze = remember { HazeState() }
            val topBlurHeight = 84.dp

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // 仅在窗口真正很窄时才折叠为「… + 🔍」，避免点击「选择」时触发模式切换导致顶栏整行重建
                val isCompactToolbar = maxWidth < 520.dp
                Column(modifier = Modifier.fillMaxSize()) {
                    // 内容视图区 + 顶部渐进模糊在同一 Offscreen 合成层内：
                    // 1) hazeSource 绘制并采集完整清晰内容
                    // 2) DstOut 擦除顶部 0..topBlurHeight 的未模糊清晰像素（透明窗口下避免模糊与清晰重影叠加）
                    // 3) hazeEffect (AGSL RuntimeShader) 用 24dp -> 0dp 连续渐进模糊像素无缝替换该区域
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    ) {
                        // 整页微幅缩放 + 光学模糊 + 淡入淡出过渡（380ms，基于原子 pageSnapshot 确保每次稳定触发）
                        // 进入文件夹（dir >= 0）：整体缩小（旧页 1.0 -> 0.94，新页 1.06 -> 1.0）
                        // 返回上一级（dir < 0）：整体放大（旧页 1.0 -> 1.06，新页 0.94 -> 1.0）
                        AnimatedContent(
                            targetState = pageSnapshot,
                            contentKey = { it.location.id },
                            transitionSpec = {
                                fadeIn(animationSpec = tween(380, easing = FastOutSlowInEasing)) togetherWith
                                    fadeOut(animationSpec = tween(340, easing = FastOutSlowInEasing))
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .hazeSource(contentHaze),
                            label = "FolderZoomBlurTransition"
                        ) { snap ->
                            val dropPage = remember(snap.location.id, config.viewMode) {
                                OmniDropPage(snap.location.id, config.viewMode)
                            }
                            val canAcceptDrops = isCurrentFileDropPage(snap.location.id, location.id, pageSnapshot.location.id) &&
                                snap.location !is OmniFileLocation.Trash &&
                                transition.currentState == EnterExitState.Visible &&
                                transition.targetState == EnterExitState.Visible
                            SideEffect {
                                if (canAcceptDrops) activeDropPage = dropPage
                                else if (activeDropPage === dropPage) activeDropPage = null
                            }
                            DisposableEffect(dropPage) {
                                onDispose { if (activeDropPage === dropPage) activeDropPage = null }
                            }
                            val updateFolderCoordinates = remember(dropPage) {
                                { entry: OmniFileEntry, coordinates: LayoutCoordinates? ->
                                    if (coordinates == null) dropPage.folders.remove(entry.path)
                                    else dropPage.folders[entry.path] = entry to coordinates
                                    Unit
                                }
                            }
                            val dir = pageSnapshot.direction
                            val transScale by transition.animateFloat(
                                transitionSpec = { tween(380, easing = FastOutSlowInEasing) },
                                label = "FolderScale"
                            ) { state ->
                                when (state) {
                                    EnterExitState.PreEnter -> if (dir >= 0) 1.06f else 0.94f
                                    EnterExitState.Visible -> 1f
                                    EnterExitState.PostExit -> if (dir >= 0) 0.94f else 1.06f
                                }
                            }
                            val transBlurPx by transition.animateFloat(
                                transitionSpec = { tween(360, easing = FastOutSlowInEasing) },
                                label = "FolderBlur"
                            ) { state ->
                                when (state) {
                                    EnterExitState.Visible -> 0f
                                    else -> 14f
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { dropPage.viewport = it }
                                    .graphicsLayer {
                                        scaleX = transScale
                                        scaleY = transScale
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && transBlurPx > 0.3f) {
                                            renderEffect = android.graphics.RenderEffect
                                                .createBlurEffect(transBlurPx, transBlurPx, android.graphics.Shader.TileMode.CLAMP)
                                                .asComposeRenderEffect()
                                        }
                                    }
                            ) {
                                val shownEntries = remember(snap.entries, searchQuery) {
                                    val q = searchQuery.trim()
                                    if (q.isEmpty()) snap.entries
                                    else snap.entries.filter {
                                        it.name.contains(q, ignoreCase = true) ||
                                            it.appDisplayName?.contains(q, ignoreCase = true) == true
                                    }
                                }
                                when {
                                    loading && shownEntries.isEmpty() -> {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Text("正在读取目录…", color = VisionTokens.TextSecondary, fontSize = 14.sp)
                                        }
                                    }

                                    shownEntries.isEmpty() -> {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                VisionFolderIcon(size = 56.dp, isDownloads = snap.location is OmniFileLocation.Downloads)
                                                Text(
                                                    text = if (searchQuery.isNotBlank()) "未找到匹配「$searchQuery」的项目"
                                                    else if (snap.location is OmniFileLocation.Trash) "最近删除为空"
                                                    else "此文件夹为空",
                                                    color = VisionTokens.TextSecondary,
                                                    fontSize = 14.sp
                                                )
                                            }
                                        }
                                    }

                                    config.viewMode == OmniFileViewMode.ICONS -> {
                                        OmniFilesIconGrid(
                                            entries = shownEntries,
                                            selectMode = selectMode,
                                            selectedPaths = selectedPaths,
                                            liftedPath = actionTargetEntry?.path,
                                            draggingPath = draggingEntry?.path,
                                            hoveredDropFolderPath = hoveredDropFolder?.path,
                                            dropFlashBright = dropFlashBright,
                                            inlineRenamingPath = inlineRenamingPath,
                                            topPadding = topContentPadding,
                                            rootCoords = rootCoords,
                                            onFolderBoundsUpdated = updateFolderCoordinates,
                                            onClickEntry = openEntry,
                                            onCommitInlineRename = { entry, newName ->
                                                inlineRenamingPath = null
                                                controller.renameEntry(entry, newName)
                                            },
                                            onCancelInlineRename = { inlineRenamingPath = null },
                                            onLongPressStart = { entry, bounds ->
                                                actionTargetBounds = bounds
                                                actionTargetEntry = entry
                                            },
                                            onDragStarted = start@{ entry, rootPos ->
                                                if (dropPageAt(rootPos) !== dropPage) return@start
                                                actionTargetEntry = null
                                                inlineRenamingPath = null
                                                draggingEntry = entry
                                                updateDragHover(rootPos)
                                            },
                                            onDragMoved = { rootPos ->
                                                updateDragHover(rootPos)
                                            }
                                        )
                                    }

                                    config.viewMode == OmniFileViewMode.LIST -> {
                                        OmniFilesListView(
                                            entries = shownEntries,
                                            selectMode = selectMode,
                                            selectedPaths = selectedPaths,
                                            liftedPath = actionTargetEntry?.path,
                                            draggingPath = draggingEntry?.path,
                                            hoveredDropFolderPath = hoveredDropFolder?.path,
                                            dropFlashBright = dropFlashBright,
                                            inlineRenamingPath = inlineRenamingPath,
                                            topPadding = topContentPadding,
                                            rootCoords = rootCoords,
                                            onFolderBoundsUpdated = updateFolderCoordinates,
                                            onClickEntry = openEntry,
                                            onCommitInlineRename = { entry, newName ->
                                                inlineRenamingPath = null
                                                controller.renameEntry(entry, newName)
                                            },
                                            onCancelInlineRename = { inlineRenamingPath = null },
                                            onLongPressStart = { entry, bounds ->
                                                actionTargetBounds = bounds
                                                actionTargetEntry = entry
                                            },
                                            onDragStarted = start@{ entry, rootPos ->
                                                if (dropPageAt(rootPos) !== dropPage) return@start
                                                actionTargetEntry = null
                                                inlineRenamingPath = null
                                                draggingEntry = entry
                                                updateDragHover(rootPos)
                                            },
                                            onDragMoved = { rootPos ->
                                                updateDragHover(rootPos)
                                            }
                                        )
                                    }

                                    else -> {
                                        OmniFilesColumnsView(
                                            rootEntries = shownEntries,
                                            controller = controller,
                                            liftedPath = actionTargetEntry?.path,
                                            draggingPath = draggingEntry?.path,
                                            hoveredDropFolderPath = hoveredDropFolder?.path,
                                            dropFlashBright = dropFlashBright,
                                            inlineRenamingPath = inlineRenamingPath,
                                            topPadding = topContentPadding,
                                            rootCoords = rootCoords,
                                            onFolderBoundsUpdated = updateFolderCoordinates,
                                            onOpenFile = openEntry,
                                            onCommitInlineRename = { entry, newName ->
                                                inlineRenamingPath = null
                                                controller.renameEntry(entry, newName)
                                            },
                                            onCancelInlineRename = { inlineRenamingPath = null },
                                            onMoreActions = { entry, bounds ->
                                                actionTargetBounds = bounds
                                                actionTargetEntry = entry
                                            },
                                            onDragStarted = start@{ entry, rootPos ->
                                                if (dropPageAt(rootPos) !== dropPage) return@start
                                                actionTargetEntry = null
                                                inlineRenamingPath = null
                                                draggingEntry = entry
                                                updateDragHover(rootPos)
                                            },
                                            onDragMoved = { rootPos ->
                                                updateDragHover(rootPos)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // 擦除顶部区域未模糊的清晰层，防止透明背景窗口下清晰图标穿透模糊层
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(topBlurHeight)
                                .drawBehind {
                                    drawRect(
                                        color = Color.Black,
                                        blendMode = BlendMode.DstOut
                                    )
                                }
                        )

                        // 顶部真渐进式模糊层（blurRadius 从顶部 14dp 平滑过渡到底部 0dp）
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(topBlurHeight)
                                .hazeEffect(
                                    state = contentHaze,
                                    style = HazeStyle(
                                        backgroundColor = Color.Transparent,
                                        tint = HazeTint(Color.Transparent),
                                        blurRadius = 14.dp,
                                        noiseFactor = 0f
                                    )
                                ) {
                                    progressive = HazeProgressive.verticalGradient(
                                        startIntensity = 1f,
                                        endIntensity = 0f
                                    )
                                }
                        )
                    }

                    // 底部状态栏 / 多选操作栏 / 粘贴栏
                    OmniFilesBottomBar(
                        itemCount = visibleEntries.size,
                        isTrash = location is OmniFileLocation.Trash,
                        selectMode = selectMode,
                        selectedPaths = selectedPaths,
                        clipboard = clipboard,
                        canPasteHere = controller.currentDirectoryPath() != null && location !is OmniFileLocation.Trash,
                        onCopySelected = {
                            controller.setClipboard(selectedPaths.toList(), isMove = false)
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onMoveSelected = {
                            controller.setClipboard(selectedPaths.toList(), isMove = true)
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onTagSelected = { showTagPickerPaths = selectedPaths.toList() },
                        onZipSelected = {
                            controller.compressToZip(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onDeleteSelected = {
                            if (location is OmniFileLocation.Trash) controller.deletePermanently(selectedPaths.toList())
                            else controller.moveToTrash(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onRestoreSelected = {
                            controller.restoreFromTrash(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onPasteHere = { controller.pasteClipboardHere() },
                        onCancelClipboard = { controller.clearClipboard() }
                    )
                }

                // 顶栏与权限条覆盖于渐进模糊层之上
                Column(modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                    OmniFilesTopBar(
                        location = location,
                        currentDirPath = controller.currentDirectoryPath(),
                        contentHaze = contentHaze,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward,
                        hoveredNavTarget = hoveredNavTarget,
                        navFlashBright = navFlashBright,
                        transferProgress = transferProgress,
                        undoMoveCount = undoMoveCount,
                        canUndoMove = transferProgress == null && draggingEntry == null,
                        onUndoMove = controller::undoLastMove,
                        showTransferMenu = showTransferMenu,
                        selectMode = selectMode,
                        isCompactToolbar = isCompactToolbar,
                        compactSearchExpanded = compactSearchExpanded,
                        selectedCount = selectedPaths.size,
                        allSelected = visibleEntries.isNotEmpty() && selectedPaths.size == visibleEntries.size,
                        searchQuery = searchQuery,
                        config = config,
                        showFolderMenu = showFolderMenu,
                        showViewMenu = showViewMenu,
                        showSelectMoreMenu = showSelectMoreMenu,
                        showCompactOverflowMenu = showCompactOverflowMenu,
                        onBack = { controller.goBack() },
                        onForward = { controller.goForward() },
                        onToggleTransferMenu = { showTransferMenu = it },
                        onTransferButtonPositioned = { coords ->
                            rootCoords?.let { root ->
                                if (root.isAttached && coords.isAttached) {
                                    transferButtonBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            }
                        },
                        onBackButtonPositioned = { coords ->
                            rootCoords?.let { root ->
                                if (root.isAttached && coords.isAttached) {
                                    backButtonBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            }
                        },
                        onForwardButtonPositioned = { coords ->
                            rootCoords?.let { root ->
                                if (root.isAttached && coords.isAttached) {
                                    forwardButtonBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            }
                        },
                        onToggleFolderMenu = { showFolderMenu = it },
                        onToggleViewMenu = { showViewMenu = it },
                        onToggleSelectMoreMenu = { showSelectMoreMenu = it },
                        onToggleCompactOverflowMenu = { showCompactOverflowMenu = it },
                        onToggleCompactSearch = { compactSearchExpanded = it },
                        onFolderButtonPositioned = { coords ->
                            rootCoords?.let { root ->
                                if (root.isAttached && coords.isAttached) {
                                    folderButtonBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            }
                        },
                        onViewButtonPositioned = { coords ->
                            rootCoords?.let { root ->
                                if (root.isAttached && coords.isAttached) {
                                    viewButtonBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            }
                        },
                        onSelectMoreButtonPositioned = { coords ->
                            rootCoords?.let { root ->
                                if (root.isAttached && coords.isAttached) {
                                    selectMoreBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            }
                        },
                        onCompactMoreButtonPositioned = { coords ->
                            rootCoords?.let { root ->
                                if (root.isAttached && coords.isAttached) {
                                    compactMoreBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                                }
                            }
                        },
                        onToggleSelectMode = {
                            selectMode = !selectMode
                            showSelectMoreMenu = false
                            showCompactOverflowMenu = false
                            if (!selectMode) selectedPaths = emptySet()
                        },
                        onToggleSelectAll = {
                            selectedPaths = if (visibleEntries.isNotEmpty() && selectedPaths.size == visibleEntries.size) {
                                emptySet()
                            } else {
                                visibleEntries.map { it.path }.toSet()
                            }
                        },
                        onShareSelected = {
                            val paths = selectedPaths.joinToString("\n")
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("OmniFiles", paths))
                            controller.showToast("已复制 ${selectedPaths.size} 项路径")
                        },
                        onDuplicateSelected = {
                            controller.duplicatePaths(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onMoveSelected = {
                            controller.setClipboard(selectedPaths.toList(), isMove = true)
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onDeleteSelected = {
                            if (location is OmniFileLocation.Trash) controller.deletePermanently(selectedPaths.toList())
                            else controller.moveToTrash(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                        },
                        onNewFolder = createInlineFolder,
                        onSearchChange = { searchQuery = it }
                    )

                    if (!controller.hasAllFilesAccess()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x55FF9F0A))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "尚未授予「所有文件访问权限」，部分目录可能无法读取",
                                color = VisionTokens.TextPrimary,
                                fontSize = 13.sp
                            )
                            QuestButton(
                                label = "前往授权",
                                size = QuestButtonSize.Small,
                                buttonShape = QuestButtonShape.Pill,
                                onClick = { openAllFilesPermission(context) }
                            )
                        }
                    } else if (controller.isCurrentLocationRestricted() && !shizukuStatus.connected) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x44323846))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "访问 Android/data 与 obb 完整目录需要开启内置 Shizuku",
                                color = VisionTokens.TextPrimary,
                                fontSize = 13.sp
                            )
                            QuestButton(
                                label = "打开 Shizuku",
                                size = QuestButtonSize.Small,
                                buttonShape = QuestButtonShape.Pill,
                                onClick = { openToolWindow(context, "shizuku") }
                            )
                        }
                    }
                }
            }
        }

        // ================= 同窗口实时 Haze 模糊 + 对称弹性动画菜单浮层 =================

        // 1) 侧边栏「…」菜单（复刻视频中的弹出与收回弹性动画 + 实时 Haze 模糊）
        OmniAnchoredVisionMenu(
            expanded = showSidebarMenu,
            anchorBounds = sidebarMoreBounds,
            hazeState = windowHaze,
            onDismissRequest = { showSidebarMenu = false },
            width = 236.dp,
            horizontalAlignFraction = 0.42f
        ) {
            OmniVisionMenuRow(
                label = "刷新当前目录",
                leadingIcon = Icons.Rounded.Refresh,
                onClick = {
                    showSidebarMenu = false
                    controller.refreshExternalAndStorage()
                    controller.loadCurrentLocation()
                    controller.showToast("已刷新目录")
                }
            )
            OmniVisionMenuRow(
                label = "存储空间概览",
                leadingIcon = Icons.Rounded.Storage,
                onClick = {
                    showSidebarMenu = false
                    showStorageDialog = true
                }
            )
            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = "清空最近删除",
                leadingIcon = Icons.Rounded.DeleteOutline,
                destructive = true,
                onClick = {
                    showSidebarMenu = false
                    controller.emptyTrash()
                }
            )
            OmniVisionMenuRow(
                label = "管理所有文件权限",
                leadingIcon = Icons.Rounded.Visibility,
                onClick = {
                    showSidebarMenu = false
                    openAllFilesPermission(context)
                }
            )
        }

        // 2) 顶栏文件夹路径下拉菜单
        val currentDirPath = controller.currentDirectoryPath()
        val breadcrumbParents = controller.breadcrumbParents()
        OmniAnchoredVisionMenu(
            expanded = showFolderMenu && currentDirPath != null,
            anchorBounds = folderButtonBounds,
            hazeState = windowHaze,
            onDismissRequest = { showFolderMenu = false },
            width = 272.dp,
            horizontalAlignFraction = 0.25f
        ) {
            val dirPath = currentDirPath ?: return@OmniAnchoredVisionMenu
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VisionFolderIcon(size = 30.dp, isDownloads = location is OmniFileLocation.Downloads)
                Column(Modifier.weight(1f)) {
                    Text(location.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("文件夹 · ${visibleEntries.size} 项", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                }
                QuestSymbolButton(
                    onClick = {
                        showFolderMenu = false
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("OmniFiles", dirPath))
                        controller.showToast("已复制路径：$dirPath")
                    },
                    size = QuestSymbolButtonSize.Mini,
                    contentDescription = "复制路径"
                ) { tint ->
                    Icon(Icons.Rounded.IosShare, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                }
            }

            if (breadcrumbParents.isNotEmpty()) {
                OmniVisionMenuDivider()
                breadcrumbParents.forEach { (pPath, pLabel) ->
                    OmniVisionMenuRow(
                        label = pLabel,
                        leadingIcon = Icons.Rounded.Devices,
                        onClick = {
                            showFolderMenu = false
                            controller.openFolder(pPath, pLabel)
                        }
                    )
                }
            }

            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = "新建文件夹",
                leadingIcon = Icons.Rounded.CreateNewFolder,
                onClick = {
                    showFolderMenu = false
                    createInlineFolder()
                }
            )
            val isFav = config.customFavorites.any { it.path == dirPath }
            OmniVisionMenuRow(
                label = if (isFav) "从个人收藏移除" else "添加到个人收藏",
                leadingIcon = Icons.Rounded.Star,
                onClick = {
                    showFolderMenu = false
                    controller.toggleFavoriteFolder(dirPath, location.title)
                }
            )
            OmniVisionMenuRow(
                label = "复制目录路径",
                leadingIcon = Icons.Rounded.ContentCopy,
                onClick = {
                    showFolderMenu = false
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("OmniFiles", dirPath))
                    controller.showToast("已复制路径：$dirPath")
                }
            )
        }

        // 3) 顶栏视图与排序玻璃浮层
        OmniAnchoredVisionMenu(
            expanded = showViewMenu,
            anchorBounds = viewButtonBounds,
            hazeState = windowHaze,
            onDismissRequest = { showViewMenu = false },
            width = 236.dp,
            horizontalAlignFraction = 0.56f
        ) {
            OmniFileViewMode.entries.forEach { mode ->
                val mIcon = when (mode) {
                    OmniFileViewMode.ICONS -> Icons.Rounded.GridView
                    OmniFileViewMode.LIST -> Icons.AutoMirrored.Rounded.FormatListBulleted
                    OmniFileViewMode.COLUMNS -> Icons.Rounded.ViewColumn
                }
                OmniVisionMenuRow(
                    label = mode.label,
                    leadingIcon = mIcon,
                    checkmarkSlot = true,
                    checked = config.viewMode == mode,
                    onClick = {
                        controller.updateConfig { it.copy(viewMode = mode) }
                        showViewMenu = false
                    }
                )
            }
            OmniVisionMenuDivider()
            OmniFileSortBy.entries.forEach { sort ->
                val selected = config.sortBy == sort
                OmniVisionMenuRow(
                    label = sort.label,
                    leadingIcon = if (selected) {
                        if (config.sortAscending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward
                    } else null,
                    reserveLeadingIconSpace = true,
                    checkmarkSlot = true,
                    checked = selected,
                    onClick = {
                        controller.updateConfig { cfg ->
                            if (cfg.sortBy == sort) cfg.copy(sortAscending = !cfg.sortAscending)
                            else cfg.copy(sortBy = sort, sortAscending = true)
                        }
                        showViewMenu = false
                    }
                )
            }
            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = "显示隐藏文件",
                checkmarkSlot = true,
                checked = config.showHidden,
                onClick = {
                    controller.setShowHidden(!config.showHidden)
                    showViewMenu = false
                }
            )
        }

        // 4) 多选模式顶栏「…」更多菜单（复刻图 2：Compress / New Folder with Item / Copy / Tags）
        var selectMenuTagsMode by remember(showSelectMoreMenu) { mutableStateOf(false) }
        OmniAnchoredVisionMenu(
            expanded = selectMode && showSelectMoreMenu && selectedPaths.isNotEmpty(),
            anchorBounds = selectMoreBounds,
            hazeState = windowHaze,
            onDismissRequest = {
                selectMenuTagsMode = false
                showSelectMoreMenu = false
            },
            width = 252.dp,
            horizontalAlignFraction = 0.65f,
            animateContentSize = false
        ) {
            OmniMenuDepthSubpage(
                inSubpage = selectMenuTagsMode,
                subpageContent = {
                    val selList = selectedPaths.toList()
                    val activeSelTags = OmniFileTag.entries
                        .filter { tag -> selList.isNotEmpty() && selList.all { tag.name in config.fileTags[it].orEmpty() } }
                        .map { it.name }
                        .toSet()
                    OmniVisionTagSubmenuContent(
                        activeTagNames = activeSelTags,
                        onToggleTag = { tag -> controller.toggleTag(selList, tag) },
                        onBack = { selectMenuTagsMode = false }
                    )
                },
                mainContent = {
                    if (location !is OmniFileLocation.Trash) {
                        OmniVisionMenuRow(
                            label = "压缩",
                            leadingIcon = Icons.Rounded.FolderZip,
                            onClick = {
                                showSelectMoreMenu = false
                                controller.compressToZip(selectedPaths.toList())
                                selectMode = false
                                selectedPaths = emptySet()
                            }
                        )
                        OmniVisionMenuRow(
                            label = if (selectedPaths.size <= 1) "用所选项目新建文件夹" else "用所选 ${selectedPaths.size} 项新建文件夹",
                            leadingIcon = Icons.Rounded.CreateNewFolder,
                            onClick = {
                                showSelectMoreMenu = false
                                controller.newFolderWithItems(selectedPaths.toList())
                                selectMode = false
                                selectedPaths = emptySet()
                            }
                        )
                        OmniVisionMenuRow(
                            label = "复制",
                            leadingIcon = Icons.Rounded.ContentCopy,
                            onClick = {
                                showSelectMoreMenu = false
                                controller.setClipboard(selectedPaths.toList(), isMove = false)
                                selectMode = false
                                selectedPaths = emptySet()
                            }
                        )
                        OmniVisionMenuDivider()
                        OmniVisionMenuRow(
                            label = "标签",
                            leadingIcon = Icons.AutoMirrored.Rounded.Label,
                            showChevron = true,
                            onClick = { selectMenuTagsMode = true }
                        )
                    } else {
                        OmniVisionMenuRow(
                            label = "放回原处",
                            leadingIcon = Icons.Rounded.Restore,
                            onClick = {
                                showSelectMoreMenu = false
                                controller.restoreFromTrash(selectedPaths.toList())
                                selectMode = false
                                selectedPaths = emptySet()
                            }
                        )
                        OmniVisionMenuDivider()
                        OmniVisionMenuRow(
                            label = "彻底删除",
                            leadingIcon = Icons.Rounded.DeleteOutline,
                            destructive = true,
                            onClick = {
                                showSelectMoreMenu = false
                                controller.deletePermanently(selectedPaths.toList())
                                selectMode = false
                                selectedPaths = emptySet()
                            }
                        )
                    }
                }
            )
        }

        // 5) 窄窗口溢出「…」菜单（普通模式汇总选择/新建/视图排序；多选模式复刻图 1 全量操作列表）
        var compactMenuTagsMode by remember(showCompactOverflowMenu) { mutableStateOf(false) }
        OmniAnchoredVisionMenu(
            expanded = showCompactOverflowMenu,
            anchorBounds = compactMoreBounds,
            hazeState = windowHaze,
            onDismissRequest = {
                compactMenuTagsMode = false
                showCompactOverflowMenu = false
            },
            width = 258.dp,
            horizontalAlignFraction = 0.72f,
            animateContentSize = false
        ) {
            OmniMenuDepthSubpage(
                inSubpage = compactMenuTagsMode,
                subpageContent = {
                    val selList = selectedPaths.toList()
                    val activeSelTags = OmniFileTag.entries
                        .filter { tag -> selList.isNotEmpty() && selList.all { tag.name in config.fileTags[it].orEmpty() } }
                        .map { it.name }
                        .toSet()
                    OmniVisionTagSubmenuContent(
                        activeTagNames = activeSelTags,
                        onToggleTag = { tag -> controller.toggleTag(selList, tag) },
                        onBack = { compactMenuTagsMode = false }
                    )
                },
                mainContent = {
                    if (selectMode) {
                val hasSel = selectedPaths.isNotEmpty()
                val allSel = visibleEntries.isNotEmpty() && selectedPaths.size == visibleEntries.size
                val notTrash = location !is OmniFileLocation.Trash
                OmniVisionMenuRow(
                    label = if (allSel) "取消全选" else "全选",
                    reserveLeadingIconSpace = true,
                    onClick = {
                        selectedPaths = if (allSel) emptySet() else visibleEntries.map { it.path }.toSet()
                        showCompactOverflowMenu = false
                    }
                )
                OmniVisionMenuRow(
                    label = "分享",
                    leadingIcon = Icons.Rounded.IosShare,
                    enabled = hasSel,
                    onClick = {
                        val paths = selectedPaths.joinToString("\n")
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("OmniFiles", paths))
                        controller.showToast("已复制 ${selectedPaths.size} 项路径")
                        showCompactOverflowMenu = false
                    }
                )
                if (notTrash) {
                    OmniVisionMenuRow(
                        label = "制作副本",
                        leadingIcon = Icons.Rounded.FileCopy,
                        enabled = hasSel,
                        onClick = {
                            controller.duplicatePaths(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                            showCompactOverflowMenu = false
                        }
                    )
                    OmniVisionMenuRow(
                        label = "移动",
                        leadingIcon = Icons.AutoMirrored.Rounded.DriveFileMove,
                        enabled = hasSel,
                        onClick = {
                            controller.setClipboard(selectedPaths.toList(), isMove = true)
                            selectMode = false
                            selectedPaths = emptySet()
                            showCompactOverflowMenu = false
                        }
                    )
                }
                OmniVisionMenuRow(
                    label = if (notTrash) "删除" else "彻底删除",
                    leadingIcon = Icons.Rounded.DeleteOutline,
                    enabled = hasSel,
                    destructive = !notTrash,
                    onClick = {
                        if (notTrash) controller.moveToTrash(selectedPaths.toList())
                        else controller.deletePermanently(selectedPaths.toList())
                        selectMode = false
                        selectedPaths = emptySet()
                        showCompactOverflowMenu = false
                    }
                )
                OmniVisionMenuDivider()
                if (notTrash) {
                    OmniVisionMenuRow(
                        label = "压缩",
                        leadingIcon = Icons.Rounded.FolderZip,
                        enabled = hasSel,
                        onClick = {
                            controller.compressToZip(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                            showCompactOverflowMenu = false
                        }
                    )
                    OmniVisionMenuRow(
                        label = if (selectedPaths.size <= 1) "用所选项目新建文件夹" else "用所选 ${selectedPaths.size} 项新建文件夹",
                        leadingIcon = Icons.Rounded.CreateNewFolder,
                        enabled = hasSel,
                        onClick = {
                            controller.newFolderWithItems(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                            showCompactOverflowMenu = false
                        }
                    )
                    OmniVisionMenuRow(
                        label = if (selectedPaths.size <= 1) "复制" else "复制 ${selectedPaths.size} 项",
                        leadingIcon = Icons.Rounded.ContentCopy,
                        enabled = hasSel,
                        onClick = {
                            controller.setClipboard(selectedPaths.toList(), isMove = false)
                            selectMode = false
                            selectedPaths = emptySet()
                            showCompactOverflowMenu = false
                        }
                    )
                    OmniVisionMenuDivider()
                    OmniVisionMenuRow(
                        label = "标签",
                        leadingIcon = Icons.AutoMirrored.Rounded.Label,
                        showChevron = true,
                        enabled = hasSel,
                        onClick = { compactMenuTagsMode = true }
                    )
                } else {
                    OmniVisionMenuRow(
                        label = "放回原处",
                        leadingIcon = Icons.Rounded.Restore,
                        enabled = hasSel,
                        onClick = {
                            controller.restoreFromTrash(selectedPaths.toList())
                            selectMode = false
                            selectedPaths = emptySet()
                            showCompactOverflowMenu = false
                        }
                    )
                }
                OmniVisionMenuDivider()
                OmniVisionMenuRow(
                    label = "完成",
                    reserveLeadingIconSpace = true,
                    onClick = {
                        selectMode = false
                        selectedPaths = emptySet()
                        showCompactOverflowMenu = false
                    }
                )
            } else {
                OmniVisionMenuRow(
                    label = "选择",
                    leadingIcon = Icons.Rounded.CheckCircleOutline,
                    onClick = {
                        showCompactOverflowMenu = false
                        selectMode = true
                    }
                )
                if (currentDirPath != null && location !is OmniFileLocation.Trash) {
                    OmniVisionMenuRow(
                        label = "新建文件夹",
                        leadingIcon = Icons.Rounded.CreateNewFolder,
                        onClick = {
                            showCompactOverflowMenu = false
                            createInlineFolder()
                        }
                    )
                }
                OmniVisionMenuDivider()
                OmniFileViewMode.entries.forEach { mode ->
                    val mIcon = when (mode) {
                        OmniFileViewMode.ICONS -> Icons.Rounded.GridView
                        OmniFileViewMode.LIST -> Icons.AutoMirrored.Rounded.FormatListBulleted
                        OmniFileViewMode.COLUMNS -> Icons.Rounded.ViewColumn
                    }
                    OmniVisionMenuRow(
                        label = mode.label,
                        leadingIcon = mIcon,
                        checkmarkSlot = true,
                        checked = config.viewMode == mode,
                        onClick = {
                            controller.updateConfig { it.copy(viewMode = mode) }
                            showCompactOverflowMenu = false
                        }
                    )
                }
                OmniVisionMenuDivider()
                OmniFileSortBy.entries.forEach { sort ->
                    val selected = config.sortBy == sort
                    OmniVisionMenuRow(
                        label = sort.label,
                        leadingIcon = if (selected) {
                            if (config.sortAscending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward
                        } else null,
                        reserveLeadingIconSpace = true,
                        checkmarkSlot = true,
                        checked = selected,
                        onClick = {
                            controller.updateConfig { cfg ->
                                if (cfg.sortBy == sort) cfg.copy(sortAscending = !cfg.sortAscending)
                                else cfg.copy(sortBy = sort, sortAscending = true)
                            }
                            showCompactOverflowMenu = false
                        }
                    )
                }
                OmniVisionMenuDivider()
                OmniVisionMenuRow(
                    label = "显示隐藏文件",
                    checkmarkSlot = true,
                    checked = config.showHidden,
                    onClick = {
                        controller.setShowHidden(!config.showHidden)
                        showCompactOverflowMenu = false
                    }
                )
            }
                }
            )
        }

        // 6) 顶栏大文件传输进度浮层（与现有视图/路径浮层同款 Haze 实时模糊 + 弹性动画）
        var lastTransferProgress by remember { mutableStateOf<OmniTransferProgress?>(null) }
        if (transferProgress != null) lastTransferProgress = transferProgress
        OmniAnchoredVisionMenu(
            expanded = showTransferMenu && transferProgress != null,
            anchorBounds = transferButtonBounds,
            hazeState = windowHaze,
            onDismissRequest = { showTransferMenu = false },
            width = 286.dp,
            horizontalAlignFraction = 0.72f
        ) {
            val prog = transferProgress ?: lastTransferProgress ?: return@OmniAnchoredVisionMenu
            val percent = (prog.fraction * 100f).roundToInt().coerceIn(0, 100)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = prog.operation.label,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (prog.indeterminate && prog.totalBytes <= 0L) "处理中…" else "$percent%",
                        color = Color(0xFF70C4FF),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = prog.currentItemName,
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // 极简纯白/蓝进度条
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                ) {
                    val animatedBar by animateFloatAsState(
                        targetValue = if (prog.indeterminate && prog.totalBytes <= 0L) 0.35f else prog.fraction,
                        animationSpec = tween(160),
                        label = "TransferPopoverBar"
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedBar.coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(VisionAccentBlue)
                    )
                }
                val detailLine = buildString {
                    if (prog.totalBytes > 0L) {
                        append("${formatOmniFileSize(prog.processedBytes)} / ${formatOmniFileSize(prog.totalBytes)}")
                    } else {
                        append("${prog.completedItems} / ${prog.totalItems} 项")
                    }
                    if (prog.bytesPerSecond > 0L) {
                        append("  ·  ${formatOmniFileSize(prog.bytesPerSecond)}/s")
                    }
                }
                Text(
                    text = detailLine,
                    color = Color.White.copy(alpha = 0.64f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = "取消传输",
                leadingIcon = Icons.Rounded.Close,
                destructive = true,
                onClick = {
                    showTransferMenu = false
                    controller.cancelTransfer()
                }
            )
        }

        // ================= 各类同窗口 Haze 模糊弹性弹窗 =================

        // 同名文件 / 文件夹合并与覆盖冲突弹窗（复用 visionModalGlass + QuestPrompt）
        var lastConflict by remember { mutableStateOf<OmniFileConflictRequest?>(null) }
        if (activeConflict != null) lastConflict = activeConflict
        var applyConflictToAll by remember(activeConflict?.targetPath) { mutableStateOf(false) }
        OmniAnimatedModalOverlay(
            visible = activeConflict != null,
            onDismissRequest = { controller.resolveConflict(OmniConflictAction.CANCEL, false) }
        ) {
            val req = activeConflict ?: lastConflict ?: return@OmniAnimatedModalOverlay
            val title = if (req.isFolderMerge) "文件夹已存在" else "项目已存在"
            val message = if (req.isFolderMerge) {
                "目标位置已存在名为「${req.itemName}」的文件夹。合并会覆盖同名文件，合并后无法撤回。"
            } else {
                "目标位置已存在名为「${req.itemName}」的项目。覆盖后无法撤回。"
            }
            QuestPrompt(
                title = title,
                message = message,
                containerColor = Color.Transparent,
                modifier = Modifier
                    .widthIn(min = 340.dp, max = 420.dp)
                    .visionModalGlass(windowHaze)
            ) {
                if (!req.sourceIsDirectory && !req.targetIsDirectory) {
                    QuestSeparator()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        InfoLine(
                            label = "源文件",
                            value = "${formatOmniFileSize(req.sourceSizeBytes)} · ${formatOmniDate(req.sourceModifiedMs)}"
                        )
                        InfoLine(
                            label = "目标已有",
                            value = "${formatOmniFileSize(req.targetSizeBytes)} · ${formatOmniDate(req.targetModifiedMs)}"
                        )
                    }
                }
                if (req.remainingCount > 0) {
                    QuestSeparator()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { applyConflictToAll = !applyConflictToAll }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QuestCheckbox(
                            checked = applyConflictToAll,
                            onCheckedChange = { applyConflictToAll = it }
                        )
                        Text(
                            text = "应用到剩余 ${req.remainingCount} 项冲突",
                            color = VisionTokens.TextPrimary,
                            fontSize = 13.sp
                        )
                    }
                }
                QuestSeparator()
                QuestPromptAction(
                    label = if (req.isFolderMerge) "合并并覆盖" else "覆盖",
                    role = QuestPromptRole.PRIMARY,
                    onClick = { controller.resolveConflict(OmniConflictAction.REPLACE_OR_MERGE, applyConflictToAll) }
                )
                QuestPromptAction(
                    label = "保留两者",
                    role = QuestPromptRole.SECONDARY,
                    onClick = { controller.resolveConflict(OmniConflictAction.KEEP_BOTH, applyConflictToAll) }
                )
                QuestPromptAction(
                    label = "跳过",
                    role = QuestPromptRole.SECONDARY,
                    onClick = { controller.resolveConflict(OmniConflictAction.SKIP, applyConflictToAll) }
                )
                QuestPromptAction(
                    label = "停止",
                    role = QuestPromptRole.DESTRUCTIVE,
                    onClick = { controller.resolveConflict(OmniConflictAction.CANCEL, false) }
                )
            }
        }

        OmniFileContextMenuOverlay(
            entry = actionTargetEntry,
            anchorBounds = actionTargetBounds,
            hazeState = windowHaze,
            inTrash = location is OmniFileLocation.Trash,
            isFavoriteFolder = actionTargetEntry?.let { e -> e.isDirectory && config.customFavorites.any { it.path == e.path } } == true,
            canShowEnclosingFolder = location is OmniFileLocation.Recents ||
                location is OmniFileLocation.Screenshots ||
                location is OmniFileLocation.TagFilter,
            activeTags = actionTargetEntry?.let { config.fileTags[it.path].orEmpty() } ?: emptySet(),
            onDismiss = { actionTargetEntry = null },
            onQuickLook = { entry ->
                actionTargetEntry = null
                openEntry(entry)
            },
            onOpenWith = { entry ->
                actionTargetEntry = null
                OmniFileShareWindowActivity.open(context, entry)
            },
            onInstallApk = { entry ->
                if (entry.path.onPhone()) com.omniquest.app.phonecast.startImport(context,apk=entry.path.remotePath())
                else container.installerX.launchInstallerWithPaths(listOf(entry.path))
                actionTargetEntry = null
            },
            onExtractZip = { entry ->
                controller.extractZip(entry)
                actionTargetEntry = null
            },
            onCopy = { entry ->
                controller.setClipboard(listOf(entry.path), isMove = false)
                actionTargetEntry = null
            },
            onMove = { entry ->
                controller.setClipboard(listOf(entry.path), isMove = true)
                actionTargetEntry = null
            },
            onCopyPath = { entry ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OmniFiles", entry.path))
                controller.showToast("已复制路径")
                actionTargetEntry = null
            },
            onGetInfo = { entry ->
                actionTargetEntry = null
                OmniFileInfoWindowActivity.open(context, entry)
            },
            onRename = { entry ->
                inlineRenamingPath = entry.path
                actionTargetEntry = null
            },
            onCompress = { entry ->
                controller.compressToZip(listOf(entry.path))
                actionTargetEntry = null
            },
            onDuplicate = { entry ->
                controller.duplicateEntry(entry)
                actionTargetEntry = null
            },
            onShowInEnclosingFolder = { entry ->
                controller.openEnclosingFolder(entry)
                actionTargetEntry = null
            },
            onToggleFavorite = { entry ->
                controller.toggleFavoriteFolder(entry.path, entry.name)
                actionTargetEntry = null
            },
            onToggleTag = { entry, tag ->
                controller.toggleTag(listOf(entry.path), tag)
            },
            onMoveToTrash = { entry ->
                controller.moveToTrash(listOf(entry.path))
                actionTargetEntry = null
            },
            onRestoreFromTrash = { entry ->
                controller.restoreFromTrash(listOf(entry.path))
                actionTargetEntry = null
            },
            onDeletePermanently = { entry ->
                controller.deletePermanently(listOf(entry.path))
                actionTargetEntry = null
            }
        )

        val prompt by controller.confirmation.collectAsState()
        OmniAnimatedModalOverlay(visible=prompt!=null,onDismissRequest={ controller.confirmation.value=null }) {
            val question=prompt ?: return@OmniAnimatedModalOverlay
            QuestPrompt(title=question.title,message=question.message,containerColor=Color.Transparent,
                modifier=Modifier.width(380.dp).visionModalGlass(windowHaze)) {
                QuestPromptAction(label="取消",role=QuestPromptRole.SECONDARY,onClick={ controller.confirmation.value=null })
                QuestPromptAction(label=if (question.title.startsWith("再次")) "了解风险，继续" else "确认",
                    role=QuestPromptRole.DESTRUCTIVE,onClick={
                        controller.confirmation.value=null
                        question.action()
                    })
            }
        }
        var lastTagPaths by remember { mutableStateOf<List<String>?>(null) }
        if (showTagPickerPaths != null) lastTagPaths = showTagPickerPaths
        OmniAnimatedModalOverlay(
            visible = showTagPickerPaths != null,
            onDismissRequest = { showTagPickerPaths = null }
        ) {
            val paths = lastTagPaths ?: return@OmniAnimatedModalOverlay
            QuestPrompt(
                title = "设置标签",
                message = "为所选 ${paths.size} 项添加或移除彩色标签",
                containerColor = Color.Transparent,
                modifier = Modifier
                    .widthIn(min = 300.dp, max = 360.dp)
                    .visionModalGlass(windowHaze)
            ) {
                QuestSeparator()
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OmniFileTag.entries.forEach { tag ->
                        val active = paths.all { tag.name in config.fileTags[it].orEmpty() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable { controller.toggleTag(paths, tag) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(tag.color))
                                Text(tag.label, color = VisionTokens.TextPrimary, fontSize = 15.sp)
                            }
                            if (active) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    QuestPromptAction(label = "完成", role = QuestPromptRole.PRIMARY, onClick = { showTagPickerPaths = null })
                }
            }
        }

        OmniAnimatedModalOverlay(
            visible = showStorageDialog,
            onDismissRequest = { showStorageDialog = false }
        ) {
            QuestPrompt(
                title = "Quest 存储空间",
                message = "我的 Quest 内部存储概览",
                containerColor = Color.Transparent,
                modifier = Modifier
                    .widthIn(min = 340.dp, max = 400.dp)
                    .visionModalGlass(windowHaze)
            ) {
                QuestSeparator()
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    InfoLine("总容量", formatOmniFileSize(storageSummary.totalBytes))
                    InfoLine("已使用", formatOmniFileSize(storageSummary.usedBytes))
                    InfoLine("可用空间", formatOmniFileSize(storageSummary.availableBytes))
                }
                QuestSeparator()
                QuestPromptAction(label = "好", role = QuestPromptRole.PRIMARY, onClick = { showStorageDialog = false })
            }
        }

        // 拖动中的半透明跟随图标（复刻参考视频）
        draggingEntry?.let { dragged ->
            val iconSizePx = with(LocalDensity.current) { 78.dp.toPx() }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (dragPointerRootPos.x - iconSizePx / 2f).roundToInt(),
                            (dragPointerRootPos.y - iconSizePx / 2f).roundToInt()
                        )
                    }
                    .graphicsLayer {
                        alpha = 0.72f
                        scaleX = 0.96f
                        scaleY = 0.96f
                    }
            ) {
                OmniFileIcon(entry = dragged, size = 78.dp)
            }
        }

        // 顶部轻提示 Toast
        toast?.let { msg ->
            val toastTint = rememberVisionFloatingCardBaseColor().copy(alpha = 0.62f)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 48.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .drawBehind {
                        val r = 20.dp.toPx()
                        drawRoundRect(
                            color = Color.Black,
                            cornerRadius = CornerRadius(r, r),
                            blendMode = BlendMode.DstOut
                        )
                    }
                    .hazeEffect(
                        state = windowHaze,
                        style = HazeStyle(
                            backgroundColor = Color.Transparent,
                            tint = HazeTint(toastTint),
                            blurRadius = 20.dp,
                            noiseFactor = 0f
                        )
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(msg, color = Color.White, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun OmniFilesSidebar(
    config: OmniFilesConfig,
    currentLocation: OmniFileLocation,
    externalStorages: List<OmniFileLocation.External>,
    device: com.omniquest.app.phonecast.PhoneDeviceRecord?,
    showMoreMenu: Boolean,
    hoveredDropLocationId: String?,
    dropFlashBright: Boolean,
    onViewportPositioned: (LayoutCoordinates) -> Unit,
    onDropTargetPositioned: (OmniFileLocation, LayoutCoordinates?) -> Unit,
    onToggleMoreMenu: (Boolean) -> Unit,
    onMoreButtonPositioned: (LayoutCoordinates) -> Unit,
    onSelectLocation: (OmniFileLocation) -> Unit,
    onToggleSection: (String) -> Unit
) {
    val sidebarHaze = remember { HazeState() }
    val sidebarBlurHeight = 84.dp

    Box(
        modifier = Modifier
            .width(256.dp)
            .fillMaxHeight()
            .onGloballyPositioned(onViewportPositioned)
            .background(Color.Black.copy(alpha = 0.20f))
    ) {
        // Offscreen 合成层：擦除顶部未模糊清晰项并用 Haze 渐进模糊无缝替换（不擦除外层侧边栏底色）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            // 可滚动列表层（hazeSource），顶部留出标题栏高度，滚动时平滑滑入顶部渐进模糊区
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(sidebarHaze)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 14.dp, end = 14.dp, top = 88.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
            // 顶部主项
            SidebarItemRow(
                icon = Icons.Rounded.Schedule,
                iconTint = VisionAccentBlue,
                label = "最近项目",
                selected = currentLocation is OmniFileLocation.Recents,
                onClick = { onSelectLocation(OmniFileLocation.Recents) }
            )
            SidebarItemRow(
                icon = Icons.Rounded.PhotoLibrary,
                iconTint = VisionAccentBlue,
                label = "截图与录屏",
                selected = currentLocation is OmniFileLocation.Screenshots,
                onClick = { onSelectLocation(OmniFileLocation.Screenshots) }
            )

            Spacer(Modifier.height(12.dp))

            // 个人收藏（可折叠）
            SidebarSectionHeader("个人收藏", config.favoritesExpanded) { onToggleSection("fav") }
            if (config.favoritesExpanded) {
                val dlLoc = OmniFileLocation.Downloads
                SidebarItemRow(
                    icon = Icons.Rounded.Download,
                    iconTint = VisionAccentBlue,
                    label = "下载",
                    selected = currentLocation is OmniFileLocation.Downloads,
                    dropHighlighted = hoveredDropLocationId == dlLoc.id,
                    dropFlashBright = dropFlashBright && hoveredDropLocationId == dlLoc.id,
                    onPositioned = { onDropTargetPositioned(dlLoc, it) },
                    onClick = { onSelectLocation(dlLoc) }
                )
                val dataLoc = OmniFileLocation.AndroidData
                SidebarItemRow(
                    icon = Icons.Rounded.Folder,
                    iconTint = VisionAccentBlue,
                    label = "Android/data",
                    selected = currentLocation is OmniFileLocation.AndroidData,
                    dropHighlighted = hoveredDropLocationId == dataLoc.id,
                    dropFlashBright = dropFlashBright && hoveredDropLocationId == dataLoc.id,
                    onPositioned = { onDropTargetPositioned(dataLoc, it) },
                    onClick = { onSelectLocation(dataLoc) }
                )
                val obbLoc = OmniFileLocation.Obb
                SidebarItemRow(
                    icon = Icons.Rounded.Folder,
                    iconTint = VisionAccentBlue,
                    label = "Android/obb",
                    selected = currentLocation is OmniFileLocation.Obb,
                    dropHighlighted = hoveredDropLocationId == obbLoc.id,
                    dropFlashBright = dropFlashBright && hoveredDropLocationId == obbLoc.id,
                    onPositioned = { onDropTargetPositioned(obbLoc, it) },
                    onClick = { onSelectLocation(obbLoc) }
                )
                config.customFavorites.forEach { fav ->
                    val favLoc = OmniFileLocation.Folder(fav.path, fav.label)
                    SidebarItemRow(
                        icon = Icons.Rounded.Star,
                        iconTint = VisionAccentBlue,
                        label = fav.label,
                        selected = (currentLocation as? OmniFileLocation.Folder)?.path == fav.path,
                        dropHighlighted = hoveredDropLocationId == favLoc.id,
                        dropFlashBright = dropFlashBright && hoveredDropLocationId == favLoc.id,
                        onPositioned = { onDropTargetPositioned(favLoc, it) },
                        onClick = { onSelectLocation(favLoc) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 位置（可折叠）
            SidebarSectionHeader("位置", config.locationsExpanded) { onToggleSection("loc") }
            if (config.locationsExpanded) {
                val questLoc = OmniFileLocation.OnMyQuest
                SidebarItemRow(
                    icon = Icons.Rounded.Devices,
                    iconTint = VisionAccentBlue,
                    label = "我的 Quest",
                    selected = currentLocation is OmniFileLocation.OnMyQuest,
                    dropHighlighted = hoveredDropLocationId == questLoc.id,
                    dropFlashBright = dropFlashBright && hoveredDropLocationId == questLoc.id,
                    onPositioned = { onDropTargetPositioned(questLoc, it) },
                    onClick = { onSelectLocation(questLoc) }
                )
                externalStorages.forEach { ext ->
                    SidebarItemRow(
                        icon = Icons.Rounded.Usb,
                        iconTint = VisionAccentBlue,
                        label = ext.label,
                        selected = currentLocation.id == ext.id,
                        dropHighlighted = hoveredDropLocationId == ext.id,
                        dropFlashBright = dropFlashBright && hoveredDropLocationId == ext.id,
                        onPositioned = { onDropTargetPositioned(ext, it) },
                        onClick = { onSelectLocation(ext) }
                    )
                }
                val trashLoc = OmniFileLocation.Trash
                SidebarItemRow(
                    icon = Icons.Rounded.DeleteOutline,
                    iconTint = VisionAccentBlue,
                    label = "最近删除",
                    selected = currentLocation is OmniFileLocation.Trash,
                    dropHighlighted = hoveredDropLocationId == trashLoc.id,
                    dropFlashBright = dropFlashBright && hoveredDropLocationId == trashLoc.id,
                    onPositioned = { onDropTargetPositioned(trashLoc, it) },
                    onClick = { onSelectLocation(trashLoc) }
                )
            }

            Spacer(Modifier.height(12.dp))

            SidebarSectionHeader("设备", config.devicesExpanded) { onToggleSection("devices") }
            if (config.devicesExpanded && device != null) {
                val phoneLoc = OmniFileLocation.PhoneDevice(device.id, device.model)
                val selected = currentLocation is OmniFileLocation.PhoneDevice
                val isDropHovered = hoveredDropLocationId == phoneLoc.id
                val isFlash = dropFlashBright && isDropHovered
                DisposableEffect(phoneLoc.id) {
                    onDispose { onDropTargetPositioned(phoneLoc, null) }
                }
                val rowBg by animateColorAsState(
                    targetValue = when {
                        isFlash -> VisionAccentBlue.copy(alpha = 0.42f)
                        isDropHovered -> VisionAccentBlue.copy(alpha = 0.24f)
                        selected -> Color.White.copy(alpha = 0.16f)
                        else -> Color.Transparent
                    },
                    animationSpec = tween(110),
                    label = "SidebarPhoneDropBg"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { onDropTargetPositioned(phoneLoc, it) }
                        .clip(RoundedCornerShape(22.dp))
                        .background(rowBg)
                        .clickable(role = Role.Tab) {
                            onSelectLocation(phoneLoc)
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = if (isDropHovered) Color(0xFF8CD0FF) else VisionAccentBlue,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = device.model,
                        color = if (selected || isDropHovered) Color.White else Color.White.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                        fontWeight = if (selected || isDropHovered) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF30D158))
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            // 标签（可折叠）
            SidebarSectionHeader("标签", config.tagsExpanded) { onToggleSection("tag") }
            if (config.tagsExpanded) {
                OmniFileTag.entries.forEach { tag ->
                    val selected = (currentLocation as? OmniFileLocation.TagFilter)?.tag == tag
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable(role = Role.Tab) { onSelectLocation(OmniFileLocation.TagFilter(tag)) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(tag.color)
                        )
                        Text(
                            text = tag.label,
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.85f),
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }

            // 擦除顶部未模糊的清晰列表项
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(sidebarBlurHeight)
                    .drawBehind {
                        drawRect(
                            color = Color.Black,
                            blendMode = BlendMode.DstOut
                        )
                    }
            )

            // 左侧边栏顶部真渐进式模糊层（Haze Progressive Blur）
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(sidebarBlurHeight)
                    .hazeEffect(
                        state = sidebarHaze,
                        style = HazeStyle(
                            backgroundColor = Color.Transparent,
                            tint = HazeTint(Color.Transparent),
                            blurRadius = 14.dp,
                            noiseFactor = 0f
                        )
                    ) {
                        progressive = HazeProgressive.verticalGradient(
                            startIntensity = 1f,
                            endIntensity = 0f
                        )
                    }
            )
        }

        // 顶部标题 + ... 按钮覆盖于渐进模糊层之上
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "文件管理",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            OmniGlassCircleButton(
                onClick = { onToggleMoreMenu(!showMoreMenu) },
                hazeState = sidebarHaze,
                selected = showMoreMenu,
                contentDescription = "更多",
                modifier = Modifier.onGloballyPositioned(onMoreButtonPositioned)
            ) { tint ->
                Icon(
                    imageVector = Icons.Rounded.MoreHoriz,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun SidebarSectionHeader(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.90f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        Icon(
            imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SidebarItemRow(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    selected: Boolean,
    dropHighlighted: Boolean = false,
    dropFlashBright: Boolean = false,
    onPositioned: ((LayoutCoordinates?) -> Unit)? = null,
    onClick: () -> Unit
) {
    if (onPositioned != null) {
        DisposableEffect(label) {
            onDispose { onPositioned(null) }
        }
    }
    val rowBg by animateColorAsState(
        targetValue = when {
            dropFlashBright -> VisionAccentBlue.copy(alpha = 0.42f)
            dropHighlighted -> VisionAccentBlue.copy(alpha = 0.24f)
            selected -> Color.White.copy(alpha = 0.16f)
            else -> Color.Transparent
        },
        animationSpec = tween(110),
        label = "SidebarItemDropBg"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onPositioned != null) Modifier.onGloballyPositioned { onPositioned(it) }
                else Modifier
            )
            .clip(RoundedCornerShape(22.dp))
            .background(rowBg)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = when {
                dropHighlighted -> Color(0xFF8CD0FF)
                selected -> Color(0xFF70C4FF)
                else -> iconTint
            },
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            color = if (selected || dropHighlighted) Color.White else Color.White.copy(alpha = 0.85f),
            fontSize = 14.sp,
            fontWeight = if (selected || dropHighlighted) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun OmniFilesTopBar(
    location: OmniFileLocation,
    currentDirPath: String?,
    contentHaze: HazeState,
    canGoBack: Boolean,
    canGoForward: Boolean,
    hoveredNavTarget: DragNavTarget?,
    navFlashBright: Boolean,
    transferProgress: OmniTransferProgress?,
    undoMoveCount: Int,
    canUndoMove: Boolean,
    onUndoMove: () -> Unit,
    showTransferMenu: Boolean,
    selectMode: Boolean,
    isCompactToolbar: Boolean,
    compactSearchExpanded: Boolean,
    selectedCount: Int,
    allSelected: Boolean,
    searchQuery: String,
    config: OmniFilesConfig,
    showFolderMenu: Boolean,
    showViewMenu: Boolean,
    showSelectMoreMenu: Boolean,
    showCompactOverflowMenu: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onToggleTransferMenu: (Boolean) -> Unit,
    onTransferButtonPositioned: (LayoutCoordinates) -> Unit,
    onBackButtonPositioned: (LayoutCoordinates) -> Unit,
    onForwardButtonPositioned: (LayoutCoordinates) -> Unit,
    onToggleFolderMenu: (Boolean) -> Unit,
    onToggleViewMenu: (Boolean) -> Unit,
    onToggleSelectMoreMenu: (Boolean) -> Unit,
    onToggleCompactOverflowMenu: (Boolean) -> Unit,
    onToggleCompactSearch: (Boolean) -> Unit,
    onFolderButtonPositioned: (LayoutCoordinates) -> Unit,
    onViewButtonPositioned: (LayoutCoordinates) -> Unit,
    onSelectMoreButtonPositioned: (LayoutCoordinates) -> Unit,
    onCompactMoreButtonPositioned: (LayoutCoordinates) -> Unit,
    onToggleSelectMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onShareSelected: () -> Unit,
    onDuplicateSelected: () -> Unit,
    onMoveSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onNewFolder: () -> Unit,
    onSearchChange: (String) -> Unit
) {
    val hasSelection = selectedCount > 0

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // 左侧：< > 导航 + 标题（多选模式下显示「选择项目」/「已选 N 项」，无高光无边框）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            val backDropHovered = hoveredNavTarget == DragNavTarget.BACK && canGoBack
            val backIconScale by animateFloatAsState(
                targetValue = when {
                    backDropHovered && navFlashBright -> 1.24f
                    backDropHovered -> 1.08f
                    else -> 1f
                },
                animationSpec = tween(if (navFlashBright) 90 else 130),
                label = "BackDropIconScale"
            )
            val backIconAlpha by animateFloatAsState(
                targetValue = when {
                    backDropHovered && navFlashBright -> 1f
                    backDropHovered -> 0.45f
                    else -> 1f
                },
                animationSpec = tween(if (navFlashBright) 90 else 120),
                label = "BackDropIconAlpha"
            )
            OmniGlassCircleButton(
                onClick = onBack,
                hazeState = contentHaze,
                enabled = !selectMode && canGoBack,
                contentDescription = "后退",
                modifier = Modifier.onGloballyPositioned(onBackButtonPositioned)
            ) { tint ->
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    tint = if (backDropHovered && navFlashBright) Color.White else tint,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            scaleX = backIconScale
                            scaleY = backIconScale
                            alpha = backIconAlpha
                        }
                )
            }

            val forwardDropHovered = hoveredNavTarget == DragNavTarget.FORWARD && canGoForward
            val forwardIconScale by animateFloatAsState(
                targetValue = when {
                    forwardDropHovered && navFlashBright -> 1.24f
                    forwardDropHovered -> 1.08f
                    else -> 1f
                },
                animationSpec = tween(if (navFlashBright) 90 else 130),
                label = "ForwardDropIconScale"
            )
            val forwardIconAlpha by animateFloatAsState(
                targetValue = when {
                    forwardDropHovered && navFlashBright -> 1f
                    forwardDropHovered -> 0.45f
                    else -> 1f
                },
                animationSpec = tween(if (navFlashBright) 90 else 120),
                label = "ForwardDropIconAlpha"
            )
            OmniGlassCircleButton(
                onClick = onForward,
                hazeState = contentHaze,
                enabled = !selectMode && canGoForward,
                contentDescription = "前进",
                modifier = Modifier.onGloballyPositioned(onForwardButtonPositioned)
            ) { tint ->
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = if (forwardDropHovered && navFlashBright) Color.White else tint,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            scaleX = forwardIconScale
                            scaleY = forwardIconScale
                            alpha = forwardIconAlpha
                        }
                )
            }
            Spacer(Modifier.width(4.dp))

            if (selectMode) {
                Text(
                    text = if (hasSelection) "已选 $selectedCount 项" else "选择项目",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            } else {
                val canOpenFolderMenu = currentDirPath != null
                if (canOpenFolderMenu) {
                    OmniGlassDropdownButton(
                        label = location.title,
                        onClick = { onToggleFolderMenu(!showFolderMenu) },
                        selected = showFolderMenu,
                        modifier = Modifier.onGloballyPositioned(onFolderButtonPositioned)
                    )
                } else {
                    Text(
                        text = location.title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
        }

        // 右侧工具栏：宽窗口完整展示；窄窗口自动收起为「…」更多 + 「🔍」搜索按钮
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (undoMoveCount > 0) {
                OmniGlassCircleButton(
                    onClick = onUndoMove,
                    enabled = canUndoMove,
                    hazeState = contentHaze,
                    contentDescription = "撤回移动（$undoMoveCount 项）"
                ) { tint ->
                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }
            }

            // 仅在有进行中的复制/移动/解压/压缩任务时弹性出现环形进度按钮，空闲时零占位
            AnimatedVisibility(
                visible = transferProgress != null,
                enter = fadeIn(tween(180)) + scaleIn(
                    initialScale = 0.72f,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 320f)
                ),
                exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.72f, animationSpec = tween(160))
            ) {
                transferProgress?.let { prog ->
                    OmniTransferProgressButton(
                        progress = prog,
                        hazeState = contentHaze,
                        selected = showTransferMenu,
                        onClick = { onToggleTransferMenu(!showTransferMenu) },
                        modifier = Modifier.onGloballyPositioned(onTransferButtonPositioned)
                    )
                }
            }

            if (isCompactToolbar) {
                if (compactSearchExpanded && !selectMode) {
                    OmniGlassSearchField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        hazeState = contentHaze,
                        enabled = true,
                        modifier = Modifier.width(180.dp)
                    )
                    OmniGlassCircleButton(
                        onClick = {
                            onSearchChange("")
                            onToggleCompactSearch(false)
                        },
                        hazeState = contentHaze,
                        contentDescription = "关闭搜索"
                    ) { tint ->
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    }
                } else {
                    OmniGlassCircleButton(
                        onClick = { onToggleCompactOverflowMenu(!showCompactOverflowMenu) },
                        hazeState = contentHaze,
                        selected = showCompactOverflowMenu,
                        contentDescription = "更多",
                        modifier = Modifier.onGloballyPositioned(onCompactMoreButtonPositioned)
                    ) { tint ->
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                    }
                    OmniGlassCircleButton(
                        onClick = { onToggleCompactSearch(true) },
                        hazeState = contentHaze,
                        enabled = !selectMode,
                        contentDescription = "搜索"
                    ) { tint ->
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                    }
                }
            } else {
                // 弹性伸缩操作区：「选择/全选」固定在左端，点击「选择」时随着右侧按钮展开自然向左弹性滑出；
                // 搜索框独立置于此 Row 外侧，切换模式时绝不重建或抖动
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.animateContentSize(
                        animationSpec = spring(dampingRatio = 0.66f, stiffness = 280f)
                    )
                ) {
                    // 常驻左侧主胶囊：普通态为「选择」，多选态平滑左移并变为「全选 / 取消全选」
                    OmniGlassPillButton(
                        label = when {
                            !selectMode -> "选择"
                            allSelected -> "取消全选"
                            else -> "全选"
                        },
                        hazeState = contentHaze,
                        onClick = {
                            if (!selectMode) onToggleSelectMode()
                            else onToggleSelectAll()
                        }
                    )

                    if (selectMode) {
                        // 从右到左依次错峰弹性弹出（完成 -> 更多… -> 删除 -> 移动 -> 副本 -> 分享），带缩放 + 模糊
                        OmniStaggeredBlurScale(visible = true, delayMs = 135L) {
                            OmniGlassCircleButton(
                                onClick = onShareSelected,
                                hazeState = contentHaze,
                                enabled = hasSelection,
                                contentDescription = "分享"
                            ) { tint ->
                                Icon(Icons.Rounded.IosShare, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                            }
                        }
                        OmniStaggeredBlurScale(visible = true, delayMs = 108L) {
                            OmniGlassCircleButton(
                                onClick = onDuplicateSelected,
                                hazeState = contentHaze,
                                enabled = hasSelection && location !is OmniFileLocation.Trash,
                                contentDescription = "制作副本"
                            ) { tint ->
                                Icon(Icons.Rounded.FileCopy, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                            }
                        }
                        OmniStaggeredBlurScale(visible = true, delayMs = 81L) {
                            OmniGlassCircleButton(
                                onClick = onMoveSelected,
                                hazeState = contentHaze,
                                enabled = hasSelection && location !is OmniFileLocation.Trash,
                                contentDescription = "移动"
                            ) { tint ->
                                Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                            }
                        }
                        OmniStaggeredBlurScale(visible = true, delayMs = 54L) {
                            OmniGlassCircleButton(
                                onClick = onDeleteSelected,
                                hazeState = contentHaze,
                                enabled = hasSelection,
                                contentDescription = "删除"
                            ) { tint ->
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                            }
                        }
                        OmniStaggeredBlurScale(visible = true, delayMs = 27L) {
                            OmniGlassCircleButton(
                                onClick = { onToggleSelectMoreMenu(!showSelectMoreMenu) },
                                hazeState = contentHaze,
                                enabled = hasSelection,
                                selected = showSelectMoreMenu && hasSelection,
                                contentDescription = "更多操作",
                                modifier = Modifier.onGloballyPositioned(onSelectMoreButtonPositioned)
                            ) { tint ->
                                Icon(Icons.Rounded.MoreHoriz, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                            }
                        }
                        OmniStaggeredBlurScale(visible = true, delayMs = 0L) {
                            OmniGlassPillButton(
                                label = "完成",
                                hazeState = contentHaze,
                                onClick = onToggleSelectMode
                            )
                        }
                    } else {
                        if (currentDirPath != null && location !is OmniFileLocation.Trash) {
                            OmniGlassCircleButton(
                                onClick = onNewFolder,
                                hazeState = contentHaze,
                                contentDescription = "新建文件夹"
                            ) { tint ->
                                Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                            }
                        }

                        val viewIcon = when (config.viewMode) {
                            OmniFileViewMode.ICONS -> Icons.Rounded.GridView
                            OmniFileViewMode.LIST -> Icons.AutoMirrored.Rounded.FormatListBulleted
                            OmniFileViewMode.COLUMNS -> Icons.Rounded.ViewColumn
                        }
                        OmniGlassCircleButton(
                            onClick = { onToggleViewMenu(!showViewMenu) },
                            hazeState = contentHaze,
                            selected = showViewMenu,
                            contentDescription = "视图与排序",
                            modifier = Modifier.onGloballyPositioned(onViewButtonPositioned)
                        ) { tint ->
                            Icon(viewIcon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                        }
                    }
                }

                // 搜索框始终独立挂载，不随多选切换重建
                OmniGlassSearchField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    hazeState = contentHaze,
                    enabled = !selectMode,
                    modifier = Modifier.width(if (selectMode) 144.dp else 196.dp)
                )
            }
        }
    }
}

/**
 * 错峰「模糊 + 缩放 + 淡入」自然弹性弹出容器（用于多选顶栏按钮从右到左依次弹出）。
 */
@Composable
private fun OmniStaggeredBlurScale(
    visible: Boolean,
    delayMs: Long,
    content: @Composable () -> Unit
) {
    val scaleAnim = remember { Animatable(0.42f) }
    val alphaAnim = remember { Animatable(0f) }
    val blurAnim = remember { Animatable(14f) }

    LaunchedEffect(visible) {
        if (visible) {
            if (delayMs > 0L) delay(delayMs)
            launch { scaleAnim.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 280f)) }
            launch { alphaAnim.animateTo(1f, tween(160)) }
            launch { blurAnim.animateTo(0f, tween(230)) }
        }
    }

    Box(
        modifier = Modifier.graphicsLayer {
            scaleX = scaleAnim.value
            scaleY = scaleAnim.value
            alpha = alphaAnim.value.coerceIn(0f, 1f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurAnim.value > 0.3f) {
                val r = blurAnim.value
                renderEffect = android.graphics.RenderEffect
                    .createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
            }
        }
    ) {
        content()
    }
}

/**
 * 顶栏环形传输进度胶囊按钮（44.dp，与 OmniGlassCircleButton 完全同款无边框纯玻璃材质）。
 */
@Composable
private fun OmniTransferProgressButton(
    progress: OmniTransferProgress,
    hazeState: HazeState,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "TransferIndeterminate")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "TransferSpinAngle"
    )
    val animatedFraction by animateFloatAsState(
        targetValue = progress.fraction,
        animationSpec = tween(140),
        label = "TransferRingFraction"
    )
    val isIndeterminate = progress.indeterminate && progress.totalBytes <= 0L
    val percent = (animatedFraction * 100f).roundToInt().coerceIn(0, 99)

    OmniGlassCircleButton(
        onClick = onClick,
        hazeState = hazeState,
        selected = selected,
        contentDescription = progress.operation.label,
        modifier = modifier
    ) { tint ->
        Box(
            modifier = Modifier.size(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = 2.6.dp.toPx()
                val inset = strokePx / 2f
                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                drawArc(
                    color = tint.copy(alpha = 0.22f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                drawArc(
                    color = if (selected) Color(0xFF0A84FF) else VisionAccentBlue,
                    startAngle = if (isIndeterminate) spinAngle - 90f else -90f,
                    sweepAngle = if (isIndeterminate) 110f else (animatedFraction * 360f).coerceAtLeast(12f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
            if (isIndeterminate) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(13.dp)
                )
            } else {
                Text(
                    text = "$percent",
                    color = tint,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * 无高光、无边框、纯玻璃模糊圆形顶栏按钮（44.dp）。
 */
@Composable
internal fun OmniGlassCircleButton(
    onClick: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String? = null,
    icon: @Composable (tint: Color) -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()

    val tintBg by animateColorAsState(
        targetValue = when {
            selected -> Color.White
            !enabled -> Color.White.copy(alpha = 0.08f)
            pressed -> Color.White.copy(alpha = 0.36f)
            hovered || focused -> Color.White.copy(alpha = 0.28f)
            else -> Color.White.copy(alpha = 0.20f)
        },
        label = "OmniCircleBtnBg"
    )
    val fg by animateColorAsState(
        targetValue = when {
            selected -> Color(0xFF1A1D24)
            !enabled -> Color.White.copy(alpha = 0.34f)
            else -> Color.White.copy(alpha = 0.96f)
        },
        label = "OmniCircleBtnFg"
    )

    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(Color.White)
                else Modifier.hazeEffect(
                    state = hazeState,
                    style = HazeStyle(
                        backgroundColor = Color.Transparent,
                        tint = HazeTint(tintBg),
                        blurRadius = 18.dp,
                        noiseFactor = 0f
                    )
                )
            )
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        icon(fg)
    }
}

/**
 * 无高光、无边框、纯玻璃模糊胶囊按钮（44.dp）。
 */
@Composable
private fun OmniGlassPillButton(
    label: String,
    hazeState: HazeState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()

    val tintBg by animateColorAsState(
        targetValue = when {
            selected -> Color.White
            !enabled -> Color.White.copy(alpha = 0.08f)
            pressed -> Color.White.copy(alpha = 0.36f)
            hovered || focused -> Color.White.copy(alpha = 0.28f)
            else -> Color.White.copy(alpha = 0.20f)
        },
        label = "OmniPillBtnBg"
    )
    val fg by animateColorAsState(
        targetValue = when {
            selected -> Color(0xFF1A1D24)
            !enabled -> Color.White.copy(alpha = 0.34f)
            else -> Color.White.copy(alpha = 0.96f)
        },
        label = "OmniPillBtnFg"
    )

    Box(
        modifier = modifier
            .height(44.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(Color.White)
                else Modifier.hazeEffect(
                    state = hazeState,
                    style = HazeStyle(
                        backgroundColor = Color.Transparent,
                        tint = HazeTint(tintBg),
                        blurRadius = 18.dp,
                        noiseFactor = 0f
                    )
                )
            )
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/**
 * 无高光、无边框路径下拉标题按钮（44.dp）。
 */
@Composable
private fun OmniGlassDropdownButton(
    label: String,
    onClick: () -> Unit,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()

    val bg by animateColorAsState(
        targetValue = when {
            selected -> Color.White
            pressed -> Color.White.copy(alpha = 0.22f)
            hovered || focused -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        label = "OmniDropdownBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Color(0xFF1A1D24) else Color.White.copy(alpha = 0.96f),
        label = "OmniDropdownFg"
    )

    Row(
        modifier = modifier
            .height(44.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.DropdownList,
                onClick = onClick
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = if (selected) Color(0xFF5A5E66) else Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * 无高光、无边框暗色磨砂搜索框（44.dp）。
 */
@Composable
private fun OmniGlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    hazeState: HazeState,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val ink = Color.White.copy(alpha = if (enabled) 0.96f else 0.32f)
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(
            color = ink,
            fontSize = 16.sp,
            lineHeight = 20.sp
        ),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF0A84FF)),
        modifier = modifier
            .height(44.dp)
            .clip(CircleShape)
            .hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = Color.Transparent,
                    tint = HazeTint(Color.Black.copy(alpha = if (enabled) 0.30f else 0.18f)),
                    blurRadius = 18.dp,
                    noiseFactor = 0f
                )
            ),
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = if (enabled) 0.62f else 0.28f),
                    modifier = Modifier.size(17.dp)
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = "搜索",
                            color = Color.White.copy(alpha = if (enabled) 0.52f else 0.26f),
                            fontSize = 16.sp,
                            maxLines = 1
                        )
                    }
                    inner()
                }
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OmniFilesIconGrid(
    entries: List<OmniFileEntry>,
    selectMode: Boolean,
    selectedPaths: Set<String>,
    liftedPath: String?,
    draggingPath: String?,
    hoveredDropFolderPath: String?,
    dropFlashBright: Boolean,
    inlineRenamingPath: String?,
    topPadding: androidx.compose.ui.unit.Dp,
    rootCoords: LayoutCoordinates?,
    onFolderBoundsUpdated: (OmniFileEntry, LayoutCoordinates?) -> Unit,
    onClickEntry: (OmniFileEntry) -> Unit,
    onCommitInlineRename: (OmniFileEntry, String) -> Unit,
    onCancelInlineRename: () -> Unit,
    onLongPressStart: (OmniFileEntry, Rect?) -> Unit,
    onDragStarted: (OmniFileEntry, Offset) -> Unit,
    onDragMoved: (Offset) -> Unit
) {
    val gridState = rememberLazyGridState()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    // 增大 VR 射线拖拽判定阈值（30.dp），避免长按松手时的轻微抖动误触发拖拽从而关闭菜单
    val dragThresholdPx = with(density) { 30.dp.toPx() }

    LaunchedEffect(inlineRenamingPath, entries) {
        val targetPath = inlineRenamingPath ?: return@LaunchedEffect
        val idx = entries.indexOfFirst { it.path == targetPath }
        if (idx >= 0) {
            gridState.animateScrollToItem(idx)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (inlineRenamingPath != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        focusManager.clearFocus()
                    }
                } else Modifier
            )
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 132.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = topPadding, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(entries, key = { it.path }) { entry ->
                val selected = entry.path in selectedPaths
                val isLifted = entry.path == liftedPath
                val isDraggingSource = entry.path == draggingPath
                val isDropTarget = entry.isDirectory && entry.path == hoveredDropFolderPath
                val isInlineRenaming = entry.path == inlineRenamingPath

                val itemInteraction = remember { MutableInteractionSource() }
                var isRawPressed by remember(entry.path) { mutableStateOf(false) }
                var isPressCharging by remember(entry.path) { mutableStateOf(false) }
                LaunchedEffect(isRawPressed, selectMode, isInlineRenaming, isDraggingSource) {
                    if (isRawPressed && !selectMode && !isInlineRenaming && !isDraggingSource) {
                        delay(220L)
                        isPressCharging = true
                    } else {
                        isPressCharging = false
                    }
                }
                val liftTarget = when {
                    isDraggingSource -> 0f
                    isLifted -> 1f
                    isPressCharging -> 0.92f
                    else -> 0f
                }
                val liftProgress by animateFloatAsState(
                    targetValue = liftTarget,
                    animationSpec = when {
                        isLifted -> spring(dampingRatio = 0.84f, stiffness = 400f)
                        isPressCharging -> tween(180, easing = FastOutSlowInEasing)
                        else -> tween(145, easing = FastOutSlowInEasing)
                    },
                    label = "IconItemLift"
                )
                val itemScale = 1f + 0.06f * liftProgress
                val iconScale by animateFloatAsState(
                    targetValue = when {
                        isDropTarget && dropFlashBright -> 1.07f
                        isDropTarget -> 1.02f
                        else -> 1f
                    },
                    animationSpec = tween(if (dropFlashBright) 90 else 130),
                    label = "FolderIconScale"
                )
                val iconFlashAlpha by animateFloatAsState(
                    targetValue = when {
                        isDropTarget && dropFlashBright -> 0.56f
                        isDropTarget -> 0.10f
                        else -> 0f
                    },
                    animationSpec = tween(if (dropFlashBright) 90 else 130),
                    label = "FolderIconFlash"
                )
                val itemAlpha by animateFloatAsState(
                    targetValue = if (isDraggingSource) 0.34f else 1f,
                    animationSpec = tween(160),
                    label = "IconItemAlpha"
                )
                val baseCardBg by animateColorAsState(
                    targetValue = when {
                        isInlineRenaming -> Color.White.copy(alpha = 0.22f)
                        selected -> Color.White.copy(alpha = 0.22f)
                        else -> Color.Transparent
                    },
                    animationSpec = tween(180),
                    label = "IconCardBg"
                )

                if (entry.isDirectory) {
                    DisposableEffect(entry.path, onFolderBoundsUpdated) {
                        onDispose { onFolderBoundsUpdated(entry, null) }
                    }
                }
                val floatingCardBase = rememberVisionFloatingCardBaseColor()
                var itemCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                var suppressClickUntilMs by remember(entry.path) { mutableStateOf(0L) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (liftProgress > 0.01f || isDropTarget || isInlineRenaming) 2f else 0f)
                        .onGloballyPositioned { coords ->
                            itemCoords = coords
                            if (entry.isDirectory && coords.isAttached) {
                                onFolderBoundsUpdated(entry, coords)
                            }
                        }
                        .graphicsLayer {
                            scaleX = itemScale
                            scaleY = itemScale
                            alpha = itemAlpha
                        }
                        .omniFloatingCardElevation(progress = liftProgress, cornerRadius = 18.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(baseCardBg)
                        .background(floatingCardBase.copy(alpha = 0.56f * liftProgress))
                        .then(
                            if (liftProgress > 0.01f) {
                                Modifier.visionPopoverGlassFinish(
                                    cornerRadius = 18.dp,
                                    alpha = liftProgress * 0.78f
                                )
                            } else Modifier
                        )
                        .omniPressHoldMonitor(
                            key = entry.path,
                            enabled = !selectMode && !isInlineRenaming && !isDraggingSource,
                            onPressedChange = { isRawPressed = it }
                        )
                        .clickable(
                            interactionSource = itemInteraction,
                            indication = null,
                            enabled = !isInlineRenaming,
                            onClick = {
                                if (android.os.SystemClock.uptimeMillis() < suppressClickUntilMs || isLifted) return@clickable
                                if (inlineRenamingPath != null) focusManager.clearFocus()
                                else onClickEntry(entry)
                            }
                        )
                        .pointerInput(entry.path, selectMode, isInlineRenaming) {
                            if (selectMode || isInlineRenaming) return@pointerInput
                            var dragStarted = false
                            var totalDx = 0f
                            var totalDy = 0f
                            var pointerRoot = Offset.Zero
                            detectDragGesturesAfterLongPress(
                                onDragStart = { localOffset ->
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 10_000L
                                    dragStarted = false
                                    totalDx = 0f
                                    totalDy = 0f
                                    val bounds = if (rootCoords != null && rootCoords.isAttached && itemCoords?.isAttached == true) {
                                        rootCoords.localBoundingBoxOf(itemCoords!!, clipBounds = false)
                                    } else null
                                    pointerRoot = (bounds?.topLeft ?: Offset.Zero) + localOffset
                                    onLongPressStart(entry, bounds)
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 10_000L
                                    totalDx += dragAmount.x
                                    totalDy += dragAmount.y
                                    pointerRoot += dragAmount
                                    if (!dragStarted && hypot(totalDx, totalDy) >= dragThresholdPx) {
                                        dragStarted = true
                                        onDragStarted(entry, pointerRoot)
                                    }
                                    if (dragStarted) {
                                        onDragMoved(pointerRoot)
                                    }
                                },
                                onDragEnd = {
                                    // 长按松手后短暂屏蔽 clickable，防止未达拖放阈值时误触发单击进入文件夹
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 380L
                                },
                                onDragCancel = {
                                    // 进入目标文件夹时旧目录项会被销毁并触发 onDragCancel，必须保持拖动状态不放下
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 380L
                                }
                            )
                        }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.BottomCenter,
                        modifier = Modifier.graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                    ) {
                        OmniFileIcon(entry = entry, size = 72.dp, flashAlpha = iconFlashAlpha)
                        if (selectMode) {
                            QuestCheckbox(
                                checked = selected,
                                onCheckedChange = { onClickEntry(entry) },
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                    }

                    if (isInlineRenaming) {
                        InlineFolderNameEditor(
                            initialName = entry.name,
                            isDirectory = entry.isDirectory,
                            centered = true,
                            onCommit = { newName -> onCommitInlineRename(entry, newName) },
                            onCancel = onCancelInlineRename
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            entry.tags.take(3).forEach { tag ->
                                Box(Modifier.size(7.dp).clip(CircleShape).background(tag.color))
                            }
                            Text(
                                text = entry.name,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (!isInlineRenaming) {
                        if (entry.isDirectory) {
                            val dirSubtitle = when {
                                !entry.appDisplayName.isNullOrBlank() -> "${entry.appDisplayName} · ${entry.childCount} 项"
                                entry.isOrphanAppFolder -> "已卸载残留 · ${entry.childCount} 项"
                                else -> "${entry.childCount} 项"
                            }
                            Text(
                                text = dirSubtitle,
                                color = if (entry.isOrphanAppFolder) Color(0xFFFFC166) else VisionTokens.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(
                                text = formatOmniDate(entry.lastModifiedMs),
                                color = VisionTokens.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                            Text(
                                text = formatOmniFileSize(entry.sizeBytes),
                                color = VisionTokens.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        OmniGridScrollIndicator(
            state = gridState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 6.dp)
        )
    }
}

/**
 * 复刻 visionOS Files 新建文件夹/重命名内联输入框（参考图 1）：
 * 默认自动获焦并选中名称（文件夹全选，普通文件仅选扩展名前的主文件名），蓝底选区 + 回车或失焦自动提交重命名。
 */
@Composable
private fun InlineFolderNameEditor(
    initialName: String,
    isDirectory: Boolean = true,
    centered: Boolean,
    onCommit: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    var fieldValue by remember(initialName, isDirectory) {
        val selectionEnd = if (!isDirectory) {
            val dot = initialName.lastIndexOf('.')
            if (dot > 0) dot else initialName.length
        } else {
            initialName.length
        }
        mutableStateOf(
            TextFieldValue(
                text = initialName,
                selection = TextRange(0, selectionEnd)
            )
        )
    }
    val focusRequester = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }

    fun submitOnce() {
        if (submitted) return
        submitted = true
        val cleaned = fieldValue.text.trim()
        if (cleaned.isNotEmpty() && cleaned != initialName) {
            onCommit(cleaned)
        } else {
            onCancel()
        }
    }

    LaunchedEffect(initialName) {
        focusRequester.requestFocus()
    }

    val selectionColors = remember {
        TextSelectionColors(
            handleColor = Color(0xFF3A82F7),
            backgroundColor = Color(0x883A82F7)
        )
    }

    CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
        androidx.compose.foundation.text.BasicTextField(
            value = fieldValue,
            onValueChange = { fieldValue = it },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF3A82F7)),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submitOnce() }),
            modifier = modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        hadFocus = true
                    } else if (hadFocus) {
                        submitOnce()
                    }
                }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyUp) {
                        when (keyEvent.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                submitOnce()
                                true
                            }
                            Key.Escape -> {
                                if (!submitted) {
                                    submitted = true
                                    onCancel()
                                }
                                true
                            }
                            else -> false
                        }
                    } else false
                },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.20f))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart
                ) {
                    inner()
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OmniFilesListView(
    entries: List<OmniFileEntry>,
    selectMode: Boolean,
    selectedPaths: Set<String>,
    liftedPath: String?,
    draggingPath: String?,
    hoveredDropFolderPath: String?,
    dropFlashBright: Boolean,
    inlineRenamingPath: String?,
    topPadding: androidx.compose.ui.unit.Dp,
    rootCoords: LayoutCoordinates?,
    onFolderBoundsUpdated: (OmniFileEntry, LayoutCoordinates?) -> Unit,
    onClickEntry: (OmniFileEntry) -> Unit,
    onCommitInlineRename: (OmniFileEntry, String) -> Unit,
    onCancelInlineRename: () -> Unit,
    onLongPressStart: (OmniFileEntry, Rect?) -> Unit,
    onDragStarted: (OmniFileEntry, Offset) -> Unit,
    onDragMoved: (Offset) -> Unit
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val dragThresholdPx = with(density) { 30.dp.toPx() }

    LaunchedEffect(inlineRenamingPath, entries) {
        val targetPath = inlineRenamingPath ?: return@LaunchedEffect
        val idx = entries.indexOfFirst { it.path == targetPath }
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (inlineRenamingPath != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        focusManager.clearFocus()
                    }
                } else Modifier
            )
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = topPadding, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(entries, key = { it.path }) { entry ->
                val selected = entry.path in selectedPaths
                val isLifted = entry.path == liftedPath
                val isDraggingSource = entry.path == draggingPath
                val isDropTarget = entry.isDirectory && entry.path == hoveredDropFolderPath
                val isInlineRenaming = entry.path == inlineRenamingPath

                val itemInteraction = remember { MutableInteractionSource() }
                var isRawPressed by remember(entry.path) { mutableStateOf(false) }
                var isPressCharging by remember(entry.path) { mutableStateOf(false) }
                LaunchedEffect(isRawPressed, selectMode, isInlineRenaming, isDraggingSource) {
                    if (isRawPressed && !selectMode && !isInlineRenaming && !isDraggingSource) {
                        delay(220L)
                        isPressCharging = true
                    } else {
                        isPressCharging = false
                    }
                }
                val liftTarget = when {
                    isDraggingSource -> 0f
                    isLifted -> 1f
                    isPressCharging -> 0.92f
                    else -> 0f
                }
                val liftProgress by animateFloatAsState(
                    targetValue = liftTarget,
                    animationSpec = when {
                        isLifted -> spring(dampingRatio = 0.84f, stiffness = 400f)
                        isPressCharging -> tween(180, easing = FastOutSlowInEasing)
                        else -> tween(145, easing = FastOutSlowInEasing)
                    },
                    label = "ListItemLift"
                )
                val rowScale = 1f + 0.018f * liftProgress

                val iconScale by animateFloatAsState(
                    targetValue = when {
                        isDropTarget && dropFlashBright -> 1.14f
                        isDropTarget -> 1.05f
                        else -> 1f
                    },
                    animationSpec = tween(if (dropFlashBright) 90 else 130),
                    label = "ListFolderIconScale"
                )
                val iconFlashAlpha by animateFloatAsState(
                    targetValue = when {
                        isDropTarget && dropFlashBright -> 0.56f
                        isDropTarget -> 0.10f
                        else -> 0f
                    },
                    animationSpec = tween(if (dropFlashBright) 90 else 130),
                    label = "ListFolderIconFlash"
                )
                val rowAlpha by animateFloatAsState(
                    targetValue = if (isDraggingSource) 0.34f else 1f,
                    animationSpec = tween(160),
                    label = "ListRowAlpha"
                )
                val rowBg by animateColorAsState(
                    targetValue = when {
                        selected || isInlineRenaming -> Color.White.copy(alpha = 0.14f)
                        else -> Color.Transparent
                    },
                    animationSpec = tween(180),
                    label = "ListRowBg"
                )

                if (entry.isDirectory) {
                    DisposableEffect(entry.path, onFolderBoundsUpdated) {
                        onDispose { onFolderBoundsUpdated(entry, null) }
                    }
                }

                val floatingCardBase = rememberVisionFloatingCardBaseColor()
                var itemCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                var suppressClickUntilMs by remember(entry.path) { mutableStateOf(0L) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (liftProgress > 0.01f) 2f else 0f)
                        .onGloballyPositioned { coords ->
                            itemCoords = coords
                            if (entry.isDirectory && coords.isAttached) {
                                onFolderBoundsUpdated(entry, coords)
                            }
                        }
                        .graphicsLayer {
                            scaleX = rowScale
                            scaleY = rowScale
                            alpha = rowAlpha
                        }
                        .omniFloatingCardElevation(progress = liftProgress, cornerRadius = 14.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(rowBg)
                        .background(floatingCardBase.copy(alpha = 0.52f * liftProgress))
                        .then(
                            if (liftProgress > 0.01f) {
                                Modifier.visionPopoverGlassFinish(
                                    cornerRadius = 14.dp,
                                    alpha = liftProgress * 0.72f
                                )
                            } else Modifier
                        )
                        .omniPressHoldMonitor(
                            key = entry.path,
                            enabled = !selectMode && !isInlineRenaming && !isDraggingSource,
                            onPressedChange = { isRawPressed = it }
                        )
                        .clickable(
                            interactionSource = itemInteraction,
                            indication = null,
                            enabled = !isInlineRenaming,
                            onClick = {
                                if (android.os.SystemClock.uptimeMillis() < suppressClickUntilMs || isLifted) return@clickable
                                if (inlineRenamingPath != null) focusManager.clearFocus()
                                else onClickEntry(entry)
                            }
                        )
                        .pointerInput(entry.path, selectMode, isInlineRenaming) {
                            if (selectMode || isInlineRenaming) return@pointerInput
                            var dragStarted = false
                            var totalDx = 0f
                            var totalDy = 0f
                            var pointerRoot = Offset.Zero
                            detectDragGesturesAfterLongPress(
                                onDragStart = { localOffset ->
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 10_000L
                                    dragStarted = false
                                    totalDx = 0f
                                    totalDy = 0f
                                    val bounds = if (rootCoords != null && rootCoords.isAttached && itemCoords?.isAttached == true) {
                                        rootCoords.localBoundingBoxOf(itemCoords!!, clipBounds = false)
                                    } else null
                                    pointerRoot = (bounds?.topLeft ?: Offset.Zero) + localOffset
                                    onLongPressStart(entry, bounds)
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 10_000L
                                    totalDx += dragAmount.x
                                    totalDy += dragAmount.y
                                    pointerRoot += dragAmount
                                    if (!dragStarted && hypot(totalDx, totalDy) >= dragThresholdPx) {
                                        dragStarted = true
                                        onDragStarted(entry, pointerRoot)
                                    }
                                    if (dragStarted) {
                                        onDragMoved(pointerRoot)
                                    }
                                },
                                onDragEnd = {
                                    // 长按松手后短暂屏蔽 clickable，防止未达拖放阈值时误触发单击进入文件夹
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 380L
                                },
                                onDragCancel = {
                                    // 进入目标文件夹时旧目录项会被销毁并触发 onDragCancel，必须保持拖动状态不放下
                                    suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 380L
                                }
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectMode) {
                        QuestCheckbox(
                            checked = selected,
                            onCheckedChange = { onClickEntry(entry) }
                        )
                    }
                    Box(
                        modifier = Modifier.graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                    ) {
                        OmniFileIcon(entry = entry, size = 34.dp, flashAlpha = iconFlashAlpha)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (isInlineRenaming) {
                            InlineFolderNameEditor(
                                initialName = entry.name,
                                isDirectory = entry.isDirectory,
                                centered = false,
                                onCommit = { newName -> onCommitInlineRename(entry, newName) },
                                onCancel = onCancelInlineRename
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = entry.name,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                entry.tags.take(3).forEach { tag ->
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(tag.color))
                                }
                            }
                        }
                        val listSubtitle = when {
                            !entry.appDisplayName.isNullOrBlank() ->
                                "${entry.appDisplayName} · ${formatOmniDate(entry.lastModifiedMs)} · ${entry.kindLabel}"
                            entry.isOrphanAppFolder ->
                                "已卸载残留 · ${formatOmniDate(entry.lastModifiedMs)} · ${entry.kindLabel}"
                            else ->
                                "${formatOmniDate(entry.lastModifiedMs)} · ${entry.kindLabel}"
                        }
                        Text(
                            text = listSubtitle,
                            color = if (entry.isOrphanAppFolder) Color(0xFFFFC166) else VisionTokens.TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (entry.isDirectory) "${entry.childCount} 项" else formatOmniFileSize(entry.sizeBytes),
                        color = VisionTokens.TextSecondary,
                        fontSize = 13.sp
                    )
                }
                QuestSeparator()
            }
        }

        OmniListScrollIndicator(
            state = listState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 6.dp)
        )
    }
}

/**
 * 复刻 QuestUI QuestScrollIndicator 与 visionOS 右侧胶囊滚动条（仅在滚动/悬停/拖拽时渐显，支持拖拽滚动）。
 */
@Composable
private fun OmniGridScrollIndicator(
    state: LazyGridState,
    modifier: Modifier = Modifier
) {
    val layoutInfo = state.layoutInfo
    val total = layoutInfo.totalItemsCount
    val visible = layoutInfo.visibleItemsInfo
    val canScroll = total > 0 && visible.isNotEmpty() && (state.canScrollForward || state.canScrollBackward)
    val fraction = if (!canScroll) 0f else {
        val maxFirst = (total - visible.size).coerceAtLeast(1)
        (state.firstVisibleItemIndex.toFloat() / maxFirst.toFloat()).coerceIn(0f, 1f)
    }
    val thumbFraction = if (!canScroll) 0f else (visible.size.toFloat() / total.toFloat()).coerceIn(0.14f, 0.72f)
    val scope = rememberCoroutineScope()

    OmniVisionScrollIndicatorTrack(
        available = canScroll,
        isScrolling = state.isScrollInProgress,
        fraction = fraction,
        thumbFraction = thumbFraction,
        onDragDelta = { deltaPx, travelPx ->
            val avgItemHeight = visible.firstOrNull()?.size?.height?.takeIf { it > 0 } ?: 160
            val rows = (total / (visible.size.coerceAtLeast(1).toFloat() / 3f)).coerceAtLeast(1f)
            val totalScrollPx = (rows * avgItemHeight).coerceAtLeast(travelPx)
            scope.launch { state.scrollBy(deltaPx / travelPx * totalScrollPx) }
        },
        modifier = modifier
    )
}

@Composable
private fun OmniListScrollIndicator(
    state: LazyListState,
    modifier: Modifier = Modifier
) {
    val layoutInfo = state.layoutInfo
    val total = layoutInfo.totalItemsCount
    val visible = layoutInfo.visibleItemsInfo
    val canScroll = total > 0 && visible.isNotEmpty() && (state.canScrollForward || state.canScrollBackward)
    val fraction = if (!canScroll) 0f else {
        val maxFirst = (total - visible.size).coerceAtLeast(1)
        (state.firstVisibleItemIndex.toFloat() / maxFirst.toFloat()).coerceIn(0f, 1f)
    }
    val thumbFraction = if (!canScroll) 0f else (visible.size.toFloat() / total.toFloat()).coerceIn(0.14f, 0.72f)
    val scope = rememberCoroutineScope()

    OmniVisionScrollIndicatorTrack(
        available = canScroll,
        isScrolling = state.isScrollInProgress,
        fraction = fraction,
        thumbFraction = thumbFraction,
        onDragDelta = { deltaPx, travelPx ->
            val avgItemHeight = visible.firstOrNull()?.size?.takeIf { it > 0 } ?: 64
            val totalScrollPx = (total * avgItemHeight).toFloat().coerceAtLeast(travelPx)
            scope.launch { state.scrollBy(deltaPx / travelPx * totalScrollPx) }
        },
        modifier = modifier
    )
}

@Composable
private fun OmniVisionScrollIndicatorTrack(
    available: Boolean,
    isScrolling: Boolean,
    fraction: Float,
    thumbFraction: Float,
    onDragDelta: (deltaPx: Float, travelPx: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val dragged by interactions.collectIsDraggedAsState()
    var recentlyScrolled by remember { mutableStateOf(false) }

    LaunchedEffect(isScrolling) {
        if (isScrolling) {
            recentlyScrolled = true
        } else {
            delay(900L)
            recentlyScrolled = false
        }
    }

    val visibleAlpha by animateFloatAsState(
        targetValue = if (available && (isScrolling || recentlyScrolled || hovered || dragged)) 1f else 0f,
        animationSpec = tween(durationMillis = if (isScrolling || hovered || dragged) 120 else 320),
        label = "ScrollIndicatorAlpha"
    )

    // 复刻截图与 visionOS 规范：固定短胶囊轨道（116.dp 高），垂直居中在面板右侧中间
    Box(
        modifier = modifier
            .width(16.dp)
            .height(116.dp)
            .alpha(visibleAlpha)
    ) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val trackHeightPx = with(density) { 116.dp.toPx() }
        val innerPadPx = with(density) { 4.dp.toPx() }
        val usableTrack = (trackHeightPx - innerPadPx * 2f).coerceAtLeast(1f)
        val thumbHeightPx = (usableTrack * thumbFraction).coerceIn(
            with(density) { 34.dp.toPx() },
            usableTrack * 0.82f
        )
        val travel = (usableTrack - thumbHeightPx).coerceAtLeast(1f)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .hoverable(interactions, available)
                .draggable(
                    state = rememberDraggableState { delta ->
                        if (available) onDragDelta(delta, travel)
                    },
                    orientation = Orientation.Vertical,
                    enabled = available,
                    interactionSource = interactions
                )
        ) {
            if (!available) return@Canvas
            val outerWidth = (if (dragged) 13.dp else if (hovered) 11.dp else 10.dp).toPx()
            val innerWidth = (if (dragged) 7.dp else if (hovered) 6.dp else 5.dp).toPx()
            val thumbTop = innerPadPx + fraction * travel

            // 外层短胶囊半透明轨道（居中一小块）
            drawRoundRect(
                color = Color.White.copy(alpha = if (dragged || hovered) 0.28f else 0.20f),
                topLeft = Offset((size.width - outerWidth) / 2f, 0f),
                size = Size(outerWidth, size.height),
                cornerRadius = CornerRadius(outerWidth / 2f)
            )
            // 内层亮白滑块（在短胶囊内上下滑动）
            drawRoundRect(
                color = Color.White.copy(alpha = if (dragged) 0.94f else if (hovered) 0.82f else 0.68f),
                topLeft = Offset((size.width - innerWidth) / 2f, thumbTop),
                size = Size(innerWidth, thumbHeightPx),
                cornerRadius = CornerRadius(innerWidth / 2f)
            )
        }
    }
}

@Composable
private fun OmniFilesColumnsView(
    rootEntries: List<OmniFileEntry>,
    controller: OmniFilesController,
    liftedPath: String?,
    draggingPath: String?,
    hoveredDropFolderPath: String?,
    dropFlashBright: Boolean,
    inlineRenamingPath: String?,
    topPadding: androidx.compose.ui.unit.Dp,
    rootCoords: LayoutCoordinates?,
    onFolderBoundsUpdated: (OmniFileEntry, LayoutCoordinates?) -> Unit,
    onOpenFile: (OmniFileEntry) -> Unit,
    onCommitInlineRename: (OmniFileEntry, String) -> Unit,
    onCancelInlineRename: () -> Unit,
    onMoreActions: (OmniFileEntry, Rect?) -> Unit,
    onDragStarted: (OmniFileEntry, Offset) -> Unit,
    onDragMoved: (Offset) -> Unit
) {
    var selectedChain by remember(rootEntries) { mutableStateOf<List<OmniFileEntry>>(emptyList()) }
    var columnRefreshKey by remember { mutableStateOf(0) }
    val scroll = rememberScrollState()

    // 拖拽落盘结束后刷新已展开子列，确保跨列移动后立即同步显示
    var wasDragging by remember { mutableStateOf(false) }
    LaunchedEffect(draggingPath) {
        if (wasDragging && draggingPath == null) {
            delay(180L)
            columnRefreshKey++
        }
        wasDragging = draggingPath != null
    }

    val commitAndRefresh: (OmniFileEntry, String) -> Unit = { entry, newName ->
        onCommitInlineRename(entry, newName)
        columnRefreshKey++
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .horizontalScroll(scroll)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        // 第 1 列：当前位置根列表
        ColumnPane(
            entries = rootEntries,
            selectedPath = selectedChain.firstOrNull()?.path,
            liftedPath = liftedPath,
            draggingPath = draggingPath,
            hoveredDropFolderPath = hoveredDropFolderPath,
            dropFlashBright = dropFlashBright,
            inlineRenamingPath = inlineRenamingPath,
            topPadding = topPadding,
            rootCoords = rootCoords,
            onFolderBoundsUpdated = onFolderBoundsUpdated,
            onSelect = { entry -> selectedChain = listOf(entry) },
            onCommitInlineRename = commitAndRefresh,
            onCancelInlineRename = onCancelInlineRename,
            onLongPressStart = onMoreActions,
            onDragStarted = onDragStarted,
            onDragMoved = onDragMoved
        )

        // 后续展开列
        selectedChain.forEachIndexed { depth, chosen ->
            if (chosen.isDirectory) {
                val children by key(chosen.path) {
                    produceState<List<OmniFileEntry>>(emptyList(), columnRefreshKey, rootEntries) {
                        value = controller.listDirectoryEntries(chosen.path)
                    }
                }
                ColumnPane(
                    entries = children,
                    selectedPath = selectedChain.getOrNull(depth + 1)?.path,
                    liftedPath = liftedPath,
                    draggingPath = draggingPath,
                    hoveredDropFolderPath = hoveredDropFolderPath,
                    dropFlashBright = dropFlashBright,
                    inlineRenamingPath = inlineRenamingPath,
                    topPadding = topPadding,
                    rootCoords = rootCoords,
                    onFolderBoundsUpdated = onFolderBoundsUpdated,
                    onSelect = { child ->
                        selectedChain = selectedChain.take(depth + 1) + child
                    },
                    onCommitInlineRename = commitAndRefresh,
                    onCancelInlineRename = onCancelInlineRename,
                    onLongPressStart = onMoreActions,
                    onDragStarted = onDragStarted,
                    onDragMoved = onDragMoved
                )
            } else {
                // 最右栏：文件详情预览栏（Finder Columns Preview）
                Column(
                    modifier = Modifier
                        .width(280.dp)
                        .fillMaxHeight()
                        .padding(start = 18.dp, end = 18.dp, top = topPadding + 10.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmniFileIcon(entry = chosen, size = 110.dp)
                    Text(
                        text = chosen.name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${chosen.kindLabel} · ${formatOmniFileSize(chosen.sizeBytes)}",
                        color = VisionTokens.TextSecondary,
                        fontSize = 12.sp
                    )
                    QuestSeparator()
                    InfoLine("修改时间", formatOmniDate(chosen.lastModifiedMs))
                    InfoLine("路径", chosen.path)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuestButton(
                            label = if (chosen.isApkPackage) "安装" else "打开",
                            size = QuestButtonSize.Small,
                            buttonShape = QuestButtonShape.Pill,
                            onClick = { onOpenFile(chosen) }
                        )
                        QuestButton(
                            label = "更多操作",
                            size = QuestButtonSize.Small,
                            buttonShape = QuestButtonShape.Pill,
                            onClick = { onMoreActions(chosen, null) }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnPane(
    entries: List<OmniFileEntry>,
    selectedPath: String?,
    liftedPath: String?,
    draggingPath: String?,
    hoveredDropFolderPath: String?,
    dropFlashBright: Boolean,
    inlineRenamingPath: String?,
    topPadding: androidx.compose.ui.unit.Dp,
    rootCoords: LayoutCoordinates?,
    onFolderBoundsUpdated: (OmniFileEntry, LayoutCoordinates?) -> Unit,
    onSelect: (OmniFileEntry) -> Unit,
    onCommitInlineRename: (OmniFileEntry, String) -> Unit,
    onCancelInlineRename: () -> Unit,
    onLongPressStart: (OmniFileEntry, Rect?) -> Unit,
    onDragStarted: (OmniFileEntry, Offset) -> Unit,
    onDragMoved: (Offset) -> Unit
) {
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val dragThresholdPx = with(density) { 30.dp.toPx() }
    LazyColumn(
        modifier = Modifier
            .width(250.dp)
            .fillMaxHeight()
            .padding(horizontal = 6.dp),
        contentPadding = PaddingValues(top = topPadding, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items(entries, key = { it.path }) { entry ->
            val selected = entry.path == selectedPath
            val isLifted = entry.path == liftedPath
            val isDraggingSource = entry.path == draggingPath
            val isDropTarget = entry.isDirectory && entry.path == hoveredDropFolderPath
            val isInlineRenaming = entry.path == inlineRenamingPath

            val itemInteraction = remember { MutableInteractionSource() }
            var isRawPressed by remember(entry.path) { mutableStateOf(false) }
            var isPressCharging by remember(entry.path) { mutableStateOf(false) }
            LaunchedEffect(isRawPressed, isInlineRenaming, isDraggingSource) {
                if (isRawPressed && !isInlineRenaming && !isDraggingSource) {
                    delay(220L)
                    isPressCharging = true
                } else {
                    isPressCharging = false
                }
            }
            val liftTarget = when {
                isDraggingSource -> 0f
                isLifted -> 1f
                isPressCharging -> 0.92f
                else -> 0f
            }
            val liftProgress by animateFloatAsState(
                targetValue = liftTarget,
                animationSpec = when {
                    isLifted -> spring(dampingRatio = 0.84f, stiffness = 400f)
                    isPressCharging -> tween(180, easing = FastOutSlowInEasing)
                    else -> tween(145, easing = FastOutSlowInEasing)
                },
                label = "ColItemLift"
            )
            val rowScale = 1f + 0.02f * liftProgress

            val iconScale by animateFloatAsState(
                targetValue = when {
                    isDropTarget && dropFlashBright -> 1.16f
                    isDropTarget -> 1.06f
                    else -> 1f
                },
                animationSpec = tween(if (dropFlashBright) 90 else 130),
                label = "ColFolderIconScale"
            )
            val iconFlashAlpha by animateFloatAsState(
                targetValue = when {
                    isDropTarget && dropFlashBright -> 0.56f
                    isDropTarget -> 0.10f
                    else -> 0f
                },
                animationSpec = tween(if (dropFlashBright) 90 else 130),
                label = "ColFolderIconFlash"
            )
            val rowAlpha by animateFloatAsState(
                targetValue = if (isDraggingSource) 0.34f else 1f,
                animationSpec = tween(160),
                label = "ColRowAlpha"
            )
            val rowBg by animateColorAsState(
                targetValue = when {
                    selected || isInlineRenaming -> Color.White.copy(alpha = 0.16f)
                    else -> Color.Transparent
                },
                animationSpec = tween(180),
                label = "ColRowBg"
            )

            if (entry.isDirectory) {
                DisposableEffect(entry.path, onFolderBoundsUpdated) {
                    onDispose { onFolderBoundsUpdated(entry, null) }
                }
            }

            val floatingCardBase = rememberVisionFloatingCardBaseColor()
            var itemCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
            var suppressClickUntilMs by remember(entry.path) { mutableStateOf(0L) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(if (liftProgress > 0.01f) 2f else 0f)
                    .onGloballyPositioned { coords ->
                        itemCoords = coords
                        if (entry.isDirectory && coords.isAttached) {
                            onFolderBoundsUpdated(entry, coords)
                        }
                    }
                    .graphicsLayer {
                        scaleX = rowScale
                        scaleY = rowScale
                        alpha = rowAlpha
                    }
                    .omniFloatingCardElevation(progress = liftProgress, cornerRadius = 10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(rowBg)
                    .background(floatingCardBase.copy(alpha = 0.52f * liftProgress))
                    .then(
                        if (liftProgress > 0.01f) {
                            Modifier.visionPopoverGlassFinish(
                                cornerRadius = 10.dp,
                                alpha = liftProgress * 0.72f
                            )
                        } else Modifier
                    )
                    .omniPressHoldMonitor(
                        key = entry.path,
                        enabled = !isInlineRenaming && !isDraggingSource,
                        onPressedChange = { isRawPressed = it }
                    )
                    .clickable(
                        interactionSource = itemInteraction,
                        indication = null,
                        enabled = !isInlineRenaming,
                        onClick = {
                            if (android.os.SystemClock.uptimeMillis() < suppressClickUntilMs || isLifted) return@clickable
                            if (inlineRenamingPath != null) focusManager.clearFocus()
                            else onSelect(entry)
                        }
                    )
                    .pointerInput(entry.path, isInlineRenaming) {
                        if (isInlineRenaming) return@pointerInput
                        var dragStarted = false
                        var totalDx = 0f
                        var totalDy = 0f
                        var pointerRoot = Offset.Zero
                        detectDragGesturesAfterLongPress(
                            onDragStart = { localOffset ->
                                suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 10_000L
                                dragStarted = false
                                totalDx = 0f
                                totalDy = 0f
                                val bounds = if (rootCoords != null && rootCoords.isAttached && itemCoords?.isAttached == true) {
                                    rootCoords.localBoundingBoxOf(itemCoords!!, clipBounds = false)
                                } else null
                                pointerRoot = (bounds?.topLeft ?: Offset.Zero) + localOffset
                                onLongPressStart(entry, bounds)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 10_000L
                                totalDx += dragAmount.x
                                totalDy += dragAmount.y
                                pointerRoot += dragAmount
                                if (!dragStarted && hypot(totalDx, totalDy) >= dragThresholdPx) {
                                    dragStarted = true
                                    onDragStarted(entry, pointerRoot)
                                }
                                if (dragStarted) {
                                    onDragMoved(pointerRoot)
                                }
                            },
                            onDragEnd = {
                                // 长按松手后短暂屏蔽 clickable，防止未达拖放阈值时误触发单击选中
                                suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 380L
                            },
                            onDragCancel = {
                                // 进入目标文件夹时旧目录项会被销毁并触发 onDragCancel，必须保持拖动状态不放下
                                suppressClickUntilMs = android.os.SystemClock.uptimeMillis() + 380L
                            }
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier.graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    }
                ) {
                    OmniFileIcon(entry = entry, size = 24.dp, flashAlpha = iconFlashAlpha)
                }
                if (isInlineRenaming) {
                    InlineFolderNameEditor(
                        initialName = entry.name,
                        isDirectory = entry.isDirectory,
                        centered = false,
                        onCommit = { newName -> onCommitInlineRename(entry, newName) },
                        onCancel = onCancelInlineRename,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Text(
                        text = entry.name,
                        color = Color.White,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (entry.isDirectory) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.5f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(1.dp)
            .background(Color.White.copy(alpha = 0.08f))
    )
}

@Composable
private fun OmniFilesBottomBar(
    itemCount: Int,
    isTrash: Boolean,
    selectMode: Boolean,
    selectedPaths: Set<String>,
    clipboard: OmniFileClipboard?,
    canPasteHere: Boolean,
    onCopySelected: () -> Unit,
    onMoveSelected: () -> Unit,
    onTagSelected: () -> Unit,
    onZipSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onRestoreSelected: () -> Unit,
    onPasteHere: () -> Unit,
    onCancelClipboard: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            clipboard != null -> {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black.copy(alpha = 0.36f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (clipboard.isMove) "准备移动 ${clipboard.paths.size} 项" else "已复制 ${clipboard.paths.size} 项",
                        color = VisionTokens.TextSecondary,
                        fontSize = 12.sp
                    )
                    if (canPasteHere) {
                        BottomPillAction(Icons.Rounded.ContentPaste, if (clipboard.isMove) "移动到此处" else "粘贴到此处", onPasteHere, tint = VisionAccentBlue)
                    }
                    BottomPillAction(Icons.Rounded.Close, "取消", onCancelClipboard)
                }
            }

            else -> {
                Text(
                    text = "$itemCount 项",
                    color = Color.White.copy(alpha = 0.70f),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun BottomPillAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = Color.White
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
        Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(label, color = VisionTokens.TextSecondary, fontSize = 13.sp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = Color.White,
            fontSize = 13.sp,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * 非消费式按下蓄力监听（PointerEventPass.Initial）：
 * 绕开 LazyGrid/LazyColumn 内 clickable 默认 100ms 滚动防抖延迟，
 * 让长按卡片在按下 55ms 后即可顺滑拔起蓄力，且完全不干扰列表滚动、点击或长按拖放。
 */
private fun Modifier.omniPressHoldMonitor(
    key: Any,
    enabled: Boolean,
    onPressedChange: (Boolean) -> Unit
): Modifier = this.pointerInput(key, enabled) {
    if (!enabled) {
        onPressedChange(false)
        return@pointerInput
    }
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val downChange = event.changes.firstOrNull { it.pressed }
            if (downChange != null) {
                val downPos = downChange.position
                val slop = viewConfiguration.touchSlop * 1.5f
                onPressedChange(true)
                while (true) {
                    val next = awaitPointerEvent(PointerEventPass.Initial)
                    val cur = next.changes.firstOrNull { it.pressed }
                    if (cur == null || next.type == PointerEventType.Release) {
                        onPressedChange(false)
                        break
                    }
                    if ((cur.position - downPos).getDistance() > slop) {
                        onPressedChange(false)
                        break
                    }
                }
            }
        }
    }
}

private fun Modifier.omniFloatingCardElevation(
    progress: Float,
    cornerRadius: androidx.compose.ui.unit.Dp
): Modifier = if (progress <= 0.01f) this else this.drawBehind {
    val a = progress.coerceIn(0f, 1f)
    val r = cornerRadius.toPx()
    val outline = Path().apply {
        addRoundRect(RoundRect(0f, 0f, size.width, size.height, r, r))
    }
    val ambientBlurPx = (20.dp.toPx() * (0.4f + 0.6f * a)).coerceAtLeast(1f)
    val ambientOffsetY = 6.dp.toPx() * a
    val ambientPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = Color.Black.copy(alpha = 0.32f * a).toArgb()
        maskFilter = BlurMaskFilter(ambientBlurPx, BlurMaskFilter.Blur.NORMAL)
    }
    val contactBlurPx = (6.dp.toPx() * (0.5f + 0.5f * a)).coerceAtLeast(1f)
    val contactOffsetY = 2.dp.toPx() * a
    val contactPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = Color.Black.copy(alpha = 0.22f * a).toArgb()
        maskFilter = BlurMaskFilter(contactBlurPx, BlurMaskFilter.Blur.NORMAL)
    }
    clipPath(outline, ClipOp.Difference) {
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRoundRect(
                RectF(0f, ambientOffsetY, size.width, size.height + ambientOffsetY),
                r,
                r,
                ambientPaint
            )
            canvas.nativeCanvas.drawRoundRect(
                RectF(0f, contactOffsetY, size.width, size.height + contactOffsetY),
                r,
                r,
                contactPaint
            )
        }
    }
}

@Composable
private fun Modifier.visionModalGlass(
    hazeState: HazeState,
    cornerRadius: androidx.compose.ui.unit.Dp = 32.dp
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    val modalHazeStyle = rememberVisionPopoverHazeStyle()
    return this
        .drawBehind {
            val r = cornerRadius.toPx()
            drawRoundRect(
                color = Color.Black,
                cornerRadius = CornerRadius(r, r),
                blendMode = BlendMode.DstOut
            )
            val outline = Path().apply {
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, r, r))
            }
            val ambientBlurPx = 42.dp.toPx()
            val ambientOffsetY = 14.dp.toPx()
            val ambientPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.Black.copy(alpha = 0.34f).toArgb()
                maskFilter = BlurMaskFilter(ambientBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
            val contactBlurPx = 10.dp.toPx()
            val contactOffsetY = 3.dp.toPx()
            val contactPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.Black.copy(alpha = 0.24f).toArgb()
                maskFilter = BlurMaskFilter(contactBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
            clipPath(outline, ClipOp.Difference) {
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawRoundRect(
                        RectF(0f, ambientOffsetY, size.width, size.height + ambientOffsetY),
                        r,
                        r,
                        ambientPaint
                    )
                    canvas.nativeCanvas.drawRoundRect(
                        RectF(0f, contactOffsetY, size.width, size.height + contactOffsetY),
                        r,
                        r,
                        contactPaint
                    )
                }
            }
        }
        .clip(shape)
        .hazeEffect(
            state = hazeState,
            style = modalHazeStyle
        )
        .visionPopoverGlassFinish(cornerRadius = cornerRadius, alpha = 1f)
}

/**
 * 复刻 visionOS Files 的 Get Info（简介）悬浮面板（参考图 2 & 图 3）：
 * - 无色玻璃 Haze 背景 + 柔和外侧阴影
 * - 顶部固定「× + 简介」标题栏 + Haze 顶部渐进式模糊（内容向上滚动至标题栏下方时自然虚化）
 * - 大图标/缩略图预览、文件名、类型与大小、蓝色「打开」胶囊按钮、「信息」分组键值表与「标签」区
 */
@Composable
private fun OmniFileInfoSheet(
    entry: OmniFileEntry,
    windowHaze: HazeState,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onOpenWhere: () -> Unit,
    onCopyPath: () -> Unit,
    onEditTags: () -> Unit
) {
    val infoHaze = remember { HazeState() }
    val topBlurHeight = 72.dp
    val prettyWhere = remember(entry.path) {
        val rel = entry.path
            .removePrefix("/storage/emulated/0")
            .removePrefix("/")
        val parts = rel.split("/").filter { it.isNotBlank() }.dropLast(1)
        if (parts.isEmpty()) "我的 Quest"
        else "我的 Quest  ›  " + parts.joinToString("  ›  ")
    }

    Box(
        modifier = Modifier
            .width(396.dp)
            .heightIn(max = 560.dp)
            .visionModalGlass(windowHaze, cornerRadius = 32.dp)
    ) {
        // 内部 Offscreen 层：滚动内容 + 顶部渐进式模糊（避免重影）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hazeSource(infoHaze)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 76.dp, bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 大预览图/图标
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    OmniFileIcon(entry = entry, size = 128.dp)
                }

                // 文件名 + 类型与大小 + 蓝色「打开」胶囊按钮
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = entry.name,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${entry.kindLabel} - ${if (entry.isDirectory) "${entry.childCount} 项" else formatOmniFileSize(entry.sizeBytes)}",
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0A84FF))
                            .clickable(role = Role.Button, onClick = onOpen)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (entry.isApkPackage) "安装" else "打开",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Information（信息）分区
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "信息",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    InfoSheetRow("种类", entry.kindLabel)
                    InfoSheetDivider()
                    InfoSheetRow("大小", if (entry.isDirectory) "${entry.childCount} 项" else formatOmniFileSize(entry.sizeBytes))
                    InfoSheetDivider()
                    InfoSheetRow("修改时间", formatOmniDate(entry.lastModifiedMs))
                    InfoSheetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Text("位置", color = Color.White.copy(alpha = 0.62f), fontSize = 14.sp)
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = prettyWhere,
                            color = Color(0xFF33A1FF),
                            fontSize = 14.sp,
                            textAlign = TextAlign.End,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onOpenWhere)
                        )
                    }
                    InfoSheetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onCopyPath)
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("完整路径", color = Color.White.copy(alpha = 0.62f), fontSize = 14.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = entry.path,
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 12.sp,
                            textAlign = TextAlign.End,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Tags（标签）分区（参考图 3 底部）
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "标签",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.18f))
                                .clickable(role = Role.Button, onClick = onEditTags)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("添加标签", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (entry.tags.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            entry.tags.forEach { tag ->
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(tag.color))
                                    Text(tag.label, color = Color.White, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 顶部渐进式模糊：先 DstOut 擦除再以 Haze 渐进模糊无缝替换
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topBlurHeight)
                    .drawBehind {
                        drawRect(color = Color.Black, blendMode = BlendMode.DstOut)
                    }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topBlurHeight)
                    .hazeEffect(
                        state = infoHaze,
                        style = HazeStyle(
                            backgroundColor = Color.Transparent,
                            tint = HazeTint(Color.Transparent),
                            blurRadius = 14.dp,
                            noiseFactor = 0f
                        )
                    ) {
                        progressive = HazeProgressive.verticalGradient(
                            startIntensity = 1f,
                            endIntensity = 0f
                        )
                    }
            )
        }

        // 顶部固定「× + 简介」标题栏浮于渐进模糊层之上
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            OmniGlassCircleButton(
                onClick = onClose,
                hazeState = infoHaze,
                contentDescription = "关闭",
                modifier = Modifier.align(Alignment.CenterStart).size(38.dp)
            ) { tint ->
                Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Text(
                text = "简介",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

@Composable
private fun InfoSheetRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White.copy(alpha = 0.62f), fontSize = 14.sp)
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.96f),
            fontSize = 14.sp,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InfoSheetDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.10f))
    )
}

private fun openAllFilesPermission(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
