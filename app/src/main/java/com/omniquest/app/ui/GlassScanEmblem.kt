package com.omniquest.app.ui

import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.omniquest.app.nav.QuestNavState
import kotlin.math.cos
import kotlin.math.sin

@RequiresApi(33)
@Composable
internal fun GlassScanEmblem(style: EmblemStyle, scanning: Boolean, modifier: Modifier) {
    val motion = LocalMeshMotion.current
    val palette = when (style) {
        EmblemStyle.PRISM_ORBIT -> OrganicMeshPalettes.SmartOverview
        EmblemStyle.HEX_CLEANER -> OrganicMeshPalettes.Cleaner
        EmblemStyle.LENS_RADAR -> OrganicMeshPalettes.SpaceLens
        EmblemStyle.APP_GRID -> OrganicMeshPalettes.Startup
        EmblemStyle.GUARD_SHIELD -> OrganicMeshPalettes.BackgroundGuard
        EmblemStyle.STARTUP_POWER -> OrganicMeshPalettes.Startup
        EmblemStyle.GAME_TUNING -> OrganicMeshPalettes.GameTuning
    }
    val backdrop = remember(palette) { createMeshShader(palette) }
    val glass = remember(style) {
        RuntimeShader(GLASS_COMMON + shapeSource(style) + GLASS_SURFACE).apply {
            val tint = palette.keyLight
            setFloatUniform("tint", tint.red, tint.green, tint.blue)
        }
    }
    val brush = remember(glass) { ShaderBrush(glass) }
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    val phase = if (animated) {
        rememberInfiniteTransition(label = "glass").animateFloat(
            0f, 1f, infiniteRepeatable(tween(if (scanning) 1800 else 12500, easing = LinearEasing)),
            label = "reflection"
        )
    } else null
    var origin by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(Offset(1f, 1f)) }
    var target by remember { mutableStateOf(Offset.Zero) }
    val direction by animateOffsetAsState(
        target,
        animationSpec = spring(
            dampingRatio = 0.84f,
            stiffness = if (target == Offset.Zero) 170f else 520f,
            visibilityThreshold = Offset(0.001f, 0.001f)
        ),
        label = "glassTilt"
    )
    Canvas(
        modifier
            .onGloballyPositioned { coordinates ->
                origin = coordinates.positionInRoot()
                var root = coordinates
                while (true) root = root.parentLayoutCoordinates ?: break
                viewport = Offset(root.size.width.toFloat(), root.size.height.toFloat())
            }
            // Pointer coordinates stay in the fixed viewport of the 3D scene.
            .pointerInput(animated) {
                if (!animated) return@pointerInput
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Enter, PointerEventType.Move, PointerEventType.Press -> {
                                    val point = event.changes.firstOrNull()?.position ?: continue
                                    val half = size.width.coerceAtLeast(1) * 0.5f
                                    val delta = (point - Offset(half, half)) / (half * 0.83f)
                                    target = delta / maxOf(1f, delta.getDistance())
                                }
                                PointerEventType.Exit, PointerEventType.Release -> target = Offset.Zero
                            }
                        }
                    }
                } finally {
                    target = Offset.Zero
                }
            }
    ) {
        val aim = if (animated) direction else Offset.Zero
        val t = phase?.value ?: 0f
        val angle = t * 6.283185f
        backdrop.applyPhase(motion)
        backdrop.setFloatUniform("iResolution", viewport.x, viewport.y)
        backdrop.setFloatUniform("iBrightness", motion?.brightness?.coerceIn(.15f, 1f) ?: .68f)
        glass.setInputShader("field", backdrop)
        glass.setFloatUniform("origin", origin.x, origin.y)
        glass.setFloatUniform("extent", size.minDimension)
        glass.setFloatUniform("aim", aim.x, aim.y)
        glass.setFloatUniform("light", .12f * sin(angle), .07f * cos(angle))
        glass.setFloatUniform("scan", if (scanning && phase != null) t * 2.2f - 1.1f else -3f)
        glass.setFloatUniform("mesh", if (motion == null) 0f else 1f)
        drawRect(brush)
    }
}

// Distances use the outer lens half-width as one unit. Compile only the active glyph.
private const val GLASS_COMMON = """
uniform shader field;
uniform float2 origin;
uniform float extent;
uniform float3 tint;
uniform float2 light;
uniform float2 aim;
uniform float scan;
uniform float mesh;

float bell(float x) { return exp(-x*x); }
float lineDist(float2 p, float2 a, float2 b) {
    float2 ab = b-a;
    return length(p-a-ab*clamp(dot(p-a,ab)/dot(ab,ab),0.0,1.0));
}
float boxDist(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p)-halfSize+radius;
    return length(max(q,0.0))+min(max(q.x,q.y),0.0)-radius;
}
float joinDist(float a, float b) {
    float k = max(0.042-abs(a-b),0.0);
    return min(a,b)-k*k/0.168;
}
"""

private fun shapeSource(style: EmblemStyle) = when (style) {
    EmblemStyle.LENS_RADAR -> """
float glyph(float2 p) {
    p += float2(0.065);
    return joinDist(abs(length(p)-0.342)-0.079,
        lineDist(p,float2(0.25),float2(0.47))-0.082);
}
"""
    EmblemStyle.APP_GRID -> """
float glyph(float2 p) {
    return boxDist(abs(p)-float2(0.24),float2(0.193),0.078);
}
"""
    EmblemStyle.PRISM_ORBIT -> """
float glyph(float2 p) {
    float2 q = abs(p);
    float bracket = boxDist(q-float2(0.37,0.30),float2(0.125,0.12),0.07);
    bracket = max(bracket, -boxDist(q-float2(0.30,0.23),float2(0.085,0.08),0.03));
    float pulse = min(lineDist(p,float2(-0.41,0.0),float2(-0.19,0.0)),
                      lineDist(p,float2(0.19,0.0),float2(0.41,0.0)));
    pulse = min(pulse,lineDist(p,float2(-0.19,0.0),float2(-0.075,-0.245)));
    pulse = min(pulse,lineDist(p,float2(-0.075,-0.245),float2(0.075,0.245)));
    pulse = min(pulse,lineDist(p,float2(0.075,0.245),float2(0.19,0.0)));
    return min(pulse-0.063,bracket);
}
"""
    EmblemStyle.GUARD_SHIELD -> """
float glyph(float2 p) {
    float shield = boxDist(p - float2(0.0, 0.04), float2(0.32, 0.36), 0.14);
    float core = boxDist(p - float2(0.0, 0.04), float2(0.14, 0.18), 0.06);
    return max(shield, -core * 0.65);
}
"""
    EmblemStyle.STARTUP_POWER -> """
float glyph(float2 p) {
    float ring = abs(length(p - float2(0.0, 0.03)) - 0.33) - 0.072;
    float stem = lineDist(p, float2(0.0, -0.45), float2(0.0, -0.02)) - 0.068;
    return min(ring, stem);
}
"""
    EmblemStyle.GAME_TUNING -> """
float glyph(float2 p) {
    float body = boxDist(p, float2(0.42, 0.24), 0.16);
    float hBar = lineDist(p, float2(-0.27, 0.0), float2(-0.09, 0.0)) - 0.05;
    float vBar = lineDist(p, float2(-0.18, -0.09), float2(-0.18, 0.09)) - 0.05;
    float dPad = min(hBar, vBar);
    return max(body * 0.85, -dPad * 0.55);
}
"""
    EmblemStyle.HEX_CLEANER -> """
float glyph(float2 p) {
    float2 q = float2(0.82*p.x+0.57*p.y,-0.57*p.x+0.82*p.y);
    float handle = lineDist(q,float2(0.0,-0.53),float2(0.0,0.02))-0.074;
    float cap = boxDist(q-float2(0.0,0.055),float2(0.266,0.083),0.065);
    float bristles = boxDist(float2(q.x/(0.9+0.6*q.y),q.y-0.324),float2(0.285,0.145),0.054);
    float slot = lineDist(float2(abs(q.x),q.y),float2(0.105,0.367),float2(0.13,0.53))-0.028;
    float2 s = abs(p-float2(-0.33,-0.286));
    float sparkle = (s.x+s.y-0.13)*0.707;
    return min(min(joinDist(cap,handle),max(bristles,-slot)),sparkle);
}
"""
}

private const val GLASS_SURFACE = """
float extrude(float d, float z, float depth, float bevel) {
    float2 q=float2(d,abs(z)-depth)+bevel;
    return length(max(q,0.0))+min(max(q.x,q.y),0.0)-bevel;
}

// One continuous surface, including the fillet at the foot of the relief.
float solid(float3 p) {
    float body=extrude(boxDist(p.xy,float2(1.0),0.43),p.z,0.155,0.13);
    if (max(abs(p.x),abs(p.y))>0.80 || p.z<0.10) return body;
    float relief=extrude(glyph(p.xy/1.2)*1.2,p.z-0.154,0.072,0.069);
    return joinDist(body,relief);
}

half4 main(float2 xy) {
    float scale=extent*0.415;
    float2 screen=(xy-extent*0.5)/scale;
    if (boxDist(screen,float2(1.0),0.43)>0.055) return half4(0.0);

    // Orthographic rays in object space. Shortest rotation from +Z avoids roll.
    float2 s=aim*0.25;
    float c=sqrt(1.0-dot(s,s));
    float2 base=screen+s*dot(screen,s)/(c*(1.0+c));
    float3 ray=float3(-s,c);
    float3 p=float3(base,0.0)+ray*(0.24/c);
    float aa=1.0/scale;
    float d=solid(p);
    for (int i=0;i<12;++i) {
        if (d<0.0006 || p.z < -0.16) break;
        p-=ray*d;
        d=solid(p);
    }
    if (d>aa) return half4(0.0);
    float3 e=float3(max(0.006,1.45*aa),0.0,0.0);
    float3 local=normalize(float3(solid(p+e)-solid(p-e),
        solid(p+e.yxz)-solid(p-e.yxz),solid(p+e.zyx)-solid(p-e.zyx)));
    float3 n=float3(local.xy+s*(local.z-dot(s,local.xy)/(1.0+c)),dot(ray,local));

    // Snell refraction to the back plane, sampling the animated page only once.
    float3 transmitted=refract(-ray,local,0.69);
    float travel=(p.z+0.155)/max(0.25,-transmitted.z);
    float3 exitPoint=p+transmitted*travel;
    float2 uv=exitPoint.xy+s*(exitPoint.z-dot(s,exitPoint.xy)/(1.0+c));
    float3 bg=float3(field.eval(origin+extent*0.5+scale*uv).rgb);
    bg=mix(float3(0.31-0.12*uv.y+0.04*uv.x),bg,mesh);
    float height=smoothstep(0.155,0.226,p.z);
    float grazing=clamp(1.0-n.z,0.0,1.0);
    float2 l=n.xy+screen*0.21-light;
    float f=l.y+0.52*l.x;
    float r=l.x-0.39*l.y;
    float shine=0.62*bell((f+0.57)/0.105)*bell((r+0.24)/0.78)
        +0.35*bell((r-0.66)/0.14)*bell((l.y+0.14)/0.56)
        +0.57*bell((f-0.72)/0.13)*bell((r-0.21)/0.68)
        +0.12*bell((f+0.26)/0.18)*bell((r+0.22)/0.52)
        +mix(0.62,0.25,1.0-smoothstep(0.75,0.85,max(abs(p.x),abs(p.y))))*grazing*grazing+0.09*bell((grazing-0.23)/0.14);
    float3 col=mix(bg,tint,0.065*height)*(1.02+0.08*height-0.42*grazing-0.11*n.y);
    col=mix(col,float3(1.0),clamp(shine+0.035+0.055*height,0.0,1.0));
    col+=0.34*bell((p.y-scan)/0.09);
    float alpha=1.0-smoothstep(0.0006,aa,d);
    return half4(half3(clamp(col,0.0,1.0)*alpha),half(alpha));
}
"""
