package com.loghub.suite.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.loghub.suite.data.model.AppThemeMode

object HubColors {
    val Cyan = Color(0xFF00E5FF)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Coral = Color(0xFFFF5252)
    val Violet = Color(0xFFA855F7)
    val Sky = Color(0xFF38BDF8)
    val OledCard = Color(0xFF101821)
    val OledBorder = Color(0xFF1C2C3B)
}

private val OledColorScheme = darkColorScheme(
    primary = HubColors.Cyan,
    onPrimary = Color(0xFF00242A),
    primaryContainer = Color(0xFF062C36),
    onPrimaryContainer = Color(0xFFA6F4FF),
    secondary = HubColors.Emerald,
    onSecondary = Color(0xFF00291B),
    secondaryContainer = Color(0xFF062E22),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = HubColors.Amber,
    onTertiary = Color(0xFF2B1900),
    background = Color.Black,
    onBackground = Color(0xFFECF3F8),
    surface = Color.Black,
    onSurface = Color(0xFFECF3F8),
    surfaceVariant = HubColors.OledCard,
    onSurfaceVariant = Color(0xFF9FB3C4),
    outline = HubColors.OledBorder,
    error = HubColors.Coral
)

private val DarkColorScheme = darkColorScheme(
    primary = HubColors.Cyan,
    onPrimary = Color(0xFF00242A),
    primaryContainer = Color(0xFF0B3542),
    onPrimaryContainer = Color(0xFFA6F4FF),
    secondary = HubColors.Emerald,
    onSecondary = Color(0xFF00291B),
    secondaryContainer = Color(0xFF0B3829),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = HubColors.Amber,
    background = Color(0xFF0B1117),
    onBackground = Color(0xFFECF3F8),
    surface = Color(0xFF0E161E),
    onSurface = Color(0xFFECF3F8),
    surfaceVariant = Color(0xFF172330),
    onSurfaceVariant = Color(0xFFA3B8C8),
    outline = Color(0xFF27394A),
    error = HubColors.Coral
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF00687A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB3EBFA),
    onPrimaryContainer = Color(0xFF001F26),
    secondary = Color(0xFF047857),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF022C22),
    tertiary = Color(0xFFD97706),
    background = Color(0xFFF6F9FC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE7EFF6),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    error = Color(0xFFDC2626)
)

@Composable
fun LogHubTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()

    val colors = when (themeMode) {
        AppThemeMode.OLED_BLACK -> OledColorScheme
        AppThemeMode.DARK -> DarkColorScheme
        AppThemeMode.LIGHT -> LightColorScheme
        AppThemeMode.SYSTEM -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (systemDark) DarkColorScheme else LightColorScheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
