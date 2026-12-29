package com.streamforge.cloudstream

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

object StreamForgeColors {
    val CinemaBg = Color(0xFF020617)
    val SurfaceCard = Color(0xFF0B1120)
    val SurfaceElevated = Color(0xFF131D31)
    val ReadyGreen = Color(0xFF34D399)
    val WarnAmber = Color(0xFFFBBF24)
    val MutedSlate = Color(0xFF475569)
    val KaraokeLit = Color(0xFFFCD34D)
    val KaraokeActive = Color(0xFFFEF08A)
    val KaraokeUnlit = Color(0xFFCBD5E1)
    val SubtitleScrim = Color(0xD9020617)
}

private val StreamForgeDarkColorScheme = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF022C22),
    primaryContainer = Color(0xFF065F46),
    onPrimaryContainer = Color(0xFFD1FAE5),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF451A03),
    tertiaryContainer = Color(0xFF78350F),
    onTertiaryContainer = Color(0xFFFEF3C7),
    background = StreamForgeColors.CinemaBg,
    onBackground = Color(0xFFF1F5F9),
    surface = StreamForgeColors.SurfaceCard,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF162033),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF1E293B),
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519),
    errorContainer = Color(0xFF881337),
    onErrorContainer = Color(0xFFFFE4E6),
)

private val StreamForgeTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 15.5.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
    ),
    titleMedium = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 19.sp,
        letterSpacing = 0.sp,
    ),
    titleSmall = TextStyle(
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 17.sp,
    ),
    bodyLarge = TextStyle(
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 17.5.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 16.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 15.sp,
    ),
    labelLarge = TextStyle(
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 15.sp,
        letterSpacing = 0.sp,
    ),
    labelMedium = TextStyle(
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 14.sp,
    ),
    labelSmall = TextStyle(
        fontSize = 9.5.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 13.sp,
    ),
)

/**
 * Configures dark cinema system bars (status bar & navigation bar) with optional
 * immersive fullscreen mode for native Kotlin + Jetpack Compose activities.
 */
@Suppress("DEPRECATION")
fun applyDarkCinemaSystemBars(activity: Activity, immersiveFullscreen: Boolean = false) {
    val window = activity.window ?: return
    WindowCompat.setDecorFitsSystemWindows(window, !immersiveFullscreen)
    val darkInt = AndroidColor.parseColor("#020617")
    window.statusBarColor = if (immersiveFullscreen) AndroidColor.TRANSPARENT else darkInt
    window.navigationBarColor = if (immersiveFullscreen) AndroidColor.TRANSPARENT else darkInt
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    controller.isAppearanceLightStatusBars = false
    controller.isAppearanceLightNavigationBars = false
    if (immersiveFullscreen) {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

/**
 * Material 3 dark theme for native Jetpack Compose surfaces in CloudStream Source Forge.
 */
@Composable
fun StreamForgeM3Theme(
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(context).copy(
            background = StreamForgeColors.CinemaBg,
            surface = StreamForgeColors.SurfaceCard,
        )
    } else {
        StreamForgeDarkColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StreamForgeTypography,
        content = content,
    )
}

/**
 * Exact Tailwind color palette from the original Web app (TopBar / Extractor / Memory / Repo / GitHub)
 * so the zero-WebView Jetpack Compose shell matches the original UI pixel-for-pixel.
 */
object StreamForgeLightColors {
    val White = Color(0xFFFFFFFF)
    val Slate50 = Color(0xFFF8FAFC)
    val Slate100 = Color(0xFFF1F5F9)
    val Slate200 = Color(0xFFE2E8F0)
    val Slate300 = Color(0xFFCBD5E1)
    val Slate400 = Color(0xFF94A3B8)
    val Slate500 = Color(0xFF64748B)
    val Slate600 = Color(0xFF475569)
    val Slate700 = Color(0xFF334155)
    val Slate800 = Color(0xFF1E293B)
    val Slate900 = Color(0xFF0F172A)

    val Blue50 = Color(0xFFEFF6FF)
    val Blue100 = Color(0xFFDBEAFE)
    val Blue200 = Color(0xFFBFDBFE)
    val Blue600 = Color(0xFF2563EB)
    val Blue700 = Color(0xFF1D4ED8)

    val Violet50 = Color(0xFFF5F3FF)
    val Violet100 = Color(0xFFEDE9FE)
    val Violet300 = Color(0xFFC4B5FD)
    val Violet600 = Color(0xFF7C3AED)
    val Violet700 = Color(0xFF6D28D9)
    val Violet800 = Color(0xFF5B21B6)

    val Emerald50 = Color(0xFFECFDF5)
    val Emerald200 = Color(0xFFA7F3D0)
    val Emerald600 = Color(0xFF059669)
    val Emerald700 = Color(0xFF047857)

    val Amber50 = Color(0xFFFFFBEB)
    val Amber200 = Color(0xFFFDE68A)
    val Amber500 = Color(0xFFF59E0B)
    val Amber700 = Color(0xFFB45309)

    val Rose50 = Color(0xFFFFF1F2)
    val Rose200 = Color(0xFFFECDD3)
    val Rose600 = Color(0xFFE11D48)
    val Rose700 = Color(0xFFBE123C)
}

private val StreamForgeLightColorScheme = androidx.compose.material3.lightColorScheme(
    primary = StreamForgeLightColors.Blue600,
    onPrimary = StreamForgeLightColors.White,
    primaryContainer = StreamForgeLightColors.Blue50,
    onPrimaryContainer = StreamForgeLightColors.Blue700,
    secondary = StreamForgeLightColors.Violet600,
    onSecondary = StreamForgeLightColors.White,
    secondaryContainer = StreamForgeLightColors.Violet50,
    onSecondaryContainer = StreamForgeLightColors.Violet800,
    tertiary = StreamForgeLightColors.Emerald600,
    onTertiary = StreamForgeLightColors.White,
    tertiaryContainer = StreamForgeLightColors.Emerald50,
    onTertiaryContainer = StreamForgeLightColors.Emerald700,
    background = StreamForgeLightColors.Slate50,
    onBackground = StreamForgeLightColors.Slate900,
    surface = StreamForgeLightColors.White,
    onSurface = StreamForgeLightColors.Slate900,
    surfaceVariant = StreamForgeLightColors.Slate100,
    onSurfaceVariant = StreamForgeLightColors.Slate600,
    outline = StreamForgeLightColors.Slate300,
    outlineVariant = StreamForgeLightColors.Slate200,
    error = StreamForgeLightColors.Rose600,
    onError = StreamForgeLightColors.White,
    errorContainer = StreamForgeLightColors.Rose50,
    onErrorContainer = StreamForgeLightColors.Rose700,
)

@Suppress("DEPRECATION")
fun applyLightSystemBars(activity: Activity) {
    val window = activity.window ?: return
    WindowCompat.setDecorFitsSystemWindows(window, true)
    val whiteInt = AndroidColor.parseColor("#FFFFFF")
    val navInt = AndroidColor.parseColor("#F8FAFC")
    window.statusBarColor = whiteInt
    window.navigationBarColor = navInt
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    controller.isAppearanceLightStatusBars = true
    controller.isAppearanceLightNavigationBars = true
    controller.show(WindowInsetsCompat.Type.systemBars())
}

@Composable
fun StreamForgeLightTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = StreamForgeLightColorScheme,
        typography = StreamForgeTypography,
        content = content,
    )
}

