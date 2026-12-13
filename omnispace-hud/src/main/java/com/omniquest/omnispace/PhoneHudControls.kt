package com.omniquest.omnispace

import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.OmniVisionMenuSurface
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhonelinkOff
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.core.model.SpatialAppContract as Spatial

/** Snapshot of the host-side OmniLink session, pushed through [Spatial.STATE]. */
internal data class PhoneHudState(
    val screenOff: Boolean = false,
    val muted: Boolean = false,
    val audio: Boolean = false,
    val singleApp: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val dpi: Int = 0,
    val codec: String = "",
) {
    companion object {
        fun from(data: Bundle) = PhoneHudState(
            screenOff = data.getBoolean(Spatial.SCREEN_OFF),
            muted = data.getBoolean(Spatial.MUTED),
            audio = data.getBoolean(Spatial.AUDIO),
            singleApp = data.getBoolean(Spatial.SINGLE_APP),
            width = data.getInt(Spatial.WIDTH),
            height = data.getInt(Spatial.HEIGHT),
            fps = data.getInt(Spatial.FPS),
            dpi = data.getInt(Spatial.DPI),
            codec = data.getString(Spatial.CODEC).orEmpty(),
        )
    }
}

private val ToolbarColor = Color(0xF024201D)
private val SlotWidth = 52.dp

/** Same item set and order as the 2D OmniLink ornament toolbar (PhoneAppWindowActivity). */
@Composable
internal fun PhoneHudToolbar(
    state: PhoneHudState,
    moreExpanded: Boolean,
    onCommand: (String) -> Unit,
    onToggleMore: () -> Unit,
) {
    val items = buildList<Triple<ImageVector, String, () -> Unit>> {
        add(Triple(Icons.AutoMirrored.Rounded.ArrowBack, "返回") { onCommand(Spatial.CMD_BACK) })
        if (!state.singleApp) {
            add(Triple(Icons.Rounded.Home, "主页") { onCommand(Spatial.CMD_HOME) })
            add(Triple(Icons.Rounded.CropSquare, "最近") { onCommand(Spatial.CMD_RECENTS) })
        } else {
            add(Triple(Icons.Rounded.Tune, "DPI") { onToggleMore() })
        }
        add(Triple(Icons.Rounded.MoreHoriz, "更多") { onToggleMore() })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .width((items.size * 52 + 24).dp)
                .height(56.dp)
                .clip(CircleShape)
                .background(ToolbarColor)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, (icon, label, action) ->
                val isMore = index == items.lastIndex
                HudSelectionItem(selected = isMore && moreExpanded, label = label, onClick = action) { active ->
                    Icon(icon, label, tint = if (active) Color.White else Color(0xEBFFFFFF), modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
private fun HudSelectionItem(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    content: @Composable (Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        pressed -> Color(0x40FFFFFF)
        selected -> Color(0x33FFFFFF)
        hovered -> Color(0x1FFFFFFF)
        else -> Color.Transparent
    }
    Box(
        Modifier
            .width(SlotWidth)
            .height(48.dp)
            .clip(CircleShape)
            .background(fill)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content(selected || hovered || pressed) }
}

private data class HudTile(
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * MR counterpart of the 2D "更多" quick-control menu. Items that open separate 2D host windows
 * (截屏/录屏/文件管理/ADB 终端/输入文字) are omitted because they would pull the user out of MR.
 */
@Composable
internal fun PhoneHudMoreMenu(
    state: PhoneHudState,
    onCommand: (String, Int) -> Unit,
    onClose: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tiles = buildList {
        add(HudTile(Icons.Rounded.PhonelinkOff, if (state.screenOff) "点亮手机屏" else "关闭手机屏", state.screenOff) {
            onCommand(Spatial.CMD_SCREEN_POWER, 0)
        })
        if (state.audio) {
            add(HudTile(
                if (state.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                if (state.muted) "取消静音" else "静音", state.muted,
            ) { onCommand(Spatial.CMD_MUTE, 0) })
        }
        if (!state.singleApp) {
            add(HudTile(Icons.Rounded.ScreenRotation, "旋转屏幕") { onCommand(Spatial.CMD_ROTATE, 0); onDismiss() })
            add(HudTile(Icons.Rounded.Notifications, "通知栏") { onCommand(Spatial.CMD_NOTIFICATIONS, 0); onDismiss() })
        }
        add(HudTile(Icons.Rounded.Settings, "快捷设置") { onCommand(Spatial.CMD_SETTINGS, 0); onDismiss() })
    }
    OmniVisionMenuSurface(
        modifier = Modifier.fillMaxSize(),
        drawOwnBackdrop = false
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("快捷控制", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "${state.width}×${state.height} · ${state.fps} FPS · ${state.codec}",
                color = Color(0xB3FFFFFF), fontSize = 11.sp, maxLines = 1,
            )
        }
        if (state.singleApp) {
            Text("虚拟屏 DPI（当前 ${state.dpi}）", color = Color(0xD9FFFFFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(120, 160, 200, 260, 320).forEach { dpi ->
                    val selected = dpi == state.dpi
                    Box(
                        Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (selected) Color(0x383B82F6) else Color(0x18FFFFFF))
                            .clickable(role = Role.Button) { onCommand(Spatial.CMD_DPI, dpi) },
                        contentAlignment = Alignment.Center,
                    ) { Text("$dpi", color = Color.White, fontSize = 12.sp) }
                }
            }
        }
        OmniVisionMenuDivider()
        tiles.forEach { tile ->
            OmniVisionMenuRow(
                label = tile.label,
                leadingIcon = tile.icon,
                checkmarkSlot = true,
                checked = tile.active,
                onClick = tile.onClick
            )
        }
        OmniVisionMenuDivider()
        OmniVisionMenuRow(
            label = "关闭窗口",
            leadingIcon = Icons.Rounded.Close,
            destructive = true,
            onClick = onClose
        )
    }
}
