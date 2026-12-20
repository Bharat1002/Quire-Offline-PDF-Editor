package com.quire.pdf.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Brand color tokens for Quire's fallback "Warm Parchment & Ink Slate" palette.
 * Used whenever Material You Dynamic Color is disabled by the user.
 */
object QuireColors {
    // Light palette — Warm Parchment & Ink Slate
    val LightBackground = Color(0xFFFAF8F5)
    val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
    val LightSurfaceContainerLow = Color(0xFFF6F3EE)
    val LightSurfaceContainer = Color(0xFFF2EFE9)
    val LightSurfaceContainerHigh = Color(0xFFECE8E0)
    val LightSurfaceContainerHighest = Color(0xFFE5E0D6)

    val LightPrimary = Color(0xFF1B2432)
    val LightOnPrimary = Color(0xFFFAF8F5)
    val LightPrimaryContainer = Color(0xFFD6DFEB)
    val LightOnPrimaryContainer = Color(0xFF0F1722)

    val LightSecondary = Color(0xFF4A5568)
    val LightOnSecondary = Color(0xFFFFFFFF)
    val LightSecondaryContainer = Color(0xFFE2E8F0)
    val LightOnSecondaryContainer = Color(0xFF1A202C)

    val LightTertiary = Color(0xFFC84B31)
    val LightOnTertiary = Color(0xFFFFFFFF)
    val LightTertiaryContainer = Color(0xFFFFDAD2)
    val LightOnTertiaryContainer = Color(0xFF3E0900)

    val LightOnBackground = Color(0xFF1B1C1E)
    val LightOnSurface = Color(0xFF1B1C1E)
    val LightSurfaceVariant = Color(0xFFE8E3DA)
    val LightOnSurfaceVariant = Color(0xFF4A4742)
    val LightOutline = Color(0xFF7B766E)
    val LightOutlineVariant = Color(0xFFCEC8BD)

    val LightError = Color(0xFFBA1A1A)
    val LightOnError = Color(0xFFFFFFFF)
    val LightErrorContainer = Color(0xFFFFDAD6)
    val LightOnErrorContainer = Color(0xFF410002)

    val LightInverseSurface = Color(0xFF2F3033)
    val LightInverseOnSurface = Color(0xFFF3F0EA)
    val LightInversePrimary = Color(0xFFB5C7E0)

    // Dark palette — Warm Charcoal & Parchment Ink
    val DarkBackground = Color(0xFF111318)
    val DarkSurfaceContainerLowest = Color(0xFF0C0E12)
    val DarkSurfaceContainerLow = Color(0xFF15181F)
    val DarkSurfaceContainer = Color(0xFF1A1D24)
    val DarkSurfaceContainerHigh = Color(0xFF22262F)
    val DarkSurfaceContainerHighest = Color(0xFF2B303B)

    val DarkPrimary = Color(0xFFE6E1DA)
    val DarkOnPrimary = Color(0xFF1B2432)
    val DarkPrimaryContainer = Color(0xFF2D384B)
    val DarkOnPrimaryContainer = Color(0xFFE6E1DA)

    val DarkSecondary = Color(0xFFA8B1BF)
    val DarkOnSecondary = Color(0xFF1B222D)
    val DarkSecondaryContainer = Color(0xFF313A48)
    val DarkOnSecondaryContainer = Color(0xFFDCE3EE)

    val DarkTertiary = Color(0xFFE87A64)
    val DarkOnTertiary = Color(0xFF450E04)
    val DarkTertiaryContainer = Color(0xFF6B2112)
    val DarkOnTertiaryContainer = Color(0xFFFFDAD2)

    val DarkOnBackground = Color(0xFFE6E1DA)
    val DarkOnSurface = Color(0xFFE6E1DA)
    val DarkSurfaceVariant = Color(0xFF282C35)
    val DarkOnSurfaceVariant = Color(0xFFC2BDB5)
    val DarkOutline = Color(0xFF8D8981)
    val DarkOutlineVariant = Color(0xFF3F444F)

    val DarkError = Color(0xFFFFB4AB)
    val DarkOnError = Color(0xFF690005)
    val DarkErrorContainer = Color(0xFF93000A)
    val DarkOnErrorContainer = Color(0xFFFFDAD6)

    val DarkInverseSurface = Color(0xFFE6E1DA)
    val DarkInverseOnSurface = Color(0xFF1B1C1E)
    val DarkInversePrimary = Color(0xFF1B2432)

    val Scrim = Color(0xFF000000)
}

val QuireLightColorScheme: ColorScheme = lightColorScheme(
    primary = QuireColors.LightPrimary,
    onPrimary = QuireColors.LightOnPrimary,
    primaryContainer = QuireColors.LightPrimaryContainer,
    onPrimaryContainer = QuireColors.LightOnPrimaryContainer,
    secondary = QuireColors.LightSecondary,
    onSecondary = QuireColors.LightOnSecondary,
    secondaryContainer = QuireColors.LightSecondaryContainer,
    onSecondaryContainer = QuireColors.LightOnSecondaryContainer,
    tertiary = QuireColors.LightTertiary,
    onTertiary = QuireColors.LightOnTertiary,
    tertiaryContainer = QuireColors.LightTertiaryContainer,
    onTertiaryContainer = QuireColors.LightOnTertiaryContainer,
    background = QuireColors.LightBackground,
    onBackground = QuireColors.LightOnBackground,
    surface = QuireColors.LightBackground,
    onSurface = QuireColors.LightOnSurface,
    surfaceVariant = QuireColors.LightSurfaceVariant,
    onSurfaceVariant = QuireColors.LightOnSurfaceVariant,
    surfaceContainerLowest = QuireColors.LightSurfaceContainerLowest,
    surfaceContainerLow = QuireColors.LightSurfaceContainerLow,
    surfaceContainer = QuireColors.LightSurfaceContainer,
    surfaceContainerHigh = QuireColors.LightSurfaceContainerHigh,
    surfaceContainerHighest = QuireColors.LightSurfaceContainerHighest,
    outline = QuireColors.LightOutline,
    outlineVariant = QuireColors.LightOutlineVariant,
    error = QuireColors.LightError,
    onError = QuireColors.LightOnError,
    errorContainer = QuireColors.LightErrorContainer,
    onErrorContainer = QuireColors.LightOnErrorContainer,
    inverseSurface = QuireColors.LightInverseSurface,
    inverseOnSurface = QuireColors.LightInverseOnSurface,
    inversePrimary = QuireColors.LightInversePrimary,
    scrim = QuireColors.Scrim,
)

val QuireDarkColorScheme: ColorScheme = darkColorScheme(
    primary = QuireColors.DarkPrimary,
    onPrimary = QuireColors.DarkOnPrimary,
    primaryContainer = QuireColors.DarkPrimaryContainer,
    onPrimaryContainer = QuireColors.DarkOnPrimaryContainer,
    secondary = QuireColors.DarkSecondary,
    onSecondary = QuireColors.DarkOnSecondary,
    secondaryContainer = QuireColors.DarkSecondaryContainer,
    onSecondaryContainer = QuireColors.DarkOnSecondaryContainer,
    tertiary = QuireColors.DarkTertiary,
    onTertiary = QuireColors.DarkOnTertiary,
    tertiaryContainer = QuireColors.DarkTertiaryContainer,
    onTertiaryContainer = QuireColors.DarkOnTertiaryContainer,
    background = QuireColors.DarkBackground,
    onBackground = QuireColors.DarkOnBackground,
    surface = QuireColors.DarkBackground,
    onSurface = QuireColors.DarkOnSurface,
    surfaceVariant = QuireColors.DarkSurfaceVariant,
    onSurfaceVariant = QuireColors.DarkOnSurfaceVariant,
    surfaceContainerLowest = QuireColors.DarkSurfaceContainerLowest,
    surfaceContainerLow = QuireColors.DarkSurfaceContainerLow,
    surfaceContainer = QuireColors.DarkSurfaceContainer,
    surfaceContainerHigh = QuireColors.DarkSurfaceContainerHigh,
    surfaceContainerHighest = QuireColors.DarkSurfaceContainerHighest,
    outline = QuireColors.DarkOutline,
    outlineVariant = QuireColors.DarkOutlineVariant,
    error = QuireColors.DarkError,
    onError = QuireColors.DarkOnError,
    errorContainer = QuireColors.DarkErrorContainer,
    onErrorContainer = QuireColors.DarkOnErrorContainer,
    inverseSurface = QuireColors.DarkInverseSurface,
    inverseOnSurface = QuireColors.DarkInverseOnSurface,
    inversePrimary = QuireColors.DarkInversePrimary,
    scrim = QuireColors.Scrim,
)
