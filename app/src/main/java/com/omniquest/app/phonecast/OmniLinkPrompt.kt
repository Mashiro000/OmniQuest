package com.omniquest.app.phonecast

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.questui.QuestPromptAction
import dev.questui.QuestSeparator

data class OmniLinkAction(
    val label: String,
    val primary: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

private val PromptGlassSurface = Color(0xEC26262A)
private val PromptBorderColor = Color.White.copy(alpha = 0.16f)
private val PromptTitleColor = Color(0xF5FFFFFF)
private val PromptMessageColor = Color(0xB3FFFFFF)
private val PromptPrimaryBg = Color.White.copy(alpha = 0.14f)
private val PromptSecondaryBg = Color.White.copy(alpha = 0.06f)
private val PromptDestructiveBg = Color(0x2EFF453A)
private val PromptDestructiveInk = Color(0xFFFF453A)

@Composable
fun OmniLinkPromptDialog(
    title: String,
    message: String = "",
    onDismissRequest: () -> Unit,
    badge: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
    actions: List<OmniLinkAction>
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val animScale = remember { Animatable(0.88f) }
        val animAlpha = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            animAlpha.snapTo(1f)
            animScale.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium))
        }
        Surface(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(min = 340.dp, max = 420.dp)
                .graphicsLayer {
                    scaleX = animScale.value
                    scaleY = animScale.value
                    alpha = animAlpha.value
                },
            shape = RoundedCornerShape(24.dp),
            color = PromptGlassSurface,
            border = BorderStroke(1.dp, PromptBorderColor)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (badge != null) {
                    badge()
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    text = title,
                    color = PromptTitleColor,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = message,
                        color = PromptMessageColor,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center
                    )
                }
                if (content != null) {
                    Spacer(Modifier.height(16.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        content()
                    }
                }
                Spacer(Modifier.height(16.dp))
                QuestSeparator()
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    actions.forEach { act ->
                        val bg = when {
                            !act.enabled -> Color.White.copy(alpha = 0.04f)
                            act.destructive -> PromptDestructiveBg
                            act.primary -> PromptPrimaryBg
                            else -> PromptSecondaryBg
                        }
                        val ink = when {
                            !act.enabled -> PromptMessageColor.copy(alpha = 0.42f)
                            act.destructive -> PromptDestructiveInk
                            act.primary -> PromptTitleColor
                            else -> Color(0xDCFFFFFF)
                        }
                        QuestPromptAction(
                            label = act.label,
                            color = ink,
                            emphasized = act.primary || act.destructive,
                            defaultAction = act.primary,
                            enabled = act.enabled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg),
                            onClick = act.onClick
                        )
                    }
                }
            }
        }
    }
}
