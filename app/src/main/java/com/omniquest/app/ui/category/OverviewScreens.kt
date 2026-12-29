package com.omniquest.app.ui.category

import android.os.Build
import com.omniquest.core.model.CapabilityStatus
import com.omniquest.core.model.cpuUsageLabel
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Vrpano
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.GlowingModuleIcon
import com.omniquest.core.designsystem.CapabilityBadge
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialSparklineChart
import com.omniquest.core.designsystem.XrSwitch
import kotlinx.coroutines.launch
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.app.ui.formatSize
import com.omniquest.app.ui.formatSpeed
import com.omniquest.app.ui.formatUptime

/**
 * 概览 → 设备状态。
 *
 * 全部数值来自 `RealTelemetryCollector` 的真实采样，没有模拟数据；ADB 未连接时
 * 明确标注哪些字段因此不可用，而不是伪造数字。
 */
@Composable
fun DeviceStatusScreen(vm: OmniQuestViewModel) {
    val t by vm.telemetry.collectAsState()
    val history by vm.telemetryHistory.collectAsState()
    val hudVisible by SpatialOverlayService.visible.collectAsState()
    val info = vm.staticInfo
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val velvetyCardBrush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.14f),
            Color.White.copy(alpha = 0.07f)
        )
    )
    val refreshHz = kotlin.math.round(t.currentRefreshRateHz).toInt().coerceAtLeast(60)

    val storageTotal = (t.storageTotalBytes.takeIf { it > 0L } ?: info.totalStorageBytes).coerceAtLeast(1L)
    val storageUsed = t.storageUsedBytes.coerceIn(0L, storageTotal)
    val storageFree = (storageTotal - storageUsed).coerceAtLeast(0L)
    val storageFraction = (storageUsed.toFloat() / storageTotal.toFloat()).coerceIn(0f, 1f)

    val ramTotal = (t.ramTotalBytes.takeIf { it > 0L } ?: info.totalRamBytes).coerceAtLeast(1L)
    val ramUsed = t.ramUsedBytes.coerceIn(0L, ramTotal)
    val ramFree = (ramTotal - ramUsed).coerceAtLeast(0L)
    val ramFraction = (ramUsed.toFloat() / ramTotal.toFloat()).coerceIn(0f, 1f)

    val healthGrade = when {
        t.thermalStatusCode >= 3 || t.socTempC >= 70f -> "偏热警告"
        t.thermalStatusCode >= 2 || t.socTempC >= 58f || storageFraction > 0.92f -> "良好"
        else -> "出色"
    }
    val healthColor = when (healthGrade) {
        "出色" -> Color(0xFF5EEAD4)
        "良好" -> Color(0xFFFCD34D)
        else -> Color(0xFFFCA5A5)
    }

    val cpuHistory = remember(history) { history.takeLast(40).mapNotNull { it.cpuUsage } }
    val gpuHistory = remember(history) { history.takeLast(40).mapNotNull { it.gpuUsage } }
    val tempHistory = remember(history) { history.takeLast(40).map { it.batteryTempC } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp)
    ) {
        // 顶部无框设备主标题汇总
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = info.questModel.displayName,
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Horizon OS · Android ${info.androidVersion} (API ${info.sdkInt})  ·  已运行 ${formatUptime(t.uptimeSeconds)}  ·  单眼 ${info.questModel.nativeEyeWidth}×${info.questModel.nativeEyeHeight}",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp
            )
        }

        // 模块主体：两排 3 列高密度 Dribbble 风格丝绒 Bento 仪表舱 + 底部能力矩阵
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 第一排：设备健康与存储 + 内存与计算负载 + 电源热力学与手柄
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 卡 1：设备健康与内部存储（带极光同心光环与分段容量条）
                Box(
                    modifier = Modifier
                        .weight(0.38f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(velvetyCardBrush)
                ) {
                    // 右上角装饰性空间光环
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width * 0.84f
                        val cy = size.height * 0.28f
                        val r = size.minDimension * 0.42f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFF38BDF8).copy(alpha = 0.24f), Color.Transparent),
                                center = Offset(cx, cy),
                                radius = r * 1.45f
                            ),
                            radius = r * 1.45f,
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            brush = Brush.sweepGradient(
                                listOf(
                                    Color(0xFF67E8F9).copy(alpha = 0.65f),
                                    Color(0xFF6366F1).copy(alpha = 0.25f),
                                    Color(0xFF67E8F9).copy(alpha = 0.65f)
                                ),
                                center = Offset(cx, cy)
                            ),
                            radius = r,
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("头显健康度", color = Color.White.copy(alpha = 0.68f), fontSize = 12.sp)
                                Text(healthGrade, color = healthColor, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${info.systemDeviceName.ifBlank { "quest" }} · ${info.socModel.ifBlank { "XR2" }}",
                                    color = Color.White.copy(alpha = 0.64f),
                                    fontSize = 12.sp
                                )
                            }
                            GlowingModuleIcon(Icons.Rounded.Vrpano, Color(0xFF38BDF8), sizeDp = 42)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VelvetySpecPill("${info.questModel.supportedRefreshRates.min()}–${info.questModel.supportedRefreshRates.max()} Hz")
                            VelvetySpecPill("CPU/GPU L${info.questModel.maxCpuLevel}")
                        }

                        Spacer(Modifier.weight(1f))

                        // 存储空间进度光轨
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text("内部存储", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "已用 ${formatSize(storageUsed)} / 共 ${formatSize(storageTotal)}",
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = 11.sp
                                )
                            }
                            VelvetyGlowBar(
                                fraction = storageFraction,
                                colors = listOf(Color(0xFF38BDF8), Color(0xFF818CF8))
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("占用 ${(storageFraction * 100).toInt()}%", color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp)
                                Text("可用 ${formatSize(storageFree)}", color = Color(0xFF5EEAD4), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                // 卡 2：内存与计算负载（带胶囊渐变槽与彩色圆点分解图例）
                Column(
                    modifier = Modifier
                        .weight(0.32f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(velvetyCardBrush)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("内存与计算负载", color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                            Text(formatSize(ramUsed), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "▲ 可用 ${formatSize(ramFree)} / 共 ${formatSize(ramTotal)}",
                                color = Color(0xFF4ADE80),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        GlowingModuleIcon(Icons.Rounded.Memory, Color(0xFF34D399), sizeDp = 36)
                    }

                    VelvetyGlowBar(
                        fraction = ramFraction,
                        colors = listOf(Color(0xFF34D399), Color(0xFF22D3EE))
                    )

                    Spacer(Modifier.weight(1f))

                    VelvetyDotKvRow(
                        dotColor = Color(0xFF38BDF8),
                        label = "CPU 负载",
                        value = "${t.cpuUsageLabel} · ${t.cpuFreqMhz} MHz" + (t.cpuLevel?.let { " · L$it" } ?: "")
                    )
                    VelvetyDotKvRow(
                        dotColor = Color(0xFF34D399),
                        label = "GPU 负载",
                        value = (t.gpuUsagePercent?.let { "${kotlin.math.round(it).toInt()}%" } ?: "—") +
                            (t.gpuFreqMhz?.let { " · $it MHz" } ?: "") +
                            (t.gpuLevel?.let { " · L$it" } ?: "")
                    )
                    VelvetyDotKvRow(
                        dotColor = Color(0xFFA78BFA),
                        label = "帧率 / 刷新",
                        value = (t.fps?.let { "%.0f FPS · ".format(it) } ?: "") + "$refreshHz Hz" +
                            (t.frameTimeMs?.let { " (%.1fms)".format(it) } ?: "")
                    )
                    VelvetyDotKvRow(
                        dotColor = Color(0xFFFBBF24),
                        label = "渲染分辨率",
                        value = if (t.renderWidth > 0 && t.renderHeight > 0) "${t.renderWidth}×${t.renderHeight}"
                        else "${info.questModel.nativeEyeWidth}×${info.questModel.nativeEyeHeight} (原生)"
                    )
                }

                // 卡 3：电源、热力学与手柄（带弧形流光曲线与星点装饰）
                Box(
                    modifier = Modifier
                        .weight(0.30f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(velvetyCardBrush)
                ) {
                    // 弧形热力学流光线
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val yBase = size.height * 0.44f
                        val path = Path().apply {
                            moveTo(0f, yBase + 18.dp.toPx())
                            quadraticTo(size.width * 0.55f, yBase - 14.dp.toPx(), size.width, yBase - 26.dp.toPx())
                        }
                        drawPath(
                            path = path,
                            brush = Brush.horizontalGradient(
                                listOf(Color.White.copy(alpha = 0.06f), Color(0xFF67E8F9).copy(alpha = 0.45f), Color.White.copy(alpha = 0.14f))
                            ),
                            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        )
                        val orb = Offset(size.width * 0.68f, yBase - 12.dp.toPx())
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF67E8F9).copy(alpha = 0.65f), Color.Transparent),
                                center = orb,
                                radius = 16.dp.toPx()
                            ),
                            radius = 16.dp.toPx(),
                            center = orb
                        )
                        drawCircle(Color.White, radius = 3.2.dp.toPx(), center = orb)
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("电源与热力学", color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                                Text("${t.batteryPercent}%", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (t.isCharging) "⚡ 充电中 · ${t.chargeSource}"
                                    else t.estimatedRemainingMinutes?.let { "预计续航 ${it / 60}h ${it % 60}m" } ?: "电池供电中",
                                    color = if (t.isCharging) Color(0xFF4ADE80) else Color.White.copy(alpha = 0.72f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            GlowingModuleIcon(Icons.Rounded.Bolt, Color(0xFF34D399), sizeDp = 36)
                        }

                        Spacer(Modifier.weight(1f))

                        VelvetyKvRow("SoC 温度", "%.1f °C · ${t.thermalStatusLabel}".format(t.socTempC))
                        VelvetyKvRow("电池 / 电压", "%.1f °C · ${t.batteryVoltageMv} mV".format(t.batteryTempC))
                        VelvetyKvRow("电流功耗", if (t.batteryCurrentMa != 0) "${t.batteryCurrentMa} mA" else "—")
                        VelvetyKvRow(
                            "左右手柄",
                            "左 ${t.leftController.batteryPercent?.let { "$it%" } ?: "—"} / 右 ${t.rightController.batteryPercent?.let { "$it%" } ?: "—"}"
                        )
                    }
                }
            }

            // 第二排：实时性能监控双卡（与顶部三卡保持完全一致的丝绒 Bento 质感）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 左卡：CPU / GPU 实时负载趋势曲线
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(velvetyCardBrush)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("CPU / GPU 实时负载趋势", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "CPU ${t.cpuUsageLabel} (${t.cpuFreqMhz} MHz) · GPU ${t.gpuUsagePercent?.let { "${it.toInt()}%" } ?: "—"}",
                                color = Color.White.copy(alpha = 0.66f),
                                fontSize = 12.sp
                            )
                        }
                        GlowingModuleIcon(Icons.Rounded.Speed, Color(0xFF38BDF8), sizeDp = 36)
                    }

                    if (cpuHistory.size >= 2) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("CPU 占用趋势 (%)", color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp)
                            SpatialSparklineChart(
                                values = cpuHistory,
                                lineColor = Color(0xFF38BDF8),
                                modifier = Modifier.fillMaxWidth().height(72.dp),
                                minValue = 0f,
                                maxValue = 100f
                            )
                            if (gpuHistory.size >= 2) {
                                Text("GPU 占用趋势 (%)", color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp)
                                SpatialSparklineChart(
                                    values = gpuHistory,
                                    lineColor = Color(0xFF34D399),
                                    modifier = Modifier.fillMaxWidth().height(64.dp),
                                    minValue = 0f,
                                    maxValue = 100f
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(110.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "守护服务正在持续采样中（每 ~10 秒记录），累积后自动绘制曲线",
                                color = Color.White.copy(alpha = 0.56f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // 右卡：温度趋势与实时网络
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(velvetyCardBrush)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("温度曲线与实时网络", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (t.wifiConnected) "${t.wifiSsid.ifBlank { "Wi-Fi 已连接" }} · ↓ ${formatSpeed(t.rxBytesPerSec)} / ↑ ${formatSpeed(t.txBytesPerSec)}"
                                else "Wi-Fi 未连接",
                                color = Color.White.copy(alpha = 0.66f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        GlowingModuleIcon(Icons.Rounded.Wifi, Color(0xFF67E8F9), sizeDp = 36)
                    }

                    if (tempHistory.size >= 2) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "电池温度趋势 (当前 %.1f °C · SoC %.1f °C)".format(t.batteryTempC, t.socTempC),
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 11.sp
                            )
                            SpatialSparklineChart(
                                values = tempHistory,
                                lineColor = Color(0xFFFBBF24),
                                modifier = Modifier.fillMaxWidth().height(72.dp)
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(72.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "当前电池 %.1f °C · SoC %.1f °C（等待趋势样本累积）".format(t.batteryTempC, t.socTempC),
                                color = Color.White.copy(alpha = 0.56f),
                                fontSize = 12.sp
                            )
                        }
                    }

                    Spacer(Modifier.weight(1f))
                    VelvetyKvRow("前台应用", t.foregroundAppLabel.ifBlank { t.foregroundPackage.ifBlank { "OmniQuest" } })
                    VelvetyKvRow("IP / 延迟", "${t.ipAddress.ifBlank { "—" }} · ${t.pingMs?.let { "$it ms" } ?: "—"}")
                }
            }

            // 第三排：特权与授权状态（Shizuku / ADB / AppOpsNext）
            run {
                val context = androidx.compose.ui.platform.LocalContext.current
                val shizukuStatus by vm.container.shizuku.status.collectAsState()
                val adbState by vm.container.commandGateway.connectionState.collectAsState()
                val appOpsApp = remember(context) { context.applicationContext as? dev.izumi.appopsnext.AppOpsNextApplication }
                val appOpsPrivState by (appOpsApp?.privilegedServiceClient?.state?.collectAsState()
                    ?: remember { androidx.compose.runtime.mutableStateOf<dev.izumi.appopsnext.shizuku.model.PrivilegedServiceState>(dev.izumi.appopsnext.shizuku.model.PrivilegedServiceState.Disconnected) })
                val shizukuOk = shizukuStatus.connected
                val adbOk = adbState == AdbConnectionState.CONNECTED
                val appOpsOk = appOpsPrivState is dev.izumi.appopsnext.shizuku.model.PrivilegedServiceState.Connected
                val statusAccent = when {
                    shizukuOk -> Color(0xFF34D399)
                    adbOk -> Color(0xFF38BDF8)
                    else -> Color(0xFFFBBF24)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(velvetyCardBrush)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        GlowingModuleIcon(Icons.Rounded.VerifiedUser, statusAccent, sizeDp = 36)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("特权与授权状态", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Shizuku：${if (shizukuOk) "已连接" else "未启动"}  ·  ADB：${if (adbOk) "已连接" else "未连接"}  ·  AppOps：${if (appOpsOk) "已就绪" else "待连接"}",
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!adbOk && !shizukuOk) {
                            CleanActionBtn("连接 ADB") { vm.connectAdb() }
                        }
                        CleanActionBtn("管理 Shizuku") {
                            com.omniquest.app.ui.openToolWindow(context, "shizuku")
                        }
                        CleanActionBtn("权限管理") {
                            com.omniquest.app.ui.openToolWindow(context, "appops")
                        }
                    }
                }
            }

            // 第四排：性能悬浮监控栏 (HUD) 快捷控制条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(velvetyCardBrush)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("性能悬浮监控栏 (HUD)", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "实时显示帧率、CPU/GPU 与温度 · 当前已采集 ${history.size} 个历史样本",
                        color = Color.White.copy(alpha = 0.64f),
                        fontSize = 12.sp
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CleanActionBtn("立即采样") {
                        scope.launch { vm.container.refreshTelemetryOnce() }
                    }
                    XrSwitch(checked = hudVisible, onCheckedChange = vm::setPerformanceHudVisible)
                }
            }
        }
    }
}

@Composable
private fun VelvetySpecPill(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.11f))
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(text, color = Color.White.copy(alpha = 0.86f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun VelvetyGlowBar(fraction: Float, colors: List<Color>) {
    val clamped = fraction.coerceIn(0.03f, 1f)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
    ) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.12f),
            cornerRadius = radius
        )
        drawRoundRect(
            brush = Brush.horizontalGradient(colors),
            size = Size(size.width * clamped, size.height),
            cornerRadius = radius
        )
    }
}

@Composable
private fun VelvetyDotKvRow(dotColor: Color, label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(label, color = Color.White.copy(alpha = 0.66f), fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun VelvetyKvRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
        Spacer(Modifier.width(10.dp))
        Text(
            value,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 概览 → 使用统计。
 */
@Composable
fun UsageStatsScreen(vm: OmniQuestViewModel) {
    val usage by vm.usageSummary.collectAsState()
    val apps by vm.apps.collectAsState()
    val perms by vm.permissions.collectAsState()
    val usageGranted = perms.firstOrNull { it.key == "usage_stats" }?.granted ?: false
    val periods = remember { listOf(1 to "今日", 7 to "近 7 天", 30 to "近 30 天", 365 to "近一年") }
    var periodIdx by remember { mutableIntStateOf(1) }

    val totalMin = usage.totalDurationMs / 60_000
    val totalLabel = if (totalMin >= 60) "${totalMin / 60} 小时 ${totalMin % 60} 分钟" else "$totalMin 分钟"
    val localLaunchTotal = remember(apps) { apps.sumOf { it.launchCount } }
    val topEntry = usage.appUsageRanking.firstOrNull()

    com.omniquest.app.ui.VisionContentList {
        item(key = "usage_hero") {
            com.omniquest.app.ui.VisionHeroStatusCard(
                icon = Icons.Rounded.BarChart,
                accent = if (usageGranted) com.omniquest.app.ui.VisionTokens.Blue else com.omniquest.app.ui.VisionTokens.Amber,
                title = "${usage.periodLabel} · $totalLabel",
                badgeText = if (usageGranted) "${usage.appUsageRanking.size} 个应用" else "未授权",
                subtitle = buildString {
                    append("本地累计启动 $localLaunchTotal 次")
                    topEntry?.let {
                        val m = it.durationMs / 60_000
                        append(" · 最常使用 ${it.label.ifBlank { it.packageName }} (${m}m)")
                    }
                },
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        com.omniquest.app.ui.VisionGlassActionButton(
                            label = if (usageGranted) "权限管理" else "前往授权",
                            style = if (usageGranted) com.omniquest.app.ui.VisionButtonStyle.Secondary else com.omniquest.app.ui.VisionButtonStyle.Primary,
                            onClick = { vm.openPermission("usage_stats") }
                        )
                        com.omniquest.app.ui.VisionCircleGlassButton(
                            contentDescription = "重新查询",
                            onClick = {
                                val (days, label) = periods[periodIdx]
                                vm.loadUsageStats(days, label)
                            }
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = com.omniquest.app.ui.VisionTokens.TextPrimary, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            )
        }

        item(key = "usage_period") {
            dev.questui.QuestSegmentedControl(
                labels = periods.map { it.second },
                selected = periodIdx,
                onSelect = { idx ->
                    periodIdx = idx
                    val (days, label) = periods[idx]
                    vm.loadUsageStats(days, label)
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (!usageGranted) {
            item(key = "usage_perm") {
                com.omniquest.app.ui.VisionGroup(title = "需要「使用情况访问权限」") {
                    com.omniquest.app.ui.VisionRow(
                        title = "授予系统使用情况访问权限",
                        subtitle = "Android 要求手动授权后才能读取各应用的前台使用时长与最近使用时间；未授权时不会显示伪造数据。",
                        icon = Icons.Rounded.Security,
                        iconTint = com.omniquest.app.ui.VisionTokens.Amber,
                        onClick = { vm.openPermission("usage_stats") },
                        trailing = { com.omniquest.app.ui.VisionChevronTrailing("前往授权") }
                    )
                }
            }
        }

        item(key = "usage_ranking") {
            com.omniquest.app.ui.VisionGroup(title = "应用使用排行 · ${usage.periodLabel}") {
                if (usage.appUsageRanking.isEmpty()) {
                    com.omniquest.app.ui.VisionRow(
                        title = if (usageGranted) "该周期没有使用记录" else "尚未授予使用情况访问权限",
                        subtitle = if (usageGranted) "可切换统计周期或点击右上角刷新" else "授权后这里将展示真实的应用使用时长与明细",
                        icon = Icons.Rounded.BarChart,
                        iconTint = com.omniquest.app.ui.VisionTokens.TextSecondary
                    )
                } else {
                    val ranking = usage.appUsageRanking.take(40)
                    ranking.forEachIndexed { index, entry ->
                        val installed = apps.firstOrNull { it.packageName == entry.packageName }
                        val mins = entry.durationMs / 60_000
                        val durText = if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins} 分钟"
                        val lastUsedText = if (entry.lastUsedMs > 0L) {
                            java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                                .format(java.util.Date(entry.lastUsedMs))
                        } else "—"
                        val localLaunches = installed?.launchCount ?: entry.launchCount
                        com.omniquest.app.ui.VisionRow(
                            title = "${index + 1}. ${entry.label.ifBlank { entry.packageName }}",
                            subtitle = "$durText · 最近 $lastUsedText" + if (localLaunches > 0) " · 启动 $localLaunches 次" else "",
                            showDivider = index < ranking.lastIndex,
                            onClick = if (installed != null) ({ vm.launchApp(installed) }) else null,
                            trailing = if (installed != null) {
                                {
                                    com.omniquest.app.ui.VisionCircleGlassButton(
                                        contentDescription = "启动 ${entry.label}",
                                        onClick = { vm.launchApp(installed) }
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = com.omniquest.app.ui.VisionTokens.TextPrimary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            } else null
                        )
                    }
                }
            }
        }
    }
}

/**
 * 概览 → 快捷操作。
 */
@Composable
fun QuickActionsScreen(
    vm: OmniQuestViewModel,
    onNavigateSection: (String) -> Unit
) {
    val t by vm.telemetry.collectAsState()
    val adb by vm.adbState.collectAsState()

    data class Action(val icon: ImageVector, val label: String, val hint: String, val run: () -> Unit)

    val actions = listOf(
        Action(Icons.Rounded.Tune, "游戏画质优化", "应用一键优化配置", { onNavigateSection("global") }),
        Action(Icons.Rounded.Speed, "性能监控", "查看实时帧率与温度", { onNavigateSection("monitor") }),
        Action(Icons.Rounded.Apps, "全部应用", "浏览已安装应用", { onNavigateSection("all") }),
        Action(Icons.Rounded.Screenshot, "立即截图", "保存到 Pictures/OmniQuest", { vm.takeScreenshot(0) }),
        Action(Icons.Rounded.CleaningServices, "清理后台", "am kill-all 结束后台进程", { vm.runAdbCommand("am kill-all", "QUICK") }),
        Action(Icons.Rounded.RestartAlt, "恢复默认画质", "还原所有被修改的画质属性", { vm.resetOptimization() }),
        Action(Icons.Rounded.Memory, "重新采样", "立即刷新一次遥测数据", { vm.refreshMediaLibrary() }),
        Action(Icons.Rounded.Storage, "存储分析", "查找大文件与重复文件", { onNavigateSection("storage") }),
        Action(Icons.Rounded.Folder, "内部存储", "浏览 /sdcard 文件", { onNavigateSection("local") }),
        Action(Icons.Rounded.Bolt, if (adb == AdbConnectionState.CONNECTED) "断开 ADB" else "连接 ADB", "本地无线 ADB 通道", {
            if (adb == AdbConnectionState.CONNECTED) vm.disconnectAdb() else vm.connectAdb()
        })
    )

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 220.dp),
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(actions) { action ->
            SpatialGlassSurface(
                cornerRadius = 20.dp,
                padding = PaddingValues(16.dp),
                onClick = action.run
            ) {
                androidx.compose.material3.Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = LocalSpatialTokens.current.textPrimary,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                Text(action.label, style = MaterialTheme.typography.titleMedium, color = LocalSpatialTokens.current.textPrimary)
                Text(action.hint, style = MaterialTheme.typography.bodySmall, color = LocalSpatialTokens.current.textTertiary)
            }
        }
    }
}
