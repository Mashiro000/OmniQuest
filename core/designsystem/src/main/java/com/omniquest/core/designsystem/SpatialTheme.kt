package com.omniquest.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 空间界面的语义颜色令牌。
 *
 * 依据 Quest 移植规则第 3 节引用的「材质与文字」规范：
 * 常规交互控件默认使用**半透明纯白玻璃**配纯白文字，悬停与选中通过亮度/透明度层级区分；
 * 高饱和彩色只用于明确的状态警示，不作为常规控件底色。
 */
@Immutable
data class SpatialTokens(
    val isDark: Boolean,
    val glassOpacity: Float,
    val sidebarOpacity: Float,
    val blurStrength: Float,
    val lowOverheadMode: Boolean,
    val animationsEnabled: Boolean,

    /** 是否绘制高光描边（规则 2：贴附子窗口默认去除，由 `questGlassSpecularHighlight` 控制）。 */
    val glassSpecularHighlight: Boolean,

    // 表面：主窗口底色保持半透明，真实房间由 Horizon OS 合成。
    val windowSurface: Color,
    /** 贴附子窗口/装饰胶囊的不透明环境玻璃底（规则 2 的 `animatedPanelBaseColor`）。 */
    val panelBaseColor: Color,
    val cardSurface: Color,
    val cardElevated: Color,
    /** selected 态才允许使用的纯白不透明填充。 */
    val selectedFill: Color,
    val hoverFill: Color,
    val pressedFill: Color,
    val rimTopLight: Color,
    val rimBottomLight: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    // 语义状态色：仅用于警示与状态标记，不做常规控件底色。
    val accentBlue: Color,
    val accentCyan: Color,
    val accentGreen: Color,
    val accentAmber: Color,
    val accentRed: Color,
    val accentPurple: Color,
    val divider: Color
)

val LocalSpatialTokens = compositionLocalOf {
    buildSpatialTokens(
        isDark = true,
        glassOpacity = 0.72f,
        blurStrength = 1.0f,
        lowOverheadMode = false,
        animationsEnabled = true,
        glassSpecularHighlight = false
    )
}

fun buildSpatialTokens(
    isDark: Boolean,
    glassOpacity: Float,
    blurStrength: Float,
    lowOverheadMode: Boolean,
    animationsEnabled: Boolean,
    glassSpecularHighlight: Boolean = false,
    sidebarOpacity: Float = 0.24f,
    ambientColor: Color? = null
): SpatialTokens {
    val alpha = glassOpacity.coerceIn(0f, 1f)
    val panel = if (isDark) Color(0xFF1A202B) else Color(0xFFF7F9FC)
    val window = if (isDark) Color(0xFF10141B) else Color(0xFFF3F6FB)
    val ambientTint = ambientColor?.let {
        lerp(if (isDark) Color(0xFF12161E) else Color.White, it, if (isDark) 0.58f else 0.36f)
    }
    val panelColor = ambientTint?.let { lerp(panel, it, 0.85f) } ?: panel
    val windowColor = ambientTint?.let { lerp(window, it, 0.72f) } ?: window
    return if (isDark) {
        SpatialTokens(
            isDark = true,
            glassOpacity = alpha,
            sidebarOpacity = sidebarOpacity.coerceIn(0f, 1f),
            blurStrength = blurStrength,
            lowOverheadMode = lowOverheadMode,
            animationsEnabled = animationsEnabled && !lowOverheadMode,
            glassSpecularHighlight = glassSpecularHighlight,
            // 主窗口：透明窗口 + 半透明底色，真实房间由系统合成后透出。
            windowSurface = windowColor.copy(alpha = alpha),
            panelBaseColor = panelColor,
            cardSurface = Color.White.copy(alpha = 0.085f),
            cardElevated = Color.White.copy(alpha = 0.14f),
            selectedFill = Color.White,
            hoverFill = Color.White.copy(alpha = 0.16f),
            pressedFill = Color.White.copy(alpha = 0.24f),
            rimTopLight = Color.White.copy(alpha = 0.34f),
            rimBottomLight = Color.White.copy(alpha = 0.07f),
            textPrimary = Color(0xFFF5F7FA),
            textSecondary = Color(0xFFD0D7E2).copy(alpha = 0.78f),
            textTertiary = Color(0xFFAEB8C7).copy(alpha = 0.56f),
            accentBlue = Color(0xFF38A3FF),
            accentCyan = Color(0xFF64D2FF),
            accentGreen = Color(0xFF30D158),
            accentAmber = Color(0xFFFFB340),
            accentRed = Color(0xFFFF5A52),
            accentPurple = Color(0xFFBF5AF2),
            divider = Color.White.copy(alpha = 0.11f)
        )
    } else {
        SpatialTokens(
            isDark = false,
            glassOpacity = alpha,
            sidebarOpacity = sidebarOpacity.coerceIn(0f, 1f),
            blurStrength = blurStrength,
            lowOverheadMode = lowOverheadMode,
            animationsEnabled = animationsEnabled && !lowOverheadMode,
            glassSpecularHighlight = glassSpecularHighlight,
            windowSurface = windowColor.copy(alpha = alpha),
            panelBaseColor = panelColor,
            cardSurface = Color.White.copy(alpha = 0.58f),
            cardElevated = Color.White.copy(alpha = 0.80f),
            selectedFill = Color.White,
            hoverFill = Color(0xFF0F172A).copy(alpha = 0.07f),
            pressedFill = Color(0xFF0F172A).copy(alpha = 0.12f),
            rimTopLight = Color.White.copy(alpha = 0.90f),
            rimBottomLight = Color(0xFF0F172A).copy(alpha = 0.08f),
            textPrimary = Color(0xFF0F172A),
            textSecondary = Color(0xFF334155).copy(alpha = 0.82f),
            textTertiary = Color(0xFF64748B).copy(alpha = 0.72f),
            accentBlue = Color(0xFF007AFF),
            accentCyan = Color(0xFF0EA5E9),
            accentGreen = Color(0xFF22C55E),
            accentAmber = Color(0xFFF59E0B),
            accentRed = Color(0xFFEF4444),
            accentPurple = Color(0xFF9333EA),
            divider = Color(0xFF0F172A).copy(alpha = 0.09f)
        )
    }
}

/**
 * 空间界面排版。规则 1 要求左侧分类用 `bodyMedium` 标题、设置项标题 16sp Medium。
 */
private val SpatialTypography = Typography(
    displaySmall = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    headlineSmall = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp),
    labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
)

@Composable
fun OmniQuestSpatialTheme(
    themeMode: String = "DARK",
    glassOpacity: Float = 0.72f,
    blurStrength: Float = 1.0f,
    lowOverheadMode: Boolean = false,
    animationsEnabled: Boolean = true,
    glassSpecularHighlight: Boolean = false,
    sidebarOpacity: Float = 0.24f,
    ambientColor: Color? = null,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        "LIGHT" -> false
        "SYSTEM" -> isSystemInDarkTheme()
        else -> true
    }
    val tokens = buildSpatialTokens(
        dark, glassOpacity, blurStrength, lowOverheadMode, animationsEnabled, glassSpecularHighlight,
        sidebarOpacity, ambientColor
    )
    val colorScheme = if (dark) {
        darkColorScheme(
            primary = tokens.textPrimary,
            secondary = tokens.accentCyan,
            tertiary = tokens.accentPurple,
            background = Color.Transparent,
            surface = tokens.windowSurface,
            onPrimary = Color.Black,
            onBackground = tokens.textPrimary,
            onSurface = tokens.textPrimary,
            error = tokens.accentRed
        )
    } else {
        lightColorScheme(
            primary = tokens.textPrimary,
            secondary = tokens.accentCyan,
            tertiary = tokens.accentPurple,
            background = Color.Transparent,
            surface = tokens.windowSurface,
            onPrimary = Color.White,
            onBackground = tokens.textPrimary,
            onSurface = tokens.textPrimary,
            error = tokens.accentRed
        )
    }

    CompositionLocalProvider(LocalSpatialTokens provides tokens) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SpatialTypography,
            shapes = SpatialShapes
        ) {
            SpatialMenuHost(content)
        }
    }
}
