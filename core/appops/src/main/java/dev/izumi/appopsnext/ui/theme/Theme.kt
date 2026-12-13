package dev.izumi.appopsnext.ui.theme

import com.omniquest.core.designsystem.SpatialMenuHost
import android.app.Activity
import android.os.Build
import android.view.WindowInsetsController
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import java.util.Locale

private val VisionGlassColorScheme = darkColorScheme(
    primary = Color(0xFF0091FF),
    onPrimary = Color.White,
    primaryContainer = Color(0x380091FF),
    onPrimaryContainer = Color(0xFFE5F3FF),
    secondary = Color(0xFF5AC8FA),
    onSecondary = Color(0xFF0A1926),
    secondaryContainer = Color(0x28FFFFFF),
    onSecondaryContainer = Color(0xF5FFFFFF),
    tertiary = Color(0xFF30D158),
    onTertiary = Color(0xFF07210D),
    tertiaryContainer = Color(0x2A30D158),
    onTertiaryContainer = Color(0xFFD8FFE0),
    error = Color(0xFFFF5A52),
    onError = Color.White,
    errorContainer = Color(0x33FF5A52),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color.Transparent,
    onBackground = Color(0xF5FFFFFF),
    surface = Color.Transparent,
    onSurface = Color(0xF5FFFFFF),
    surfaceVariant = Color(0x26000000),
    onSurfaceVariant = Color(0xA6FFFFFF),
    surfaceContainerLowest = Color(0x14000000),
    surfaceContainerLow = Color(0x1F000000),
    surfaceContainer = Color(0x24000000),
    surfaceContainerHigh = Color(0x331E2028),
    surfaceContainerHighest = Color(0xEB262626),
    outline = Color(0x33FFFFFF),
    outlineVariant = Color(0x15FFFFFF),
)

@Composable
fun AppOpsNextTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val language = configuration.locales[0]?.language

    val view = LocalView.current
    if (!view.isInEditMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(0, lightBars)
        }
    }

    MaterialTheme(
        colorScheme = VisionGlassColorScheme,
        typography = when (language) {
            Locale.ENGLISH.language -> CompactEnglishTypography
            Locale.CHINESE.language -> BalancedChineseTypography
            else -> AppDefaultTypography
        },
        content = { ThemeTransitionHost { SpatialMenuHost(content) } },
    )
}
