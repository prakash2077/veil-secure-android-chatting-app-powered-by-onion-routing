package app.veil.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.veil.data.Appearance

/** Colors of the tactical look that Material's roles have no slot for. */
data class VeilPalette(
    val accent: Color,
    val warning: Color,
    val glitch: Color,
    val panel: Color,
    val line: Color
)

private val DarkPalette = VeilPalette(
    accent = Color(0xFF3EE6F5),
    warning = Color(0xFFFFD23F),
    glitch = Color(0xFFFF3D6E),
    panel = Color(0xFF0E1317),
    line = Color(0xFF25323A)
)

// Darker shades of the same hues, so small text keeps its contrast on a light ground.
private val LightPalette = VeilPalette(
    accent = Color(0xFF00707C),
    warning = Color(0xFF7A5C00),
    glitch = Color(0xFFC2184B),
    panel = Color.White,
    line = Color(0xFFC3D0D6)
)

private val LocalPalette = staticCompositionLocalOf { DarkPalette }

object Veil {
    val palette: VeilPalette @Composable get() = LocalPalette.current
    val accent: Color @Composable get() = LocalPalette.current.accent
}

private val DarkColors = darkColorScheme(
    primary = Color(0xFF3EE6F5),
    onPrimary = Color(0xFF041014),
    primaryContainer = Color(0xFF3EE6F5),
    onPrimaryContainer = Color(0xFF041014),
    secondary = Color(0xFFB9C8CE),
    onSecondary = Color(0xFF07090B),
    secondaryContainer = Color(0xFF14232A),
    onSecondaryContainer = Color(0xFFE8F1F4),
    background = Color(0xFF07090B),
    onBackground = Color(0xFFE8F1F4),
    surface = Color(0xFF07090B),
    onSurface = Color(0xFFE8F1F4),
    surfaceVariant = Color(0xFF0E1317),
    onSurfaceVariant = Color(0xFF9FB4BD),
    surfaceContainerLowest = Color(0xFF07090B),
    surfaceContainerLow = Color(0xFF0B1013),
    surfaceContainer = Color(0xFF0E1317),
    surfaceContainerHigh = Color(0xFF121A1F),
    surfaceContainerHighest = Color(0xFF172228),
    outline = Color(0xFF5A6C75),
    outlineVariant = Color(0xFF25323A),
    error = Color(0xFFFF7A88),
    onError = Color(0xFF1A0C10),
    errorContainer = Color(0xFF1A0C10),
    onErrorContainer = Color(0xFFFF7A88),
    inverseSurface = Color(0xFFE8F1F4),
    inverseOnSurface = Color(0xFF07090B),
    inversePrimary = Color(0xFF00707C)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF00707C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF00707C),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF3F535B),
    secondaryContainer = Color(0xFFDDEBEF),
    onSecondaryContainer = Color(0xFF0B1A20),
    background = Color(0xFFF1F5F6),
    onBackground = Color(0xFF0B1418),
    surface = Color(0xFFF1F5F6),
    onSurface = Color(0xFF0B1418),
    surfaceVariant = Color.White,
    onSurfaceVariant = Color(0xFF45585F),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE6EDEF),
    outline = Color(0xFF7C919A),
    outlineVariant = Color(0xFFC3D0D6),
    error = Color(0xFFB0152F)
)

/** Chamfered corners everywhere Material would round them. */
private val VeilShapes = Shapes(
    extraSmall = CutCornerShape(0.dp),
    small = CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp),
    medium = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp),
    large = CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp),
    extraLarge = CutCornerShape(topStart = 16.dp, bottomEnd = 16.dp)
)

private fun TextStyle.mono(weight: FontWeight? = null) =
    copy(fontFamily = FontFamily.Monospace, fontWeight = weight ?: fontWeight)

private val VeilTypography = Typography().run {
    Typography(
        displayLarge = displayLarge.mono(FontWeight.Bold),
        displayMedium = displayMedium.mono(FontWeight.Bold),
        displaySmall = displaySmall.mono(FontWeight.Bold),
        headlineLarge = headlineLarge.mono(FontWeight.Bold),
        headlineMedium = headlineMedium.mono(FontWeight.Bold),
        headlineSmall = headlineSmall.mono(FontWeight.Bold),
        titleLarge = titleLarge.mono(FontWeight.Bold),
        titleMedium = titleMedium.mono(FontWeight.Bold),
        titleSmall = titleSmall.mono(FontWeight.Bold),
        bodyLarge = bodyLarge.mono(),
        bodyMedium = bodyMedium.mono(),
        bodySmall = bodySmall.mono(),
        labelLarge = labelLarge.mono(FontWeight.Bold),
        labelMedium = labelMedium.mono(),
        labelSmall = labelSmall.mono()
    )
}

@Composable
fun VeilTheme(appearance: Appearance = Appearance.Dark, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        Appearance.System -> isSystemInDarkTheme()
        Appearance.Light -> false
        Appearance.Dark -> true
    }
    // The in-app theme can differ from the system's, so the bar icons follow it explicitly.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = VeilTypography,
            shapes = VeilShapes,
            content = content
        )
    }
}
