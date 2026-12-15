package com.jacobo.smartglasses.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.jacobo.smartglasses.AccentColor
import com.jacobo.smartglasses.ThemeMode

/** true si, con el tema elegido, la app se ve oscura. */
@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SISTEMA -> isSystemInDarkTheme()
    ThemeMode.CLARO -> false
    ThemeMode.OSCURO, ThemeMode.NEGRO -> true
}

@Composable
fun SmartGlassesAITheme(
    themeMode: ThemeMode,
    accent: AccentColor,
    content: @Composable () -> Unit
) {
    val dark = themeMode.isDark()

    val colorScheme = when {
        // Negro puro: ahorra batería en pantallas AMOLED.
        themeMode == ThemeMode.NEGRO -> darkColorScheme(
            primary = accent.onDark,
            onPrimary = Color(0xFF0A0A0A),
            secondaryContainer = accent.onDark.copy(alpha = 0.22f),
            onSecondaryContainer = Color(0xFFF1F1F1),
            background = Color.Black,
            onBackground = Color(0xFFF1F1F1),
            surface = Color(0xFF0E0E0E),
            onSurface = Color(0xFFF1F1F1),
            surfaceVariant = Color(0xFF1A1A1A),
            onSurfaceVariant = Color(0xFFA8A8A8),
            surfaceContainer = Color(0xFF0E0E0E),
            outline = Color(0xFF3A3A3A),
            outlineVariant = Color(0xFF242424)
        )

        // Oscuro: el azul marino original del prototipo.
        dark -> darkColorScheme(
            primary = accent.onDark,
            onPrimary = Color(0xFF00201C),
            secondaryContainer = accent.onDark.copy(alpha = 0.22f),
            onSecondaryContainer = Color(0xFFF1F7FF),
            background = Color(0xFF091525),
            onBackground = Color(0xFFF1F7FF),
            surface = Color(0xFF14253A),
            onSurface = Color(0xFFF1F7FF),
            surfaceVariant = Color(0xFF1C3049),
            onSurfaceVariant = Color(0xFFB4C7D7),
            surfaceContainer = Color(0xFF0F1D2F),
            outline = Color(0xFF30445A),
            outlineVariant = Color(0xFF223449)
        )

        // Claro.
        else -> lightColorScheme(
            primary = accent.onLight,
            onPrimary = Color.White,
            secondaryContainer = accent.onLight.copy(alpha = 0.16f),
            onSecondaryContainer = Color(0xFF0B1B2B),
            background = Color(0xFFF3F7FA),
            onBackground = Color(0xFF0B1B2B),
            surface = Color.White,
            onSurface = Color(0xFF0B1B2B),
            surfaceVariant = Color(0xFFE6EDF2),
            onSurfaceVariant = Color(0xFF4A5D6E),
            surfaceContainer = Color.White,
            outline = Color(0xFFC3D0DA),
            outlineVariant = Color(0xFFDDE6EC)
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
