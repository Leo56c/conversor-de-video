package com.leandro.conversorvideo.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AppColors {
    val Bg = Color(0xFF0D1117)
    val Surface = Color(0xFF161B22)
    val SurfaceAlt = Color(0xFF1C2333)
    val Border = Color(0xFF30363D)
    val Text = Color(0xFFE6EDF3)
    val TextSec = Color(0xFF8B949E)
    val TextDim = Color(0xFF6E7681)
    val Accent = Color(0xFF58A6FF)
    val Success = Color(0xFF3FB950)
    val Danger = Color(0xFFF85149)
    val Warning = Color(0xFFD29922)
    val Purple = Color(0xFF8957E5)
    val ProgressBg = Color(0xFF21262D)
}

private val DarkPalette = darkColorScheme(
    primary = AppColors.Accent,
    onPrimary = Color.White,
    secondary = AppColors.Success,
    background = AppColors.Bg,
    onBackground = AppColors.Text,
    surface = AppColors.Surface,
    onSurface = AppColors.Text,
    surfaceVariant = AppColors.SurfaceAlt,
    onSurfaceVariant = AppColors.TextSec,
    outline = AppColors.Border,
    error = AppColors.Danger
)

@Composable
fun ConversorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkPalette,
        content = content
    )
}
