package dev.synapsehealth.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object FlexokiColors {
    val Paper = Color(0xFFFFFCF0)
    val Bg2 = Color(0xFFF2F0E5)
    val UiLine = Color(0xFFE6E4D9)
    val UiBorder = Color(0xFFCECDC3)
    val Ink = Color(0xFF100F0F)
    val Muted = Color(0xFF6F6E69)
    val Faint = Color(0xFF878580)
    val Cyan = Color(0xFF24837B)
    val CyanSoft = Color(0xFFE1ECE6)
    val Blue = Color(0xFF205EA6)
    val BlueSoft = Color(0xFFE1EAF2)
    val Green = Color(0xFF66800B)
    val GreenSoft = Color(0xFFEDF0DF)
    val Amber = Color(0xFFAD8301)
    val Red = Color(0xFFAF3029)
}

private val FlexokiLightScheme = lightColorScheme(
    primary = FlexokiColors.Cyan,
    onPrimary = Color.White,
    primaryContainer = FlexokiColors.CyanSoft,
    onPrimaryContainer = FlexokiColors.Ink,
    secondary = FlexokiColors.Blue,
    onSecondary = Color.White,
    secondaryContainer = FlexokiColors.BlueSoft,
    onSecondaryContainer = FlexokiColors.Ink,
    background = FlexokiColors.Paper,
    onBackground = FlexokiColors.Ink,
    surface = FlexokiColors.Paper,
    onSurface = FlexokiColors.Ink,
    surfaceVariant = FlexokiColors.Bg2,
    onSurfaceVariant = FlexokiColors.Muted,
    outline = FlexokiColors.UiBorder,
    outlineVariant = FlexokiColors.UiLine,
    error = FlexokiColors.Red,
    onError = Color.White,
)

@Composable
fun FlexokiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FlexokiLightScheme,
        content = content,
    )
}
