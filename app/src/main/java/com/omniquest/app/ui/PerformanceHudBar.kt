package com.omniquest.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.app.service.formatPerformanceHud
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import kotlinx.coroutines.delay

@Composable
internal fun PerformanceHudBar(vm: OmniQuestViewModel) {
    val visible by SpatialOverlayService.visible.collectAsState()
    if (!visible) return

    val config by vm.overlayConfig.collectAsState()
    val metrics by produceState("", config) {
        while (true) {
            value = formatPerformanceHud(config, vm.telemetry.value)
            delay(config.sampleIntervalMs.coerceIn(500L, 5000L))
        }
    }
    SpatialGlassSurface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = 16.dp,
        padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = metrics,
                color = LocalSpatialTokens.current.textPrimary,
                modifier = Modifier.weight(1f).graphicsLayer { alpha = config.opacity.coerceIn(0.35f, 1f) }
            )
            SpatialActionButton("关闭监控", compact = true, onClick = { vm.setPerformanceHudVisible(false) })
        }
    }
}
