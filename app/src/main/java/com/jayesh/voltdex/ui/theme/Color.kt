package com.jayesh.voltdex.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Light Theme Palette
val LightPrimary = Color(0xFF155EEF)
val LightPrimaryPressed = Color(0xFF004EEB)
val LightPrimaryContainer = Color(0xFFEAF2FF)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightOnPrimaryContainer = Color(0xFF00329E)
val LightBackground = Color(0xFFF7F8FA)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFF2F4F7)
val LightPrimaryText = Color(0xFF101828)
val LightSecondaryText = Color(0xFF667085)
val LightBorder = Color(0xFFE4E7EC)
val LightPrice = Color(0xFF067647)
val LightError = Color(0xFFB42318)
val LightErrorContainer = Color(0xFFFEF3F2)
val LightDemoBadgeBg = Color(0xFFFFFAEB)
val LightDemoBadgeBorder = Color(0xFFFEDF89)
val LightDemoBadgeText = Color(0xFFB54708)

// Dark Theme Palette
val DarkBackground = Color(0xFF101318)
val DarkSurface = Color(0xFF1A1E26)
val DarkSurfaceVariant = Color(0xFF232934)
val DarkPrimary = Color(0xFF84ADFF)
val DarkPrimaryPressed = Color(0xFF6698FF)
val DarkPrimaryContainer = Color(0xFF192B4D)
val DarkOnPrimary = Color(0xFF091D42)
val DarkOnPrimaryContainer = Color(0xFFD6E4FF)
val DarkPrimaryText = Color(0xFFF2F4F7)
val DarkSecondaryText = Color(0xFFAAB2C0)
val DarkBorder = Color(0xFF303744)
val DarkPrice = Color(0xFF75E0A7)
val DarkError = Color(0xFFF97066)
val DarkErrorContainer = Color(0xFF3A1A1A)
val DarkDemoBadgeBg = Color(0xFF2B2212)
val DarkDemoBadgeBorder = Color(0xFF5C4315)
val DarkDemoBadgeText = Color(0xFFFEC84B)

@Immutable
data class VoltDexExtendedColors(
    val primaryPressed: Color,
    val border: Color,
    val price: Color,
    val secondaryText: Color,
    val demoBadgeBackground: Color,
    val demoBadgeBorder: Color,
    val demoBadgeContent: Color
)

val LightExtendedColors = VoltDexExtendedColors(
    primaryPressed = LightPrimaryPressed,
    border = LightBorder,
    price = LightPrice,
    secondaryText = LightSecondaryText,
    demoBadgeBackground = LightDemoBadgeBg,
    demoBadgeBorder = LightDemoBadgeBorder,
    demoBadgeContent = LightDemoBadgeText
)

val DarkExtendedColors = VoltDexExtendedColors(
    primaryPressed = DarkPrimaryPressed,
    border = DarkBorder,
    price = DarkPrice,
    secondaryText = DarkSecondaryText,
    demoBadgeBackground = DarkDemoBadgeBg,
    demoBadgeBorder = DarkDemoBadgeBorder,
    demoBadgeContent = DarkDemoBadgeText
)

val LocalVoltDexColors = staticCompositionLocalOf { LightExtendedColors }
