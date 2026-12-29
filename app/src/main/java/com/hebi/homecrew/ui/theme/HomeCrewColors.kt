package com.hebi.homecrew.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class HomeCrewColors(
    val ink: Color,
    val surface: Color,
    val background: Color,
    val subtle: Color,
    val border: Color,
    val inputBorder: Color,
    val muted: Color,
    val success: Color,
    val warning: Color,
    val error: Color
)

val LightHomeCrewColors = HomeCrewColors(
    ink = Color(0xFF171717),
    surface = Color(0xFFFFFFFF),
    background = Color(0xFFF5F6F8),
    subtle = Color(0xFFEDEFF2),
    border = Color(0xFFDFE1E5),
    inputBorder = Color(0xFF777C85),
    muted = Color(0xFF5E626B),
    success = Color(0xFF171717),
    warning = Color(0xFF952C25),
    error = Color(0xFFB42330)
)

val DarkHomeCrewColors = HomeCrewColors(
    ink = Color(0xFFF5F5F5),
    surface = Color(0xFF1E1E1E),
    background = Color(0xFF121212),
    subtle = Color(0xFF2A2D31),
    border = Color(0xFF41454C),
    inputBorder = Color(0xFF969BA5),
    muted = Color(0xFFB7BCC5),
    success = Color(0xFFF5F5F5),
    warning = Color(0xFFFFC0AD),
    error = Color(0xFFFFB4B4)
)

val LocalHomeCrewColors = staticCompositionLocalOf { LightHomeCrewColors }
