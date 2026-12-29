package com.omniquest.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.appvolume.rememberAppIconBitmap
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.core.model.InstalledAppInfo

private enum class PermCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val permKeywords: List<String>,
) {
    ALL("all", "全部应用", "点击任意应用管理其 AppOps 权限", Icons.Rounded.Apps, emptyList()),
    CAMERA("camera", "相机权限", "请求访问头显摄像头的应用", Icons.Rounded.CameraAlt, listOf("CAMERA")),
    MIC("mic", "麦克风", "请求录音与语音输入的应用", Icons.Rounded.Mic, listOf("RECORD_AUDIO")),
    LOCATION("location", "位置信息", "请求定位权限的应用", Icons.Rounded.LocationOn, listOf("LOCATION")),
    STORAGE("storage", "存储与文件", "请求读写本地文件的应用", Icons.Rounded.Folder, listOf("STORAGE", "MANAGE_EXTERNAL_STORAGE", "READ_MEDIA")),
    NOTIFICATIONS("notif", "通知与后台", "请求发送通知权限的应用", Icons.Rounded.Notifications, listOf("POST_NOTIFICATIONS")),
    OVERLAY("overlay", "悬浮窗", "请求在其他应用上层显示的应用", Icons.Rounded.Layers, listOf("SYSTEM_ALERT_WINDOW")),
}

/**
 * 「设备 → 权限管理」：沿用原 AppOpsNext 的权限分类逻辑，但整体适配 OmniQuest 统一的
 * [SpatialMasterDetailShell] 窗口样式。
 */
@Composable
fun PermissionsManagerScreen(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val apps by vm.apps.collectAsState()
    val loading by vm.appsLoading.collectAsState()
    var selectedCat by remember { mutableStateOf(PermCategory.ALL) }
    var permissionApp by remember { mutableStateOf<InstalledAppInfo?>(null) }

    LaunchedEffect(Unit) {
        if (apps.isEmpty()) vm.refreshApps()
    }

    val userApps = remember(apps) { apps.filter { !it.isSystemApp } }
    fun appsFor(cat: PermCategory): List<InstalledAppInfo> {
        if (cat == PermCategory.ALL) return userApps.sortedBy { it.effectiveLabel.lowercase() }
        return userApps.filter { app ->
            app.requestedPermissions.any { p -> cat.permKeywords.any { kw -> p.contains(kw, ignoreCase = true) } }
        }.sortedBy { it.effectiveLabel.lowercase() }
    }

    val filtered = remember(userApps, selectedCat) { appsFor(selectedCat) }

    SpatialMasterDetailShell(
        sectionTitle = "权限管理",
        backLabel = "返回",
        onBack = { QuestNavState.navigate(TopLevelCategory.Overview, "device") },
        navItems = PermCategory.entries.map { cat ->
            MasterDetailNavItem(
                id = cat.id,
                title = cat.title,
                icon = cat.icon,
                countText = "${appsFor(cat).size}",
            )
        },
        selectedId = selectedCat.id,
        onSelectNav = { id ->
            selectedCat = PermCategory.entries.firstOrNull { it.id == id } ?: PermCategory.ALL
        },
        topBarTrailing = {
            CleanActionBtn("打开完整 AppOps") { openToolWindow(context, "appops") }
            CleanActionBtn(if (loading) "刷新中" else "刷新", enabled = !loading) { vm.refreshApps() }
        },
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(selectedCat.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(selectedCat.subtitle, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
            }

            when {
                loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("正在扫描应用权限…", color = Color.White.copy(alpha = 0.62f), fontSize = 13.sp)
                }

                filtered.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("当前分类下暂无请求该权限的用户应用", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
                }

                else -> LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        PermissionAppRow(
                            app = app,
                            onClick = { permissionApp = app },
                        )
                    }
                }
            }
        }
    }

    permissionApp?.let { app ->
        AppOpsQuickControlDialog(
            app = app,
            vm = vm,
            onDismiss = { permissionApp = null },
        )
    }
}

@Composable
private fun PermissionAppRow(app: InstalledAppInfo, onClick: () -> Unit) {
    val iconBitmap = rememberAppIconBitmap(app.packageName)
    val rowShape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.5.dp, Color.White.copy(alpha = 0.08f), rowShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = app.effectiveLabel,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Rounded.Security, contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = app.effectiveLabel,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${app.packageName} · 已授权 ${app.grantedPermissions.size}/${app.requestedPermissions.size}",
                color = Color.White.copy(alpha = 0.56f),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.10f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Text("管理权限", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
