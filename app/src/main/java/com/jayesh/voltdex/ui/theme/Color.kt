package com.jayesh.voltdex.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Light Theme Palette (aligned with VoltDex light-theme reference)
val LightPrimary = Color(0xFF00183A)
val LightPrimaryPressed = Color(0xFF0C2A57)
val LightPrimaryContainer = Color(0xFFE6F1FF)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightOnPrimaryContainer = Color(0xFF001538)
val LightBackground = Color(0xFFFAFAFD)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFF3F5FA)
val LightPrimaryText = Color(0xFF08090C)
val LightSecondaryText = Color(0xFF48485C)
val LightBorder = Color(0xFFD8D9E3)
val LightPrice = Color(0xFF001538)
val LightError = Color(0xFFB42318)
val LightErrorContainer = Color(0xFFFEF3F2)
val LightDemoBadgeBg = Color(0xFFFFFAEB)
val LightDemoBadgeBorder = Color(0xFFFEDF89)
val LightDemoBadgeText = Color(0xFFB54708)

val LightNavBar = Color(0xFF00183A)
val LightNavActiveContainer = Color(0xFFFFFFFF)
val LightNavActiveContent = Color(0xFF00183A)
val LightNavInactiveContent = Color(0xFFFFFFFF)
val LightSearchBannerStart = Color(0xFFB2DAFF)
val LightSearchBannerEnd = Color(0xFF95CCFF)
val LightAvatarBackground = Color(0xFFB9DCFF)
val LightThumbnailContainer = Color(0xFFC2E1FF)
val LightSearchFieldFill = Color(0xFFF4F5F9)

// Dark Theme Palette
val DarkBackground = Color(0xFF080F1F)
val DarkSurface = Color(0xFF111D30)
val DarkSurfaceVariant = Color(0xFF1B2B44)
val DarkPrimary = Color(0xFF98D4FF)
val DarkPrimaryPressed = Color(0xFF78BBEE)
val DarkPrimaryContainer = Color(0xFF1D3C61)
val DarkOnPrimary = Color(0xFF07152C)
val DarkOnPrimaryContainer = Color(0xFFD7ECFF)
val DarkPrimaryText = Color(0xFFF5F7FF)
val DarkSecondaryText = Color(0xFFB7D0E7)
val DarkBorder = Color(0xFF415C79)
val DarkPrice = Color(0xFF98D4FF)
val DarkError = Color(0xFFF97066)
val DarkErrorContainer = Color(0xFF3A1A1A)
val DarkDemoBadgeBg = Color(0xFF2B2212)
val DarkDemoBadgeBorder = Color(0xFF5C4315)
val DarkDemoBadgeText = Color(0xFFFEC84B)

val DarkNavBar = Color(0xFF0E213D)
val DarkNavActiveContainer = Color(0xFF98D4FF)
val DarkNavActiveContent = Color(0xFF07152C)
val DarkNavInactiveContent = Color(0xFFE5EEF8)
val DarkSearchBannerStart = Color(0xFF154C86)
val DarkSearchBannerEnd = Color(0xFF092C58)
val DarkAvatarBackground = Color(0xFF1D3C61)
val DarkThumbnailContainer = Color(0xFF1B3556)
val DarkSearchFieldFill = Color(0xFF16243B)

@Immutable
data class VoltDexExtendedColors(
    val primaryPressed: Color,
    val border: Color,
    val price: Color,
    val secondaryText: Color,
    val demoBadgeBackground: Color,
    val demoBadgeBorder: Color,
    val demoBadgeContent: Color,
    val navBar: Color,
    val navActiveContainer: Color,
    val navActiveContent: Color,
    val navInactiveContent: Color,
    val searchBannerStart: Color,
    val searchBannerEnd: Color,
    val avatarBackground: Color,
    val thumbnailContainer: Color,
    val searchFieldFill: Color
)

val LightExtendedColors = VoltDexExtendedColors(
    primaryPressed = LightPrimaryPressed,
    border = LightBorder,
    price = LightPrice,
    secondaryText = LightSecondaryText,
    demoBadgeBackground = LightDemoBadgeBg,
    demoBadgeBorder = LightDemoBadgeBorder,
    demoBadgeContent = LightDemoBadgeText,
    navBar = LightNavBar,
    navActiveContainer = LightNavActiveContainer,
    navActiveContent = LightNavActiveContent,
    navInactiveContent = LightNavInactiveContent,
    searchBannerStart = LightSearchBannerStart,
    searchBannerEnd = LightSearchBannerEnd,
    avatarBackground = LightAvatarBackground,
    thumbnailContainer = LightThumbnailContainer,
    searchFieldFill = LightSearchFieldFill
)

val DarkExtendedColors = VoltDexExtendedColors(
    primaryPressed = DarkPrimaryPressed,
    border = DarkBorder,
    price = DarkPrice,
    secondaryText = DarkSecondaryText,
    demoBadgeBackground = DarkDemoBadgeBg,
    demoBadgeBorder = DarkDemoBadgeBorder,
    demoBadgeContent = DarkDemoBadgeText,
    navBar = DarkNavBar,
    navActiveContainer = DarkNavActiveContainer,
    navActiveContent = DarkNavActiveContent,
    navInactiveContent = DarkNavInactiveContent,
    searchBannerStart = DarkSearchBannerStart,
    searchBannerEnd = DarkSearchBannerEnd,
    avatarBackground = DarkAvatarBackground,
    thumbnailContainer = DarkThumbnailContainer,
    searchFieldFill = DarkSearchFieldFill
)

val LocalVoltDexColors = staticCompositionLocalOf { LightExtendedColors }
