package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val OmniCriaLightColorScheme = lightColorScheme(
    primary = SapphirePrimary,
    onPrimary = Color.White,
    primaryContainer = SapphireContainer,
    onPrimaryContainer = SapphireOnContainer,
    secondary = TealSecondary,
    onSecondary = Color.White,
    secondaryContainer = TealContainer,
    onSecondaryContainer = DeepInk,
    tertiary = WarmSecondaryInk,
    onTertiary = Color.White,
    background = PorcelainBackground,
    onBackground = DeepInk,
    surface = StudioWhite,
    onSurface = DeepInk,
    surfaceVariant = SoftStoneSurface,
    onSurfaceVariant = WarmSecondaryInk,
    surfaceContainerLowest = StudioWhite,
    surfaceContainerLow = PorcelainBackground,
    surfaceContainer = SoftStoneSurface,
    surfaceContainerHigh = SoftStoneSurfaceHigh,
    surfaceContainerHighest = HairlineBorder,
    outline = HairlineBorderStrong,
    outlineVariant = HairlineBorder,
    error = TerracottaError,
    onError = Color.White,
    errorContainer = TerracottaContainer,
    onErrorContainer = TerracottaError,
)

private val OmniCriaDarkColorScheme = darkColorScheme(
    primary = DarkSapphire,
    onPrimary = Color(0xFF0A1D4E),
    primaryContainer = DarkSapphireContainer,
    onPrimaryContainer = Color(0xFFD9E4FF),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF063732),
    secondaryContainer = Color(0xFF134E4A),
    onSecondaryContainer = Color(0xFFCCFBF1),
    background = DarkStudioBackground,
    onBackground = DarkInk,
    surface = DarkStudioSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkStudioSurfaceHigh,
    onSurfaceVariant = DarkSecondaryInk,
    surfaceContainerLowest = DarkStudioBackground,
    surfaceContainerLow = DarkStudioSurface,
    surfaceContainer = DarkStudioSurfaceHigh,
    surfaceContainerHigh = DarkStudioSurfaceHighest,
    surfaceContainerHighest = DarkHairline,
    outline = Color(0xFF474C56),
    outlineVariant = DarkHairline,
    error = Color(0xFFF97066),
    onError = Color(0xFF4D0A06),
    errorContainer = Color(0xFF551612),
    onErrorContainer = Color(0xFFFECDC9),
)

val OmniCriaShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun OmniCriaTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) OmniCriaDarkColorScheme else OmniCriaLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = OmniCriaTypography,
        shapes = OmniCriaShapes,
        content = content,
    )
}
