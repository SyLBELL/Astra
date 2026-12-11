package com.astra.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Night-vision palette: pure black for AMOLED, deep red accents to protect dark adaptation in the field. */
object AstraColors {
    val Sky = Color(0xFF000000)
    val Panel = Color(0xFF0A0C14)
    val Red = Color(0xFFD23B3B)
    val Ink = Color(0xFFD9D4CF)
    val Dim = Color(0xFF7D7A86)
    val Amber = Color(0xFFE0A040)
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
