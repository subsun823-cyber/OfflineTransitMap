package com.example.offlinetransitmap.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

// モダン・トランジットデザインシステム（深みのあるコバルトインディゴ × エメラルドティール）
private val DarkColorScheme = darkColorScheme(
    primary = CalmDarkPrimary,
    onPrimary = CalmDarkOnPrimary,
    primaryContainer = CalmDarkPrimaryContainer,
    onPrimaryContainer = CalmDarkOnPrimaryContainer,
    secondary = CalmDarkSecondary,
    onSecondary = CalmDarkOnSecondary,
    secondaryContainer = CalmDarkSecondaryContainer,
    onSecondaryContainer = CalmDarkOnSecondaryContainer,
    tertiary = CalmDarkTertiary,
    onTertiary = CalmDarkOnTertiary,
    tertiaryContainer = CalmDarkTertiaryContainer,
    onTertiaryContainer = CalmDarkOnTertiaryContainer,
    surface = CalmDarkSurface,
    onSurface = CalmDarkOnSurface,
    surfaceVariant = CalmDarkSurfaceVariant,
    onSurfaceVariant = CalmDarkOnSurfaceVariant,
    outline = CalmDarkOutline,
    outlineVariant = Color(0xFF253245),
    background = CalmDarkSurface,
    onBackground = CalmDarkOnSurface,
    surfaceContainerLowest = Color(0xFF131B29),
    surfaceContainerLow = Color(0xFF161F2E),
    surfaceContainer = Color(0xFF1B2537),
    surfaceContainerHigh = Color(0xFF222E43),
    surfaceContainerHighest = Color(0xFF2A3850)
)

private val LightColorScheme = lightColorScheme(
    primary = CalmPrimary,
    onPrimary = CalmOnPrimary,
    primaryContainer = CalmPrimaryContainer,
    onPrimaryContainer = CalmOnPrimaryContainer,
    secondary = CalmSecondary,
    onSecondary = CalmOnSecondary,
    secondaryContainer = CalmSecondaryContainer,
    onSecondaryContainer = CalmOnSecondaryContainer,
    tertiary = CalmTertiary,
    onTertiary = CalmOnTertiary,
    tertiaryContainer = CalmTertiaryContainer,
    onTertiaryContainer = CalmOnTertiaryContainer,
    surface = CalmSurface,
    onSurface = CalmOnSurface,
    surfaceVariant = CalmSurfaceVariant,
    onSurfaceVariant = CalmOnSurfaceVariant,
    outline = CalmOutline,
    outlineVariant = Color(0xFFDCE4EF),
    background = CalmSurface,
    onBackground = CalmOnSurface,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9FBFE),
    surfaceContainer = Color(0xFFF1F5FA),
    surfaceContainerHigh = Color(0xFFEAF0F7),
    surfaceContainerHighest = Color(0xFFE1E9F3)
)

@Composable
fun OfflineTransitMapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content
    )
}

// 全体的に少し丸みを持たせた、やわらかい印象のシェイプ
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)