package com.dpjha.cloneout.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.dpjha.cloneout.data.ThemeMode

// Brand: indigo -> violet, with a teal accent that matches the app icon.
val BrandIndigo = Color(0xFF4F46E5)
val BrandViolet = Color(0xFF7C3AED)
val BrandTeal = Color(0xFF0EA5A4)

fun brandGradient(): Brush = Brush.linearGradient(listOf(BrandIndigo, BrandViolet))

private val LightColors = lightColorScheme(
    primary = BrandIndigo,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E0FF),
    onPrimaryContainer = Color(0xFF0C0A60),
    secondary = Color(0xFF0B8F7D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFF5EC),
    onSecondaryContainer = Color(0xFF00382F),
    tertiary = BrandViolet,
    tertiaryContainer = Color(0xFFEBDDFF),
    onTertiaryContainer = Color(0xFF2A0A6B),
    // White cards on a tinted page.
    background = Color(0xFFEFEEF9),
    onBackground = Color(0xFF1B1B26),
    surface = Color(0xFFEFEEF9),
    surfaceContainerLowest = Color.White,
    onSurface = Color(0xFF1B1B26),
    surfaceVariant = Color(0xFFEAE8F6),
    onSurfaceVariant = Color(0xFF47464F),
    outline = Color(0xFF777680),
    outlineVariant = Color(0xFFC9C6D6),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFBFC1FF),
    onPrimary = Color(0xFF1B1A7A),
    primaryContainer = Color(0xFF3532C4),
    onPrimaryContainer = Color(0xFFE2E0FF),
    secondary = Color(0xFF7FDCC8),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF0F5A4E),
    onSecondaryContainer = Color(0xFFCFF5EC),
    tertiary = Color(0xFFD3BBFF),
    tertiaryContainer = Color(0xFF5A2DC0),
    onTertiaryContainer = Color(0xFFEBDDFF),
    background = Color(0xFF12121A),
    onBackground = Color(0xFFE5E1EC),
    surface = Color(0xFF12121A),
    surfaceContainerHigh = Color(0xFF262635),
    onSurface = Color(0xFFE5E1EC),
    surfaceVariant = Color(0xFF2A2A38),
    onSurfaceVariant = Color(0xFFC8C5D4),
    outline = Color(0xFF928F9C),
    outlineVariant = Color(0xFF47464F),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

/** Cards stand out from the page the same way everywhere: lighter than it, in light and in dark. */
val ColorScheme.card: Color get() = if (background.luminance() > 0.5f) surfaceContainerLowest else surfaceContainerHigh

@Composable
fun cardColors(): CardColors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.card)

/** A hairline, for screens in bright light where the two shades are hard to tell apart. */
@Composable
fun cardBorder(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

private val base = Typography()
private val AppTypography = Typography(
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    displaySmall = TextStyle(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold)
)

@Composable
fun AppTheme(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    /** The brand gradient reaches behind the system bars (welcome page): white icons there. */
    onGradient: Boolean = false,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context)
            // The phone's own colours have a page that is all but white: white cards need a shade under them.
            else dynamicLightColorScheme(context).let { it.copy(background = it.surfaceContainer, surface = it.surfaceContainer) }
        dark -> DarkColors
        else -> LightColors
    }

    // Keep status/navigation bar icons readable when the app theme differs from the system theme.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark && !onGradient
            controller.isAppearanceLightNavigationBars = !dark && !onGradient
        }
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
