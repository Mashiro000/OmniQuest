package com.omniquest.app.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import com.omniquest.app.nav.TopLevelCategory

data class OrganicMeshPalette(
    val shadowBase: Color,
    val midBase: Color,
    val keyLight: Color,
    val accentGlow: Color
)

// Route colors also supply the tint for glass icons and navigation.
object OrganicMeshPalettes {
    // 智能总览：极深午夜靛蓝暗部 × 亮宝蓝中景 × 炫紫罗兰主光 × 冰青次光
    val SmartOverview = OrganicMeshPalette(
        shadowBase = Color(0xFF050A34),
        midBase = Color(0xFF1A2E8A),
        keyLight = Color(0xFF7B2FE0),
        accentGlow = Color(0xFF22A8F5)
    )
    // 空间清理：对齐 CleanMyMac 5 参考视频实测色值（深幽森绿暗部 × 翡翠深绿 × 暖橄榄青柠主光 × 翠绿次光）
    val Cleaner = OrganicMeshPalette(
        shadowBase = Color(0xFF001C07),
        midBase = Color(0xFF054B16),
        keyLight = Color(0xFF72B808),
        accentGlow = Color(0xFF048A30)
    )
    // 空间透镜：深海渊暗部 × 孔雀深青 × 极光亮青主光 × 幽蓝次光
    val SpaceLens = OrganicMeshPalette(
        shadowBase = Color(0xFF041724),
        midBase = Color(0xFF0C485C),
        keyLight = Color(0xFF1BD4DB),
        accentGlow = Color(0xFF2F6BFF)
    )
    // 后台守护：深曜石蓝暗部 × 皇家钴蓝 × 电光冰蓝主光 × 靛紫次光
    val BackgroundGuard = OrganicMeshPalette(
        shadowBase = Color(0xFF040D2E),
        midBase = Color(0xFF123694),
        keyLight = Color(0xFF2884FF),
        accentGlow = Color(0xFF6B3DF5)
    )
    // 自启动 / 应用管理：极深暗夜蓝紫 × 皇家紫 × 亮兰花洋红主光 × 电光紫蓝次光（致敬参考视频的明暗反差）
    val Startup = OrganicMeshPalette(
        shadowBase = Color(0xFF07093B),
        midBase = Color(0xFF3A188C),
        keyLight = Color(0xFFA62CE0),
        accentGlow = Color(0xFF3E4CFF)
    )
    // 游戏调校：深黑曜紫 × 暗靛紫 × 炽紫主光 × 暖琥珀燃光
    val GameTuning = OrganicMeshPalette(
        shadowBase = Color(0xFF0B072B),
        midBase = Color(0xFF351B82),
        keyLight = Color(0xFF8338EC),
        accentGlow = Color(0xFFE86F2C)
    )
    // 设备状态 / 监控 / 设置：深邃深海蓝黑 × 钢青蓝 × 清澈冰蓝主光 × 淡紫罗兰次光
    val SystemAndSettings = OrganicMeshPalette(
        shadowBase = Color(0xFF061126),
        midBase = Color(0xFF163A66),
        keyLight = Color(0xFF2892D7),
        accentGlow = Color(0xFF6656E8)
    )

    fun forRoute(category: TopLevelCategory, subSection: String): OrganicMeshPalette = when (category) {
        TopLevelCategory.Settings -> SystemAndSettings
        TopLevelCategory.Tools -> when (subSection) {
            "omniguard" -> BackgroundGuard
            "qgo" -> GameTuning
            else -> SmartOverview
        }
        TopLevelCategory.Overview -> when (subSection) {
            "device" -> SmartOverview
            "cleaner" -> Cleaner
            "cleaner_tools" -> Startup
            "spacelens" -> SpaceLens
            "omniguard_hub", "accessibility" -> BackgroundGuard
            "startup" -> Startup
            "qgo_hub" -> GameTuning
            "apps", "permissions" -> Startup
            else -> SystemAndSettings
        }
    }
}

/**
 * CleanMyMac 5 风格有机流体多光团 Mesh Shader（无中心极坐标旋转奇点）：
 * - 通过 4 个大半径高斯光云（主光、次光、中景氛围、对向深暗影）沿边缘错相椭圆轨缓慢游走
 * - 叠加低频整数谐波域扭曲（Domain Warp），让光斑边缘呈现丝绸般的有机流动感且 2π 无缝循环
 * - 归一化柔权混合 + 三角抖动去色带，彻底消除“中心风扇旋转”与硬边断层
 */
private const val LIGHT_FIELD_AGSL = """
uniform float2 iResolution;
uniform float iPhase;
uniform float iBrightness;
uniform float3 uShadow;
uniform float3 uMid;
uniform float3 uKey;
uniform float3 uAccent;

float gaussBlob(float2 q, float2 center, float2 invRadius) {
    float2 d = (q - center) * invRadius;
    return exp(-dot(d, d));
}

half4 main(float2 fragCoord) {
    float2 p = fragCoord / max(iResolution, float2(1.0));
    float aspect = clamp(iResolution.x / max(iResolution.y, 1.0), 0.75, 2.2);

    // 1. 低频有机域扭曲（仅使用整数倍 iPhase，保证 0..2π 完全无缝循环）
    float2 warp = float2(
        sin(p.y * 2.5 + iPhase) * 0.055 + cos(p.x * 2.1 - iPhase) * 0.032,
        cos(p.x * 2.2 + iPhase) * 0.055 + sin(p.y * 2.4 + iPhase) * 0.032
    );
    float2 q = p + warp;

    // 2. 四个错相游走的大光团（沿画布外缘缓慢滑行，绝不在中心拧成旋转风车）
    float ph = iPhase;
    // 主光团（例如垃圾清理的暖橄榄绿）：沿外缘大椭圆逆时针游走
    float2 cKey = float2(
        0.50 + 0.54 * cos(ph) + 0.06 * sin(2.0 * ph),
        0.50 - 0.52 * sin(ph) + 0.05 * cos(2.0 * ph)
    );
    // 次光团（例如翠绿/冰青）：与主光错相 ~135° 形成冷暖对角呼应
    float2 cAccent = float2(
        0.48 + 0.46 * cos(ph + 2.35) - 0.05 * cos(2.0 * ph),
        0.50 - 0.44 * sin(ph + 2.35) + 0.05 * sin(2.0 * ph)
    );
    // 中景氛围光团：宽阔过渡，柔化明暗交界
    float2 cMid = float2(
        0.50 + 0.30 * cos(ph + 1.15),
        0.48 - 0.28 * sin(ph + 1.15)
    );
    // 对向深影口袋：始终与主光相对，保证窗口一侧保持深邃丝绒暗部与高对比度
    float2 cShadow = float2(
        0.50 - 0.52 * cos(ph + 0.25),
        0.50 + 0.48 * sin(ph + 0.25)
    );

    // 呼吸半径微调（极克制，避免闪烁）
    float breathe = 1.0 + 0.06 * sin(ph * 2.0);
    float2 aspectScale = float2(aspect * 0.72, 1.0);

    float wKey = gaussBlob(q, cKey, aspectScale / (0.56 * breathe)) * 1.85;
    float wAccent = gaussBlob(q, cAccent, aspectScale / 0.64) * 1.25;
    float wMid = gaussBlob(q, cMid, aspectScale / 0.88) * 0.65;
    float wShadow = 0.28 + gaussBlob(q, cShadow, aspectScale / 0.72) * 1.90;

    // 3. 归一化丝绒混合（色彩饱满且绝不过曝发白）
    float wSum = max(wKey + wAccent + wMid + wShadow, 0.0001);
    float3 col = (uKey * wKey + uAccent * wAccent + uMid * wMid + uShadow * wShadow) / wSum;

    // 轻微边缘暗角，增强空间窗口纵深感
    float2 vig = (p - 0.5) * float2(1.15, 1.05);
    col *= (1.0 - 0.16 * dot(vig, vig));

    // 亮度控制 + 1/255 抖动消除 8-bit 色带
    col *= (1.35 * iBrightness);
    float noise = fract(52.982 * fract(dot(fragCoord, float2(0.06711056, 0.00583715))));
    return half4(half3(clamp(col + (noise - 0.5) / 255.0, 0.0, 1.0)), 1.0);
}
"""

// On interruption keep all visible contributions, including a returning destination.
private data class BackgroundLayer(val palette: OrganicMeshPalette, val weight: Float)

@Composable
private fun rememberLayers(target: OrganicMeshPalette, enabled: Boolean): List<BackgroundLayer> {
    val settled = remember(target) { listOf(BackgroundLayer(target, 1f)) }
    var layers by remember { mutableStateOf(settled) }
    LaunchedEffect(target, enabled) {
        if (enabled && layers != settled) {
            val start = layers.filter { it.weight > 0f }
            val incoming = start.firstOrNull { it.palette == target } ?: BackgroundLayer(target, 0f)
            val sources = start.filter { it.palette != target } + incoming
            animate(0f, 1f, animationSpec = tween(560, easing = FastOutSlowInEasing)) { t, _ ->
                layers = sources.map {
                    val weight = it.weight * (1f - t) + if (it.palette == target) t else 0f
                    it.copy(weight = weight)
                }
            }
        }
        layers = settled
    }
    return if (enabled) layers else settled
}

private const val LightFieldOpacity = 0.70f

@Composable
fun OrganicMeshLightField(
    palette: OrganicMeshPalette,
    brightness: Float,
    animationsEnabled: Boolean,
    lowOverheadMode: Boolean,
    modifier: Modifier = Modifier
) {
    val enabled = animationsEnabled && !lowOverheadMode
    val layers = rememberLayers(palette, enabled)
    val clampedBrightness = brightness.coerceIn(0.15f, 1.0f)
    val opacity = LightFieldOpacity
    Box(modifier.fillMaxSize()) {
        val motion = LocalMeshMotion.current
        // Source-over compositing: reserve the uncovered fraction for the window
        // so the total opacity stays constant even during rapid navigation.
        var coverage = 1f - opacity
        for (layer in layers) {
            val contribution = layer.weight * opacity
            if (contribution <= 0f) continue
            coverage += contribution
            val alpha = contribution / coverage
            val colors = layer.palette
            key(colors) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val shader = remember {
                        createMeshShader(colors)
                    }
                    val brush = remember(shader) { ShaderBrush(shader) }
                    Canvas(Modifier.fillMaxSize()) {
                        shader.setFloatUniform("iResolution", size.width, size.height)
                        shader.applyPhase(motion)
                        shader.setFloatUniform("iBrightness", clampedBrightness)
                        drawRect(brush = brush, alpha = alpha)
                    }
                } else {
                    val brush = remember(clampedBrightness) {
                        val gain = 1.4f * clampedBrightness
                        Brush.linearGradient(listOf(colors.keyLight, colors.midBase, colors.shadowBase).map {
                            Color((it.red * gain).coerceAtMost(1f), (it.green * gain).coerceAtMost(1f),
                                (it.blue * gain).coerceAtMost(1f))
                        })
                    }
                    Canvas(Modifier.fillMaxSize()) { drawRect(brush = brush, alpha = alpha) }
                }
            }
        }
    }
}

// Share the light positions with the refracting icons without copying the screen.
internal class MeshMotion(
    val phase: androidx.compose.runtime.State<Float>?,
    val brightness: Float,
    val opacity: Float = LightFieldOpacity
)

internal val LocalMeshMotion = androidx.compose.runtime.compositionLocalOf<MeshMotion?> { null }

@Composable
internal fun rememberMeshMotion(enabled: Boolean, brightness: Float): MeshMotion {
    val motion = if (enabled) rememberInfiniteTransition(label = "background") else null
    val phase = motion?.animateFloat(
        0f, 6.2831853f, infiniteRepeatable(tween(18000, easing = LinearEasing), RepeatMode.Restart),
        label = "lightOrbit"
    )
    return remember(phase, brightness) { MeshMotion(phase, brightness) }
}

@androidx.annotation.RequiresApi(33)
internal fun RuntimeShader.applyPhase(motion: MeshMotion?) {
    val angle = motion?.phase?.value ?: 0f
    setFloatUniform("iPhase", angle)
}

@androidx.annotation.RequiresApi(33)
internal fun createMeshShader(colors: OrganicMeshPalette): RuntimeShader {
    return RuntimeShader(LIGHT_FIELD_AGSL).apply {
        fun setRgb(name: String, color: Color) {
            setFloatUniform(name, color.red, color.green, color.blue)
        }
        setRgb("uShadow", colors.shadowBase)
        setRgb("uMid", colors.midBase)
        setRgb("uKey", colors.keyLight)
        setRgb("uAccent", colors.accentGlow)
    }
}
