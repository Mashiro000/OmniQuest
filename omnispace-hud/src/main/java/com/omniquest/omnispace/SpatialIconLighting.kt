package com.omniquest.omnispace

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.icu.text.BreakIterator
import android.text.TextPaint
import android.text.TextUtils
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.AddressMode
import com.meta.spatial.runtime.AlphaMode
import com.meta.spatial.runtime.BlendMode
import com.meta.spatial.runtime.DepthWrite
import com.meta.spatial.runtime.Filter
import com.meta.spatial.runtime.MaterialSidedness
import com.meta.spatial.runtime.SamplerConfig
import com.meta.spatial.runtime.Scene
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMaterialAttribute
import com.meta.spatial.runtime.SceneMaterialDataType
import com.meta.spatial.runtime.SceneMesh
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.runtime.VertexLayout
import kotlin.math.abs

/** Computed shadow transform & alpha parameters for a floating 3D icon tile. */
data class IconShadowVisual(
    val offsetX: Float,
    val offsetY: Float,
    val offsetZ: Float,
    val scale: Float,
    val alpha: Float,
)

/**
 * Pure JVM throttle + epsilon gate for scene.setLightingEnvironment(...) calls.
 * Prevents per-frame lighting churn/flicker by capping updates to <= 10 Hz and only
 * applying when luminance, tint, or light direction changes meaningfully.
 */
class SceneLightingThrottle(
    private val minIntervalMs: Long = 120L,
    private val lumEpsilon: Float = 0.008f,
    private val tintEpsilon: Float = 0.008f,
    private val dirEpsilon: Float = 0.015f,
) {
    private var lastApplied: AmbientLightState? = null
    private var lastAppliedMs: Long = Long.MIN_VALUE / 2
    var applyCount: Int = 0
        private set

    fun shouldApply(light: AmbientLightState, nowMs: Long): Boolean {
        val prev = lastApplied
        if (prev == null) {
            lastApplied = light
            lastAppliedMs = nowMs
            applyCount++
            return true
        }
        if (nowMs - lastAppliedMs < minIntervalMs) return false
        val changed =
            abs(light.luminance - prev.luminance) >= lumEpsilon ||
                abs(light.brightnessGain - prev.brightnessGain) >= lumEpsilon ||
                abs(light.ambientTint.x - prev.ambientTint.x) >= tintEpsilon ||
                abs(light.ambientTint.y - prev.ambientTint.y) >= tintEpsilon ||
                abs(light.ambientTint.z - prev.ambientTint.z) >= tintEpsilon ||
                abs(light.lightDirection.x - prev.lightDirection.x) >= dirEpsilon ||
                abs(light.lightDirection.y - prev.lightDirection.y) >= dirEpsilon ||
                abs(light.lightDirection.z - prev.lightDirection.z) >= dirEpsilon
        if (!changed) return false
        lastApplied = light
        lastAppliedMs = nowMs
        applyCount++
        return true
    }

    fun reset() {
        lastApplied = null
        lastAppliedMs = Long.MIN_VALUE / 2
        applyCount = 0
    }
}

/**
 * Drives Meta Spatial SDK scene PBR lighting and 3D icon material/shadow shading
 * from [AmbientLightState] so icons integrate naturally with the real room without flicker.
 */
object SpatialIconLighting {

    /**
     * 384x384 canvas with centered 240x240 icon (72px pure transparent padding on every side = 37.5%
     * total padding > 30%), preventing square quad clipping during continuous shader blur.
     */
    const val ICON_CANVAS_PX = 384
    const val ICON_CONTENT_PX = 240
    const val ICON_QUAD_SCALE = ICON_CANVAS_PX.toFloat() / ICON_CONTENT_PX.toFloat() // 1.6f

    /** Sharp trilinear sampler with slight negative LOD bias (-0.4f) for crisp 3D icons & text. */
    val CRISP_SAMPLER = SamplerConfig(
        Filter.LINEAR,
        Filter.LINEAR,
        Filter.LINEAR,
        AddressMode.CLAMP_TO_EDGE,
        AddressMode.CLAMP_TO_EDGE,
        -0.4f,
    )

    fun createCrispTexture(bitmap: Bitmap): SceneTexture = SceneTexture(bitmap, CRISP_SAMPLER)

    /**
     * Initializes static Spatial SDK scene lighting ONCE in onSceneReady() with environmentIntensity = 0f.
     * Calling setLightingEnvironment() repeatedly on ticks triggers AetherManager lighting rebuilds
     * that cause visible frame flickering; real-time room lighting is instead applied cleanly to
     * 3D icon materials and dynamic shadows.
     */
    fun applySceneLighting(scene: Scene, light: AmbientLightState) {
        scene.setLightingEnvironment(
            ambientColor = Vector3(0.55f, 0.65f, 0.80f),
            sunColor = Vector3(1.65f, 1.80f, 2.00f),
            sunDirection = Vector3(
                light.lightDirection.x,
                light.lightDirection.y,
                light.lightDirection.z,
            ),
            environmentIntensity = 0f,
        )
    }

    /**
     * Creates a single-sided quad facing -Z (toward the viewer at origin looking along +Z)
     * with normal (0, 0, -1) and upright, non-mirrored UVs.
     * Note: SceneMesh.singleSidedQuad faces +Z (away from the viewer) and gets back-face culled!
     */
    fun createViewerFacingQuad(halfWidth: Float, halfHeight: Float, material: SceneMaterial): SceneMesh {
        val positions = floatArrayOf(
            -halfWidth, -halfHeight, 0f,
            halfWidth, -halfHeight, 0f,
            halfWidth, halfHeight, 0f,
            -halfWidth, halfHeight, 0f,
        )
        val normals = floatArrayOf(
            0f, 0f, -1f,
            0f, 0f, -1f,
            0f, 0f, -1f,
            0f, 0f, -1f,
        )
        val uvs = floatArrayOf(
            0f, 1f,
            1f, 1f,
            1f, 0f,
            0f, 0f,
        )
        val colors = intArrayOf(-1, -1, -1, -1)
        // Reversed winding relative to singleSidedQuad so front face points toward -Z (viewer).
        val indices = intArrayOf(0, 2, 1, 0, 3, 2)
        val materialRanges = intArrayOf(0, 6)
        return SceneMesh.meshWithMaterials(
            positions,
            normals,
            uvs,
            colors,
            indices,
            materialRanges,
            arrayOf(material),
            true,
        )
    }

    /**
     * Creates a custom GLSL shader material (`shaders/icon_blur`) supporting continuous radial
     * Gaussian blur (`blurParams.x`) and smooth multiplicative alpha/tint (`tintAlpha`).
     * Falls back to `TEXTURED_UNLIT_SHADER` only if custom shaders are unsupported.
     */
    @OptIn(com.meta.spatial.core.SpatialSDKExperimentalAPI::class)
    fun createIconBlurMaterial(texture: SceneTexture, renderOrder: Int = 20): SceneMaterial {
        val mat = if (SceneMaterial.supportsCustomShaders()) {
            SceneMaterial.custom(
                shader = "shaders/icon_blur",
                params = arrayOf(
                    SceneMaterialAttribute("albedoSampler", SceneMaterialDataType.Texture2D),
                    SceneMaterialAttribute("tintAlpha", SceneMaterialDataType.Vector4),
                    SceneMaterialAttribute("blurParams", SceneMaterialDataType.Vector4),
                ),
                alphaMode = AlphaMode.TRANSLUCENT,
                vertexLayout = VertexLayout.COMPACT,
            ).apply {
                setAttribute("albedoSampler", texture)
                setAttribute("tintAlpha", Vector4(1f, 1f, 1f, 1f))
                setAttribute("blurParams", Vector4(0f, 0f, 0f, 0f))
            }
        } else {
            SceneMaterial(texture, AlphaMode.TRANSLUCENT, SceneMaterial.TEXTURED_UNLIT_SHADER).apply {
                setUnlit(true)
            }
        }
        return mat.apply {
            setBlendMode(BlendMode.TRANSLUCENT)
            setDepthWrite(DepthWrite.DISABLE)
            setSidedness(MaterialSidedness.DOUBLE_SIDED)
            setRenderOrder(renderOrder)
        }
    }

    /** Binds a texture to either a custom `icon_blur` material or a standard fallback material. */
    fun setMaterialTexture(material: SceneMaterial, texture: SceneTexture) {
        if (material.params?.isNotEmpty() == true) {
            material.setAttribute("albedoSampler", texture)
        } else {
            material.setAlbedoTexture(texture)
        }
    }

    /**
     * Creates a clean translucent icon material modulated by real-time ambient luminance & tint.
     */
    @OptIn(com.meta.spatial.core.SpatialSDKExperimentalAPI::class)
    fun createPbrIconMaterial(texture: SceneTexture, renderOrder: Int = 20): SceneMaterial =
        createIconBlurMaterial(texture, renderOrder)

    /**
     * Updates a custom `icon_blur` (or fallback) material's tint, continuous alpha, and blur radius.
     */
    fun setMaterialTintAlphaBlur(
        material: SceneMaterial,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
        blurRadiusUv: Float = 0f,
    ) {
        val alpha = a.coerceIn(0f, 1f)
        val tintR = r.coerceIn(0f, 1.2f)
        val tintG = g.coerceIn(0f, 1.2f)
        val tintB = b.coerceIn(0f, 1.2f)
        if (material.params?.isNotEmpty() == true) {
            material.setAttribute("tintAlpha", Vector4(tintR, tintG, tintB, alpha))
            material.setAttribute("blurParams", Vector4(blurRadiusUv.coerceIn(0f, 0.06f), 0f, 0f, 0f))
        } else {
            material.setAttribute("albedoFactor", Vector4(tintR * alpha, tintG * alpha, tintB * alpha, alpha))
        }
    }

    fun setMaterialTintAlpha(material: SceneMaterial, r: Float, g: Float, b: Float, a: Float) =
        setMaterialTintAlphaBlur(material, r, g, b, a, 0f)

    /** Updates a 3D icon material's ambient luminance, room tint, continuous alpha, and blur radius. */
    fun applyIconMaterialLighting(
        material: SceneMaterial,
        light: AmbientLightState,
        alpha: Float,
        blurRadiusUv: Float = 0f,
    ) {
        val gain = light.brightnessGain.coerceIn(0.70f, 1.14f)
        val r = (light.ambientTint.x * gain).coerceIn(0f, 1.15f)
        val g = (light.ambientTint.y * gain).coerceIn(0f, 1.15f)
        val b = (light.ambientTint.z * gain).coerceIn(0f, 1.15f)
        setMaterialTintAlphaBlur(material, r, g, b, alpha, blurRadiusUv)
    }

    /** Creates a soft translucent drop-shadow material placed strictly behind a 3D icon. */
    @OptIn(com.meta.spatial.core.SpatialSDKExperimentalAPI::class)
    fun createShadowMaterial(shadowTexture: SceneTexture, renderOrder: Int = 10): SceneMaterial =
        createIconBlurMaterial(shadowTexture, renderOrder)

    /**
     * Computes dynamic contact/drop shadow offset, spread scale, and opacity based on
     * dominant room light direction and hover Z-lift [0..1].
     * For Home tiles (free in 3D space), shadow sits behind icon at +Z ([baseDepthZ] = 0.018m).
     */
    fun computeShadowVisual(
        light: AmbientLightState,
        hoverLift: Float,
        iconAlpha: Float,
        baseDepthZ: Float = 0.018f,
    ): IconShadowVisual {
        val lift = hoverLift.coerceIn(0f, 1f)
        val shiftMag = 0.005f + 0.007f * lift
        val offsetX = (light.lightDirection.x * shiftMag).coerceIn(-0.012f, 0.012f)
        val offsetY = (light.lightDirection.y * shiftMag - 0.003f).coerceIn(-0.012f, 0.008f)
        val offsetZ = baseDepthZ + 0.004f * lift
        val scale = 1.05f + 0.14f * lift
        val baseShadowAlpha = (0.24f + 0.10f * light.luminance) * (1f - 0.32f * lift)
        return IconShadowVisual(
            offsetX = offsetX,
            offsetY = offsetY,
            offsetZ = offsetZ,
            scale = scale,
            alpha = (baseShadowAlpha * iconAlpha).coerceIn(0f, 0.38f),
        )
    }

    /**
     * Renders a Home Screen app icon clipped to [cornerPercent] (12..50%, matching 2D HomeScreen.kt)
     * inside a centered [contentPx]x[contentPx] box on a [canvasPx]x[canvasPx] transparent canvas.
     * The generous pure-transparent margin prevents square boundary clipping when shader blur expands.
     */
    fun renderHomeIconBitmap(
        source: Bitmap,
        cornerPercent: Int = 50,
        canvasPx: Int = ICON_CANVAS_PX,
        contentPx: Int = ICON_CONTENT_PX,
    ): Bitmap {
        val out = Bitmap.createBitmap(canvasPx, canvasPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val pad = (canvasPx - contentPx) / 2f
        val rect = RectF(pad, pad, pad + contentPx, pad + contentPx)
        val pct = cornerPercent.coerceIn(0, 50) / 100f
        val corner = rect.width() * pct
        val path = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val save = canvas.saveLayer(rect, null)
        canvas.drawPath(path, maskPaint)
        canvas.drawBitmap(
            source,
            null,
            rect,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            },
        )
        canvas.restoreToCount(save)
        return out
    }

    /**
     * Renders a clean macOS Squircle-masked icon for the Dock (23% corner radius, no harsh border).
     */
    fun renderDockSquircleBitmap(source: Bitmap, sizePx: Int = 256): Bitmap =
        renderHomeIconBitmap(source, cornerPercent = 23, canvasPx = sizePx, contentPx = sizePx - 4)

    /** Generates a soft radial drop-shadow texture used behind floating 3D icons. */
    fun createSoftShadowBitmap(sizePx: Int = 128): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val radius = sizePx * 0.48f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(0xB8000000.toInt(), 0x62000000, 0x1E000000, 0x00000000),
                floatArrayOf(0f, 0.42f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, radius, paint)
        return bmp
    }

    const val LABEL_BITMAP_WIDTH = 640
    const val LABEL_BITMAP_HEIGHT = 120
    const val MAX_LABEL_CHARS = 12

    /** Truncates [label] to at most [maxChars] grapheme clusters (never exceeding 12 chars). */
    fun truncateLabel(label: String, maxChars: Int = MAX_LABEL_CHARS): String {
        val trimmed = label.trim()
        if (trimmed.length <= maxChars) return trimmed
        val it = BreakIterator.getCharacterInstance()
        it.setText(trimmed)
        var count = 0
        var end = 0
        while (count < maxChars) {
            val next = it.next()
            if (next == BreakIterator.DONE) return trimmed
            end = next
            count++
        }
        return trimmed.substring(0, end)
    }

    /** Renders a high-DPI crisp single-line label bitmap (max 12 chars, exact 16:3 aspect). */
    fun renderLabelBitmap(
        label: String,
        labelSizeSp: Int = 14,
        widthPx: Int = LABEL_BITMAP_WIDTH,
        heightPx: Int = LABEL_BITMAP_HEIGHT,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val spScale = (labelSizeSp.coerceIn(10, 18) / 14f)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
            textSize = (heightPx * 0.44f * spScale).coerceIn(36f, 68f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            setShadowLayer(5.5f, 0f, 2.0f, 0xAA000000.toInt())
        }
        val capped = truncateLabel(label, MAX_LABEL_CHARS)
        val fitted = TextUtils.ellipsize(
            capped,
            textPaint,
            widthPx - 28f,
            TextUtils.TruncateAt.END,
        ).toString()
        val y = heightPx / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(fitted, widthPx / 2f, y, textPaint)
        return bmp
    }
}
