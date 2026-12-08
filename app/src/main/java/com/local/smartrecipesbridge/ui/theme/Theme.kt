package com.local.smartrecipesbridge.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Curated "Proposta C — Pure Material You" palette.
 * Uses a clean neutral canvas with elevated white cards and soft crimson-rose
 * tonal containers in Light mode, paired with a charcoal OLED-friendly palette
 * and warm dark-rose tonal accents in Dark mode.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFFB71C1C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF9E4E3),
    onPrimaryContainer = Color(0xFF5C1111),
    secondary = Color(0xFF775654),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEEE8E8),
    onSecondaryContainer = Color(0xFF3A2C2C),
    tertiary = Color(0xFF735B2E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFCEFD9),
    onTertiaryContainer = Color(0xFF281900),
    background = Color(0xFFF4F5F7),
    onBackground = Color(0xFF181A1F),
    surface = Color(0xFFF4F5F7),
    onSurface = Color(0xFF181A1F),
    surfaceVariant = Color(0xFFE9EBEE),
    onSurfaceVariant = Color(0xFF5D616B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFECEEF2),
    surfaceContainerHigh = Color(0xFFE5E7EC),
    surfaceContainerHighest = Color(0xFFDDE0E6),
    outline = Color(0xFF848892),
    outlineVariant = Color(0xFFE0E2E8),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF8A80),
    onPrimary = Color(0xFF4A0808),
    primaryContainer = Color(0xFF4E1E20),
    onPrimaryContainer = Color(0xFFFFDAD6),
    secondary = Color(0xFFE7BDB8),
    onSecondary = Color(0xFF442926),
    secondaryContainer = Color(0xFF2E292B),
    onSecondaryContainer = Color(0xFFEBDAD8),
    tertiary = Color(0xFFE2C38C),
    onTertiary = Color(0xFF402D05),
    tertiaryContainer = Color(0xFF584319),
    onTertiaryContainer = Color(0xFFFFDEA6),
    background = Color(0xFF111215),
    onBackground = Color(0xFFF1F2F6),
    surface = Color(0xFF111215),
    onSurface = Color(0xFFF1F2F6),
    surfaceVariant = Color(0xFF23252C),
    onSurfaceVariant = Color(0xFFAEB3BE),
    surfaceContainerLowest = Color(0xFF1A1C21),
    surfaceContainerLow = Color(0xFF1E2026),
    surfaceContainer = Color(0xFF23252C),
    surfaceContainerHigh = Color(0xFF2B2E36),
    surfaceContainerHighest = Color(0xFF343741),
    outline = Color(0xFF8A8F9B),
    outlineVariant = Color(0xFF31343D),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF631818),
    onErrorContainer = Color(0xFFFFDAD6),
)

object SmartRecipesStatusColors {
    @Composable
    fun connectedDot(): Color = if (isSystemInDarkTheme()) Color(0xFF4ADE80) else Color(0xFF2E9E5B)

    @Composable
    fun warningDot(): Color = if (isSystemInDarkTheme()) Color(0xFFFBBF24) else Color(0xFFD97706)

    @Composable
    fun disconnectedDot(): Color = MaterialTheme.colorScheme.outline
}

private val SmartRecipesTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

@Composable
fun SmartRecipesTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SmartRecipesTypography,
        content = content,
    )
}
