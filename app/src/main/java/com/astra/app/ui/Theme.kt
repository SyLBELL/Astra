package com.astra.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** Night-vision palette: pure black for AMOLED, deep red accents to protect dark adaptation in the field. */
object AstraColors {
    val Sky = Color(0xFF000000)
    val Panel = Color(0xE6222632)
    val Red = Color(0xFFFF625F)
    val Ink = Color(0xFFF1F1F5)
    val Dim = Color(0xFFADB0BE)
    val Amber = Color(0xFFE0A040)
    val Mint = Color(0xFF59D9A0)
}

/** Translucent surfaces keep the camera visible around and through the panel. */
fun Modifier.glassPanel(radius: Int = 22): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape).background(Brush.verticalGradient(listOf(Color(0xED343844), Color(0xF21A1D28))))
        .border(1.dp, Color(0x55DCE4FF), shape)
}

@Composable
fun AstraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AstraColors.Red,
            onPrimary = Color.Black,
            background = AstraColors.Sky,
            onBackground = AstraColors.Ink,
            surface = AstraColors.Sky,
            onSurface = AstraColors.Ink,
            surfaceVariant = AstraColors.Panel,
            error = AstraColors.Amber,
        ),
        content = content,
    )
}
