package io.fyno.inapp.compose

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Design tokens for the notification centre.
 *
 * Light and dark are defined together so contrast is not inherited by accident;
 * dark uses desaturated tonal variants rather than inverted light values.
 */
internal object FynoTokens {
    val Primary = Color(0xFF2563EB)
    val PrimaryDark = Color(0xFF7BA4F8)
    val OnPrimary = Color(0xFFFFFFFF)
    val Secondary = Color(0xFF6366F1)
    val Accent = Color(0xFF059669)
    val Destructive = Color(0xFFDC2626)
    val DestructiveDark = Color(0xFFF87171)

    val BackgroundLight = Color(0xFFFFFFFF)
    val SurfaceLight = Color(0xFFFFFFFF)
    val SurfaceVariantLight = Color(0xFFF1F5FD)
    val ForegroundLight = Color(0xFF0F172A)
    val MutedForegroundLight = Color(0xFF52627A)
    val BorderLight = Color(0xFFE4ECFC)

    val BackgroundDark = Color(0xFF0B1120)
    val SurfaceDark = Color(0xFF111A2E)
    val SurfaceVariantDark = Color(0xFF1B2740)
    val ForegroundDark = Color(0xFFE9EEF8)
    val MutedForegroundDark = Color(0xFFA3B2CC)
    val BorderDark = Color(0xFF243352)

    /** Scrim for the media viewer: strong enough to isolate the foreground. */
    val Scrim = Color(0xE0000000)
}

private val LightColors = lightColorScheme(
    primary = FynoTokens.Primary,
    onPrimary = FynoTokens.OnPrimary,
    secondary = FynoTokens.Secondary,
    tertiary = FynoTokens.Accent,
    background = FynoTokens.BackgroundLight,
    onBackground = FynoTokens.ForegroundLight,
    surface = FynoTokens.SurfaceLight,
    onSurface = FynoTokens.ForegroundLight,
    surfaceVariant = FynoTokens.SurfaceVariantLight,
    onSurfaceVariant = FynoTokens.MutedForegroundLight,
    outline = FynoTokens.BorderLight,
    outlineVariant = FynoTokens.BorderLight,
    error = FynoTokens.Destructive,
)

private val DarkColors = darkColorScheme(
    primary = FynoTokens.PrimaryDark,
    onPrimary = Color(0xFF0B1120),
    secondary = FynoTokens.Secondary,
    tertiary = FynoTokens.Accent,
    background = FynoTokens.BackgroundDark,
    onBackground = FynoTokens.ForegroundDark,
    surface = FynoTokens.SurfaceDark,
    onSurface = FynoTokens.ForegroundDark,
    surfaceVariant = FynoTokens.SurfaceVariantDark,
    onSurfaceVariant = FynoTokens.MutedForegroundDark,
    outline = FynoTokens.BorderDark,
    outlineVariant = FynoTokens.BorderDark,
    error = FynoTokens.DestructiveDark,
)

/** Body stays at 16sp; nothing below 12sp. Scales with system font size. */
private val FynoTypography = Typography().run {
    copy(
        titleLarge = titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
        labelLarge = labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
        labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
        labelSmall = labelSmall.copy(fontSize = 12.sp),
    )
}

/**
 * Wraps the notification centre. Applied automatically by
 * [FynoNotificationCenterActivity]; wrap manually if embedding the centre.
 */
@Composable
fun FynoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = FynoTypography,
        content = content,
    )
}
