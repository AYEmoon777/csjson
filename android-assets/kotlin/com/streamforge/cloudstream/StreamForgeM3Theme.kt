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
