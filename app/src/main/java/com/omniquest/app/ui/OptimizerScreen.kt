package com.omniquest.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.PermissionRequiredCard
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialSectionHeader
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.FfrLevel
import com.omniquest.core.model.OptimizationPresetMode
import com.omniquest.core.model.OptimizationProfile
import java.util.UUID

@Composable
fun OptimizerScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val adbState by vm.adbState.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val lastResult by vm.lastApplyResult.collectAsState()
    val settings by vm.settings.collectAsState()
    val device = vm.staticInfo.questModel

    var subTab by remember { mutableIntStateOf(0) } // 0: 实时画质调节, 1: 配置库

    // Editor state
    var profileName by remember { mutableStateOf("自定义高清晰方案") }
    var targetPackage by remember { mutableStateOf("") }
    var scale by remember { mutableFloatStateOf(1.25f) }
    var refreshIndex by remember { mutableIntStateOf(device.supportedRefreshRates.indexOf(90).coerceAtLeast(0)) }
    var cpuLevel by remember { mutableIntStateOf(3) }
    var gpuLevel by remember { mutableIntStateOf(4.coerceAtMost(device.maxGpuLevel)) }
    var ffrIndex by remember { mutableIntStateOf(2) }
    var dynamicFfr by remember { mutableStateOf(true) }
    var sharpening by remember { mutableStateOf(true) }
    var superRes by remember { mutableStateOf(false) }
    var gpuBoost by remember { mutableStateOf(false) }

    val resolvedW = ((device.nativeEyeWidth * scale).toInt() / 16 * 16)
    val resolvedH = ((device.nativeEyeHeight * scale).toInt() / 16 * 16)

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            SpatialSegmentedPill(
                options = listOf("实时画质与性能调节", "游戏优化配置库 (${profiles.size})"),
                selectedIndex = subTab,
                onSelect = { subTab = it }
            )
            SpatialActionButton("一键恢复默认", icon = Icons.Rounded.RestartAlt, compact = true, onClick = { vm.resetOptimization() })
        }

        if (adbState != AdbConnectionState.CONNECTED) {
            PermissionRequiredCard(
                title = "需要本地无线 ADB 授权以写入画质优化参数",
                description = "连接后将通过统一指令网关安全写入 debug.oculus.* 属性并自动回读验证，无需 Root。",
                actionLabel = "立即连接 ADB",
                isAdbRequirement = true,
                onGrantClick = { vm.connectAdb() }
            )
        }

        if (subTab == 0) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                // One-tap preset modes
                item {
                    SpatialGlassSurface(padding = PaddingValues(16.dp)) {
                        SpatialSectionHeader(
                            title = "一键性能与画质预设 (${device.displayName})",
                            subtitle = "根据当前设备原生单眼分辨率 ${device.nativeEyeWidth}×${device.nativeEyeHeight} 智能匹配"
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            profiles.filter { it.packageName == null }.take(6).forEach { p ->
                                SpatialActionButton(
                                    text = p.presetMode.label,
                                    compact = true,
                                    accent = if (p.presetMode == OptimizationPresetMode.BALANCED) tokens.accentBlue else null,
                                    onClick = { vm.applyProfile(p) }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SpatialToggleRow(
                            title = "游戏启动自动应用绑定配置 / 退出自动恢复默认",
                            subtitle = "由后台守护服务实时监测前台应用并无缝切换",
                            checked = settings.autoApplyGameProfiles,
                            onCheckedChange = { enabled -> vm.updateSettings { it.copy(autoApplyGameProfiles = enabled) } }
                        )
                    }
                }

                // Custom Tuning Studio
                item {
                    SpatialGlassSurface(padding = PaddingValues(18.dp)) {
                        SpatialSectionHeader("自定义精细调优", "实时生效检测 · 支持单应用绑定或全局应用")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = profileName,
                                onValueChange = { profileName = it },
                                label = { Text("方案名称") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = targetPackage,
                                onValueChange = { targetPackage = it },
                                label = { Text("绑定包名（留空为全局，SYSTEM_HOME 为主界面）") },
                                singleLine = true,
                                modifier = Modifier.weight(1.2f)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        SpatialSliderRow(
                            title = "渲染分辨率 / 超级采样倍率",
                            valueLabel = "${"%.2f".format(scale)}x (${resolvedW}×${resolvedH})",
                            value = scale,
                            valueRange = 0.6f..1.8f,
                            onValueChange = { scale = it }
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("目标刷新率", style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                            SpatialSegmentedPill(
                                options = device.supportedRefreshRates.map { "${it}Hz" },
                                selectedIndex = refreshIndex.coerceIn(0, device.supportedRefreshRates.lastIndex),
                                onSelect = { refreshIndex = it }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            SpatialSliderRow(
                                title = "CPU 性能等级",
                                valueLabel = "Level $cpuLevel / ${device.maxCpuLevel}",
                                value = cpuLevel.toFloat(),
                                valueRange = 0f..device.maxCpuLevel.toFloat(),
                                steps = device.maxCpuLevel - 1,
                                onValueChange = { cpuLevel = it.toInt() },
                                modifier = Modifier.weight(1f)
                            )
                            SpatialSliderRow(
                                title = "GPU 性能等级",
                                valueLabel = "Level $gpuLevel / ${device.maxGpuLevel}",
                                value = gpuLevel.toFloat(),
                                valueRange = 0f..device.maxGpuLevel.toFloat(),
                                steps = device.maxGpuLevel - 1,
                                onValueChange = { gpuLevel = it.toInt() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("固定注视点渲染 (FFR)", style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                            SpatialSegmentedPill(
                                options = FfrLevel.entries.map { it.label },
                                selectedIndex = ffrIndex,
                                onSelect = { ffrIndex = it }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            SpatialToggleRow("动态注视点渲染 (DFR)", checked = dynamicFfr, onCheckedChange = { dynamicFfr = it }, modifier = Modifier.weight(1f))
                            SpatialToggleRow("GPU 性能增强 (Boost)", checked = gpuBoost, onCheckedChange = { gpuBoost = it }, modifier = Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            SpatialToggleRow("图像锐化（视运行时支持）", checked = sharpening, onCheckedChange = { sharpening = it }, modifier = Modifier.weight(1f))
                            SpatialToggleRow("超分辨率（视运行时支持）", checked = superRes, onCheckedChange = { superRes = it }, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        val draft = OptimizationProfile(
                            id = UUID.randomUUID().toString(),
                            name = profileName.ifBlank { "自定义方案" },
                            packageName = targetPackage.trim().ifBlank { null },
                            targetDevice = device,
                            presetMode = OptimizationPresetMode.CUSTOM,
                            resolutionScale = scale,
                            refreshRateHz = device.supportedRefreshRates.getOrNull(refreshIndex),
                            cpuLevel = cpuLevel,
                            gpuLevel = gpuLevel,
                            ffrLevel = FfrLevel.entries[ffrIndex],
                            dynamicFfr = dynamicFfr,
                            enableSharpening = sharpening,
                            enableSuperResolution = superRes,
                            gpuBoost = gpuBoost
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SpatialActionButton("立即应用并验证", icon = Icons.Rounded.AutoAwesome, onClick = { vm.applyProfile(draft) })
                            SpatialActionButton("保存到配置库", icon = Icons.Rounded.Save, onClick = { vm.saveProfile(draft) })
                        }
                    }
                }

                // Live Verification Read-back Panel
                lastResult?.let { res ->
                    item {
                        SpatialGlassSurface(padding = PaddingValues(16.dp)) {
                            SpatialSectionHeader(
                                title = if (res.success) "参数实时生效回读验证" else "应用失败",
                                subtitle = res.error ?: "已通过 getprop 回读确认系统属性值"
                            )
                            res.verifiedProps.forEach { (k, v) ->
                                Text("• $k = ${v.ifBlank { "(默认)" }}", style = MaterialTheme.typography.bodySmall, color = tokens.accentCyan)
                            }
                            res.warnings.forEach { w ->
                                Text("⚠ $w", style = MaterialTheme.typography.bodySmall, color = tokens.accentAmber)
                            }
                        }
                    }
                }
            }
        } else {
            // Profile Library Tab
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(profiles, key = { it.id }) { p ->
                    SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(p.name, style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
                                    StatusChip(p.source, tokens.textSecondary)
                                    StatusChip(p.targetDevice.displayName, tokens.textSecondary)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "目标: ${p.packageName ?: "全局"} · ${"%.2f".format(p.resolutionScale)}x (${p.resolvedWidth(device)}×${p.resolvedHeight(device)}) · ${p.refreshRateHz ?: "默认"}Hz · CPU ${p.cpuLevel ?: "动"} / GPU ${p.gpuLevel ?: "动"} · FFR ${p.ffrLevel?.label ?: "默认"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary
                                )
                                if (p.notes.isNotBlank()) {
                                    Text(p.notes, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialActionButton("应用", icon = Icons.Rounded.Check, compact = true, onClick = { vm.applyProfile(p) })
                                if (p.source != "OFFICIAL_PRESET") {
                                    SpatialActionButton("删除", icon = Icons.Rounded.Delete, compact = true, onClick = { vm.deleteProfile(p.id) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
