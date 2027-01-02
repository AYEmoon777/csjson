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
 * Reactive Light / Obsidian-Aurora Luminous Dark palette shared across the entire native Jetpack Compose UI.
 * In Dark Mode, deep obsidian-navy surfaces pair with vivid luminous sapphire, neon violet, emerald, amber,
 * and rose semantic tokens so every accent keeps full brilliance and crisp legibility.
 */
object StreamForgeLightColors {
    private const val THEME_PREFS = "sf_ui_theme_prefs_v1"
    private const val KEY_DARK_MODE = "dark_mode_enabled"

    private val darkState = androidx.compose.runtime.mutableStateOf(false)

    val isDark: Boolean
        get() = darkState.value

    fun initFromContext(context: android.content.Context) {
        try {
            val sp = context.applicationContext.getSharedPreferences(THEME_PREFS, android.content.Context.MODE_PRIVATE)
            darkState.value = sp.getBoolean(KEY_DARK_MODE, false)
        } catch (_: Throwable) {
        }
    }

    fun setDarkMode(context: android.content.Context, enabled: Boolean) {
        darkState.value = enabled
        try {
            val sp = context.applicationContext.getSharedPreferences(THEME_PREFS, android.content.Context.MODE_PRIVATE)
            sp.edit().putBoolean(KEY_DARK_MODE, enabled).apply()
        } catch (_: Throwable) {
        }
    }

    fun toggleDarkMode(context: android.content.Context): Boolean {
        val next = !darkState.value
        setDarkMode(context, next)
        return next
    }

    // Always-pure luminance anchors for glow borders & accents on vivid buttons
    val PureWhite = Color(0xFFFFFFFF)
    val NeonCyan = Color(0xFF38BDF8)
    val NeonViolet = Color(0xFFA78BFA)
    val NeonEmerald = Color(0xFF34D399)
    val NeonAmber = Color(0xFFFBBF24)
    val NeonRose = Color(0xFFFB7185)

    // Reactive surface & neutral hierarchy
    val White: Color get() = if (darkState.value) Color(0xFF0E162B) else Color(0xFFFFFFFF)
    val Slate50: Color get() = if (darkState.value) Color(0xFF060A16) else Color(0xFFF8FAFC)
    val Slate100: Color get() = if (darkState.value) Color(0xFF141E38) else Color(0xFFF1F5F9)
    val Slate200: Color get() = if (darkState.value) Color(0xFF223254) else Color(0xFFE2E8F0)
    val Slate300: Color get() = if (darkState.value) Color(0xFF324873) else Color(0xFFCBD5E1)
    val Slate400: Color get() = if (darkState.value) Color(0xFF7B90B2) else Color(0xFF94A3B8)
    val Slate500: Color get() = if (darkState.value) Color(0xFF99AED0) else Color(0xFF64748B)
    val Slate600: Color get() = if (darkState.value) Color(0xFFB7C9E4) else Color(0xFF475569)
    val Slate700: Color get() = if (darkState.value) Color(0xFFD9E6FA) else Color(0xFF334155)
    val Slate800: Color get() = if (darkState.value) Color(0xFFEAF2FF) else Color(0xFF1E293B)
    val Slate900: Color get() = if (darkState.value) Color(0xFFF5F9FF) else Color(0xFF0F172A)

    // Vivid luminous sapphire / sky-cyan accents
    val Blue50: Color get() = if (darkState.value) Color(0xFF0C2040) else Color(0xFFEFF6FF)
    val Blue100: Color get() = if (darkState.value) Color(0xFF13305C) else Color(0xFFDBEAFE)
    val Blue200: Color get() = if (darkState.value) Color(0xFF2563B8) else Color(0xFFBFDBFE)
    val Blue600: Color get() = if (darkState.value) Color(0xFF3B82F6) else Color(0xFF2563EB)
    val Blue700: Color get() = if (darkState.value) Color(0xFF60C5FF) else Color(0xFF1D4ED8)

    // Vivid luminous ultraviolet accents (Proxy active state & highlights)
    val Violet50: Color get() = if (darkState.value) Color(0xFF1B123C) else Color(0xFFF5F3FF)
    val Violet100: Color get() = if (darkState.value) Color(0xFF2A1B5C) else Color(0xFFEDE9FE)
    val Violet300: Color get() = if (darkState.value) Color(0xFF7C5CFF) else Color(0xFFC4B5FD)
    val Violet600: Color get() = if (darkState.value) Color(0xFF9366FF) else Color(0xFF7C3AED)
    val Violet700: Color get() = if (darkState.value) Color(0xFFC4B5FD) else Color(0xFF6D28D9)
    val Violet800: Color get() = if (darkState.value) Color(0xFFE0D4FF) else Color(0xFF5B21B6)

    // Vivid luminous mint-emerald accents (Verified / Healthy / Ready)
    val Emerald50: Color get() = if (darkState.value) Color(0xFF07261E) else Color(0xFFECFDF5)
    val Emerald200: Color get() = if (darkState.value) Color(0xFF177E62) else Color(0xFFA7F3D0)
    val Emerald600: Color get() = if (darkState.value) Color(0xFF10B981) else Color(0xFF059669)
    val Emerald700: Color get() = if (darkState.value) Color(0xFF47F0B2) else Color(0xFF047857)

    // Vivid luminous gold-amber accents (Warnings / Favorites)
    val Amber50: Color get() = if (darkState.value) Color(0xFF281A06) else Color(0xFFFFFBEB)
    val Amber200: Color get() = if (darkState.value) Color(0xFF8C5A12) else Color(0xFFFDE68A)
    val Amber500: Color get() = if (darkState.value) Color(0xFFFBBF24) else Color(0xFFF59E0B)
    val Amber700: Color get() = if (darkState.value) Color(0xFFFDE047) else Color(0xFFB45309)

    // Vivid luminous crimson-rose accents (Errors / Destructive)
    val Rose50: Color get() = if (darkState.value) Color(0xFF2C0D1B) else Color(0xFFFFF1F2)
    val Rose200: Color get() = if (darkState.value) Color(0xFF962447) else Color(0xFFFECDD3)
    val Rose600: Color get() = if (darkState.value) Color(0xFFF43F5E) else Color(0xFFE11D48)
    val Rose700: Color get() = if (darkState.value) Color(0xFFFF85A1) else Color(0xFFBE123C)
}

private val StreamForgeLightColorScheme = androidx.compose.material3.lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEFF6FF),
    onPrimaryContainer = Color(0xFF1D4ED8),
    secondary = Color(0xFF7C3AED),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF5F3FF),
    onSecondaryContainer = Color(0xFF5B21B6),
    tertiary = Color(0xFF059669),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFECFDF5),
    onTertiaryContainer = Color(0xFF047857),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFE11D48),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFF1F2),
    onErrorContainer = Color(0xFFBE123C),
)

private val StreamForgeLuminousDarkColorScheme = darkColorScheme(
    primary = Color(0xFF3B82F6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0C2040),
    onPrimaryContainer = Color(0xFF7DD3FC),
    secondary = Color(0xFF9366FF),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF1B123C),
    onSecondaryContainer = Color(0xFFE0D4FF),
    tertiary = Color(0xFF10B981),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF07261E),
    onTertiaryContainer = Color(0xFF6EE7B7),
    background = Color(0xFF060A16),
    onBackground = Color(0xFFF5F9FF),
    surface = Color(0xFF0E162B),
    onSurface = Color(0xFFF5F9FF),
    surfaceVariant = Color(0xFF141E38),
    onSurfaceVariant = Color(0xFFB7C9E4),
    outline = Color(0xFF324873),
    outlineVariant = Color(0xFF223254),
    error = Color(0xFFF43F5E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF2C0D1B),
    onErrorContainer = Color(0xFFFF85A1),
)

@Suppress("DEPRECATION")
fun applySystemBarsForTheme(activity: Activity, darkMode: Boolean) {
    val window = activity.window ?: return
    WindowCompat.setDecorFitsSystemWindows(window, true)
    if (darkMode) {
        val obsidianInt = AndroidColor.parseColor("#060A16")
        val navInt = AndroidColor.parseColor("#080D1D")
        window.statusBarColor = obsidianInt
        window.navigationBarColor = navInt
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.show(WindowInsetsCompat.Type.systemBars())
    } else {
        val whiteInt = AndroidColor.parseColor("#FFFFFF")
        val navInt = AndroidColor.parseColor("#F8FAFC")
        window.statusBarColor = whiteInt
        window.navigationBarColor = navInt
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

@Suppress("DEPRECATION")
fun applyLightSystemBars(activity: Activity) {
    applySystemBarsForTheme(activity, StreamForgeLightColors.isDark)
}

@Composable
fun StreamForgeLightTheme(
    content: @Composable () -> Unit,
) {
    val isDark = StreamForgeLightColors.isDark
    MaterialTheme(
        colorScheme = if (isDark) StreamForgeLuminousDarkColorScheme else StreamForgeLightColorScheme,
        typography = StreamForgeTypography,
        content = content,
    )
}


