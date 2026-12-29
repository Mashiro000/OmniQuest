package com.omniquest.app.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniquest.app.nav.QuestNavState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 复刻 Libraries.dev Distortion Waves (MIT, Jakub Antalik / DistortionWavesKit)：
 * - 统一有向距离场 (SDF) 驱动：波前主光带（五次平滑前缘 + 呼吸瓣状拖尾）
 * - 波前色散棱镜微光（红/主色/青柔边错位）
 * - 边缘玻璃残留光晕（7 团周期漂移呼吸光块 + 脉冲流光）
 * - 边缘玻璃发丝描边（比光晕稍晚退去的细高光边）
 * - 随波前向外绽放的轻盈微粒
 * - 配色完全跟随当前页面的 OrganicMeshPalette 动态生成
 */
private const val DISTORTION_WAVE_AGSL = """
uniform float2 iResolution;
uniform float2 uOrigin;
uniform float uRadius;
uniform float uClearRadius;
uniform float uHairClearRadius;
uniform float uTime;
uniform float uGlow;
uniform float uRim;
uniform float uSwell;
uniform float uLead;
uniform float uTail;
uniform float uRimWidth;
uniform float uRimSoftness;
uniform float uCornerRadius;
uniform float uHairWidth;
uniform float uAberration;
uniform float3 uColorA;
uniform float3 uColorB;
uniform float3 uColorC;
uniform float3 uColorWarm;
uniform float3 uColorCool;
uniform float uLumpCenters[7];
uniform float uLumpLengths[7];
uniform float uLumpDepths[7];

float sq(float x) { return x * x; }

float continuousRectSDF(float2 p, float2 halfSize, float radius) {
    float a = min(radius * 1.528665, min(halfSize.x, halfSize.y));
    float2 q = abs(p) - (halfSize - a);
    if (q.x <= 0.0 || q.y <= 0.0) {
        return max(abs(p.x) - halfSize.x, abs(p.y) - halfSize.y);
    }
    float n = 3.26;
    float2 u = q / max(a, 1e-3);
    float norm = pow(pow(u.x, n) + pow(u.y, n), 1.0 / n);
    float2 g = pow(max(u / max(norm, 1e-4), float2(1e-4)), float2(n - 1.0));
    return (norm - 1.0) * a / max(length(g), 1e-3);
}

float2 perimeterAt(float2 p, float2 halfSize, float r) {
    float ex = max(halfSize.x - r, 0.0);
    float ey = max(halfSize.y - r, 0.0);
    float arc = 0.5 * 3.14159265 * r;
    float P = max(4.0 * (ex + ey + arc), 1.0);
    float ax = abs(p.x);
    float ay = abs(p.y);
    if (ax > ex && ay > ey) {
        float sx = p.x >= 0.0 ? 1.0 : -1.0;
        float sy = p.y >= 0.0 ? 1.0 : -1.0;
        float2 v = p - float2(sx * ex, sy * ey);
        float a = 0.0;
        float base = 0.0;
        if (p.x >= 0.0 && p.y < 0.0)      { a = atan(v.x, -v.y); base = ex; }
        else if (p.x >= 0.0)              { a = atan(v.y, v.x);  base = ex + arc + 2.0 * ey; }
        else if (p.y >= 0.0)              { a = atan(-v.x, v.y); base = 3.0 * ex + 2.0 * arc + 2.0 * ey; }
        else                              { a = atan(-v.y, -v.x); base = 3.0 * ex + 3.0 * arc + 4.0 * ey; }
        return float2(base + r * clamp(a, 0.0, 1.5707963), P);
    }
    bool side = ax > ex ? true : (ay > ey ? false : (halfSize.x - ax) < (halfSize.y - ay));
    if (side) {
        return float2(p.x >= 0.0 ? ex + arc + (p.y + ey) : 3.0 * ex + 3.0 * arc + 2.0 * ey + (ey - p.y), P);
    }
    return float2(p.y < 0.0 ? (p.x >= 0.0 ? p.x : P + p.x) : ex + 2.0 * arc + 2.0 * ey + (ex - p.x), P);
}

float rimThickness(float s, float P) {
    float t = 0.08;
    for (int i = 0; i < 7; i++) {
        float ds = s - uLumpCenters[i];
        ds -= P * floor(ds / P + 0.5);
        float L = max(uLumpLengths[i], 1.0);
        t += uLumpDepths[i] * exp(-sq(ds / L));
    }
    return t / 1.0498;
}

float3 samplePalette(float u) {
    float f = fract(u) * 3.0;
    if (f < 1.0) {
        float m = f * f * (3.0 - 2.0 * f);
        return mix(uColorA, uColorB, m);
    } else if (f < 2.0) {
        float m = (f - 1.0);
        m = m * m * (3.0 - 2.0 * m);
        return mix(uColorB, uColorC, m);
    } else {
        float m = (f - 2.0);
        m = m * m * (3.0 - 2.0 * m);
        return mix(uColorC, uColorA, m);
    }
}

float dither(float2 p) {
    return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715)))) - 0.5;
}

half4 main(float2 p) {
    float2 size = max(iResolution, float2(1.0));
    float2 c = p - size * 0.5;
    float inset = max(-continuousRectSDF(c, size * 0.5, uCornerRadius), 0.0);

    bool nearEdge = uRim > 0.001 && inset < max(uRimWidth * 6.0, uHairWidth + 3.0);
    if (uGlow <= 0.001 && !nearEdge) return half4(0.0);

    float2 raw = p - uOrigin;
    float l = max(length(raw), 1e-3);
    float angle = atan(raw.y, raw.x);

    // 与原版一致的低频有机波前弯曲，避免死板正圆
    float bend = 0.62 * sin(2.0 * angle + uTime * 1.1) + 0.38 * sin(3.0 * angle - uTime * 1.5 + 1.7);
    float d = l - uRadius + uSwell * bend;

    // 瓣状拖尾调制
    float lobes = 0.5 + 0.5 * sin(2.0 * angle + uTime * 1.4) * cos(angle - uTime * 0.7 + 1.2);
    float u = angle / 6.2831853 + 0.5 + uTime * 0.08;
    float3 baseCol = samplePalette(u);

    // 主波前柔光带（五次平滑前缘 + 幂函数长拖尾）
    float bandA = 0.0;
    float3 bandCol = baseCol;
    if (uGlow > 0.001 && d < uLead) {
        if (d >= 0.0) {
            float k = 1.0 - d / max(uLead, 1.0);
            bandA = k * k * k * (k * (k * 6.0 - 15.0) + 10.0);
        } else {
            float tailLen = uTail * mix(0.6, 1.3, lobes);
            bandA = pow(1.0 - clamp(-d / max(tailLen, 1.0), 0.0, 1.0), 2.3);
        }
        bandA *= uGlow * mix(0.58, 1.0, exp(-inset / 160.0));

        // 模拟原版波前色散：前缘偏暖亮，后缘偏冷深，波峰带一丝柔和白芯
        float warmW = exp(-sq((d - uLead * 0.24) / max(uLead * 0.42, 1.0))) * uAberration;
        float coolW = exp(-sq((d + uTail * 0.22) / max(uTail * 0.38, 1.0))) * uAberration;
        float coreW = exp(-sq(d / max(uLead * 0.34, 1.0))) * 0.42;
        bandCol = mix(bandCol, uColorWarm, clamp(warmW * 0.55, 0.0, 0.7));
        bandCol = mix(bandCol, uColorCool, clamp(coolW * 0.55, 0.0, 0.7));
        bandCol = mix(bandCol, float3(1.0), clamp(coreW, 0.0, 0.55));
    }

    // 边缘玻璃光晕 + 发丝高光描边
    float rimA = 0.0;
    float hairA = 0.0;
    float shimmer = 0.5;
    float3 rimCol = baseCol;
    if (nearEdge) {
        float2 edge = perimeterAt(c, size * 0.5, uCornerRadius);
        float thickness = max(rimThickness(edge.x, edge.y), 0.04);
        float hug = exp(-sq(inset / max(uRimWidth * thickness, 0.5)));
        float reached = 1.0 - smoothstep(-uLead * 0.7, uLead * 0.5, d);
        float kept = smoothstep(-uRimSoftness, uRimSoftness, d + (uRadius - uClearRadius));
        shimmer = 0.5 + 0.5 * sin(uTime * 3.4 - edge.x / edge.y * 12.56637);
        rimA = hug * reached * kept * uRim * mix(1.0, 0.7 + 0.3 * shimmer, 0.6);
        rimCol = samplePalette(edge.x / edge.y + uTime * 0.12);

        if (uHairWidth > 0.0) {
            float line = 1.0 - smoothstep(uHairWidth * 0.5, uHairWidth * 0.5 + 0.9, inset);
            float hairKept = smoothstep(-uRimSoftness, uRimSoftness, d + (uRadius - uHairClearRadius));
            hairA = line * reached * hairKept * uRim * 0.95 * (0.45 + 0.55 * shimmer);
        }
    }

    // 合成（premultiplied alpha）
    float3 rgb = bandCol * bandA + rimCol * rimA;
    float a = bandA + rimA * (1.0 - bandA);

    float3 hairCol = mix(rimCol, float3(1.0), 0.72 + 0.25 * shimmer);
    rgb = hairCol * hairA + rgb * (1.0 - hairA);
    a = hairA + a * (1.0 - hairA);

    rgb += dither(p) / 255.0 * a;
    return half4(clamp(rgb, 0.0, 1.0), clamp(a, 0.0, 1.0));
}
"""

private data class WaveParticle(
    val angle: Float,
    val speed: Float,
    val radius: Float,
    val delay: Float,
    val life: Float,
    val size: Float
)

/**
 * 进程级全窗口波浪触发中心：
 * 将 Distortion Waves 提升到 MainActivity 最外层全窗口 Box 中绘制，
 * 确保波前光带、色散棱镜、边缘光晕与发丝描边完整覆盖整个应用窗口（含左侧栏与所有边缘留白）。
 */
data class DistortionWaveRequest(
    val id: Long,
    val palette: OrganicMeshPalette,
    val originFraction: Offset = Offset(0.5f, 0.5f)
)

object DistortionWaveHostState {
    private val seq = AtomicLong(0L)
    private val _current = MutableStateFlow<DistortionWaveRequest?>(null)
    val current: StateFlow<DistortionWaveRequest?> = _current.asStateFlow()

    fun trigger(
        palette: OrganicMeshPalette,
        originFraction: Offset = Offset(0.5f, 0.5f)
    ) {
        _current.value = DistortionWaveRequest(
            id = seq.incrementAndGet(),
            palette = palette,
            originFraction = originFraction
        )
    }

    fun clear(id: Long) {
        if (_current.value?.id == id) {
            _current.value = null
        }
    }
}

/**
 * 在「清理完成」/「智能优化完成」界面上自动播放一次 Libraries.dev Distortion Waves 动画。
 * - 颜色动态取自当前页面的 [OrganicMeshPalette]；
 * - 尊重全局动画开关与低开销模式；
 * - 完全不拦截触摸事件。
 */
@Composable
fun DistortionWaveOverlay(
    palette: OrganicMeshPalette,
    triggerKey: Any = Unit,
    cornerRadius: Dp = 20.dp,
    originFraction: Offset = Offset(0.5f, 0.5f),
    onFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    if (!animated) {
        LaunchedEffect(triggerKey) { onFinished?.invoke() }
        return
    }

    val progress = remember(triggerKey) { Animatable(0f) }
    val totalDurationSec = 3.25f
    val anticipationSec = 0.22f
    val travelSec = 1.25f

    LaunchedEffect(triggerKey) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = (totalDurationSec * 1000f).toInt(),
                easing = LinearEasing
            )
        )
        onFinished?.invoke()
    }

    val colorA = remember(palette) { palette.keyLight }
    val colorB = remember(palette) { palette.accentGlow }
    val colorC = remember(palette) { lerp(palette.keyLight, Color.White, 0.42f) }
    val colorWarm = remember(palette) { lerp(palette.keyLight, Color(0xFFFFE5B8), 0.35f) }
    val colorCool = remember(palette) { lerp(palette.accentGlow, Color(0xFFB8ECFF), 0.35f) }

    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(DISTORTION_WAVE_AGSL) }.getOrNull()
        } else null
    }
    val shaderBrush = remember(shader) { shader?.let { ShaderBrush(it) } }

    val particles = remember(triggerKey) {
        List(28) { i ->
            val fi = i.toFloat()
            val h1 = fract(sin(fi * 12.9898f + 1.3f) * 43758.5453f)
            val h2 = fract(sin(fi * 78.233f + 4.1f) * 43758.5453f)
            val h3 = fract(sin(fi * 39.425f + 2.7f) * 43758.5453f)
            WaveParticle(
                angle = (i.toFloat() / 28f) * (2f * PI.toFloat()) + (h1 - 0.5f) * 0.35f,
                speed = 0.45f + h2 * 0.65f,
                radius = 40f + h3 * 180f,
                delay = h1 * 0.25f,
                life = 0.9f + h2 * 0.7f,
                size = 1.6f + h3 * 2.8f
            )
        }
    }

    val p = progress.value
    if (p >= 0.999f) return

    val t = p * totalDurationSec
    val sinceLaunch = t - anticipationSec
    val gathered = smoothstep(0f, anticipationSec, t)
    val travelU = (sinceLaunch / travelSec).coerceIn(0f, 1f)
    val moved = cubicOutEase(travelU)
    val settling = 1f - smoothstep(0.68f, 1f, travelU)

    val glow = if (sinceLaunch < 0f) {
        0.32f * gathered
    } else {
        (0.32f + 0.68f * smoothstep(0f, 0.08f, travelU)) * settling * 0.90f
    }
    val rim = 0.90f * smoothstep(0f, 0.14f, travelU) * (1f - smoothstep(0.84f, 1f, p))

    val lumpCenters = remember { FloatArray(7) }
    val lumpLengths = remember { FloatArray(7) }
    val lumpDepths = remember { FloatArray(7) }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val originX = w * originFraction.x
        val originY = h * originFraction.y
        val maxReach = max(
            max(hypot(originX, originY), hypot(w - originX, originY)),
            max(hypot(originX, h - originY), hypot(w - originX, h - originY))
        )
        val startRadius = min(w, h) * 0.08f
        val overshoot = 220f
        val radius = if (sinceLaunch < 0f) {
            startRadius + 44f * (1f - gathered)
        } else {
            startRadius + (maxReach + overshoot - startRadius) * moved
        }

        val rimFadeSec = 2.15f
        val hairFadeSec = 2.45f
        val rimLinger = -0.18f
        val hairLinger = 0.25f
        val rimSoftness = 260f
        val clearStart = startRadius - rimSoftness
        val clearEnd = maxReach + rimSoftness + 60f
        val clearRadius = clearStart + (clearEnd - clearStart) * easeInOutCubic(
            ((sinceLaunch - rimLinger) / rimFadeSec).coerceIn(0f, 1f)
        )
        val hairClearRadius = clearStart + (clearEnd - clearStart) * easeInOutCubic(
            ((sinceLaunch - rimLinger - hairLinger) / hairFadeSec).coerceIn(0f, 1f)
        )

        val cornerPx = cornerRadius.toPx().coerceAtMost(min(w, h) * 0.2f)

        // 计算 7 团漂移呼吸边缘光块（同 WaveRim.swift）
        val ex = max(w / 2f - cornerPx, 0f)
        val ey = max(h / 2f - cornerPx, 0f)
        val perimeter = 4f * (ex + ey + 0.5f * PI.toFloat() * cornerPx)
        for (i in 0 until 7) {
            val fi = i.toFloat()
            val a = fract(sin(fi * 12.9898f + 1.3f) * 43758.5453f)
            val b = fract(sin(fi * 78.233f + 4.1f) * 43758.5453f)
            val c = fract(sin(fi * 39.425f + 2.7f) * 43758.5453f)
            lumpCenters[i] = perimeter * (fi + 0.35f * a) / 7f + t * (-22f + 44f * b) * 2.2f
            lumpLengths[i] = perimeter / 7f * (0.20f + 0.25f * c)
            val breath = 0.42f * sin(t * (1.1f + 1.2f * a) * 1.6f + fi * 2.4f)
            lumpDepths[i] = (0.2f + 2.6f * b) * (1f + breath)
        }

        if (shader != null && shaderBrush != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shader.setFloatUniform("iResolution", w, h)
            shader.setFloatUniform("uOrigin", originX, originY)
            shader.setFloatUniform("uRadius", radius)
            shader.setFloatUniform("uClearRadius", clearRadius)
            shader.setFloatUniform("uHairClearRadius", hairClearRadius)
            shader.setFloatUniform("uTime", t)
            shader.setFloatUniform("uGlow", glow)
            shader.setFloatUniform("uRim", rim)
            shader.setFloatUniform("uSwell", 20f * smoothstep(0f, 0.3f, moved))
            shader.setFloatUniform("uLead", 115f)
            shader.setFloatUniform("uTail", 270f)
            shader.setFloatUniform("uRimWidth", 16.dp.toPx())
            shader.setFloatUniform("uRimSoftness", rimSoftness)
            shader.setFloatUniform("uCornerRadius", cornerPx)
            shader.setFloatUniform("uHairWidth", 1.6.dp.toPx())
            shader.setFloatUniform("uAberration", 0.78f)
            shader.setFloatUniform("uColorA", colorA.red, colorA.green, colorA.blue)
            shader.setFloatUniform("uColorB", colorB.red, colorB.green, colorB.blue)
            shader.setFloatUniform("uColorC", colorC.red, colorC.green, colorC.blue)
            shader.setFloatUniform("uColorWarm", colorWarm.red, colorWarm.green, colorWarm.blue)
            shader.setFloatUniform("uColorCool", colorCool.red, colorCool.green, colorCool.blue)
            shader.setFloatUniform("uLumpCenters", lumpCenters)
            shader.setFloatUniform("uLumpLengths", lumpLengths)
            shader.setFloatUniform("uLumpDepths", lumpDepths)
            drawRect(brush = shaderBrush)
        } else {
            // API < 33 降级：柔和扩圈 + 边缘高光
            if (glow > 0.01f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.70f to colorB.copy(alpha = glow * 0.25f),
                            0.92f to colorC.copy(alpha = glow * 0.55f),
                            1.0f to Color.Transparent
                        ),
                        center = Offset(originX, originY),
                        radius = max(radius, 1f)
                    ),
                    center = Offset(originX, originY),
                    radius = max(radius, 1f)
                )
            }
            if (rim > 0.01f) {
                drawRoundRect(
                    color = colorC.copy(alpha = rim * 0.45f),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }

        // 随波前绽放的轻盈微粒
        if (sinceLaunch > 0f) {
            particles.forEach { pt ->
                val localT = sinceLaunch - pt.delay
                if (localT in 0f..pt.life) {
                    val u = localT / pt.life
                    val alpha = sin(u * PI.toFloat()).pow(0.8f) * 0.72f
                    val dist = startRadius + pt.radius * pt.speed * cubicOutEase(u) + maxReach * 0.35f * u
                    val px = originX + cos(pt.angle) * dist
                    val py = originY + sin(pt.angle) * dist
                    if (px in 0f..w && py in 0f..h) {
                        drawCircle(
                            color = colorC.copy(alpha = alpha),
                            radius = pt.size.dp.toPx() * (1f - 0.3f * u),
                            center = Offset(px, py)
                        )
                    }
                }
            }
        }
    }
}

private fun smoothstep(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun cubicOutEase(x: Float): Float {
    val t = 1f - x.coerceIn(0f, 1f)
    return 1f - t * t * t
}

private fun easeInOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3f) / 2f
}

private fun fract(x: Float): Float = x - kotlin.math.floor(x)
