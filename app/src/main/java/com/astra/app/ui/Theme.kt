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
import com.astra.app.field.FieldSettings

/** Night-vision palette: pure black for AMOLED, deep red accents to protect dark adaptation in the field. */
object AstraColors {
    val Sky = Color(0xFF000000)
    val Panel get() = if (FieldSettings.nightVision) Color(0xEE210400) else Color(0xE6222632)
    val Red get() = if (FieldSettings.nightVision) Color(0xFFB33423) else Color(0xFFFF625F)
    val Ink get() = if (FieldSettings.nightVision) Color(0xFFD95638) else Color(0xFFF1F1F5)
    val Dim get() = if (FieldSettings.nightVision) Color(0xFF87321F) else Color(0xFFADB0BE)
    val Amber get() = if (FieldSettings.nightVision) Color(0xFFB33C22) else Color(0xFFE0A040)
    val Mint get() = if (FieldSettings.nightVision) Color(0xFFB33C22) else Color(0xFF59D9A0)
}

/** Translucent surfaces keep the camera visible around and through the panel. */
fun Modifier.glassPanel(radius: Int = 22): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    val colors = if (FieldSettings.nightVision) listOf(Color(0xF32A0803), Color(0xFA100200))
        else listOf(Color(0xED343844), Color(0xF21A1D28))
    return clip(shape).background(Brush.verticalGradient(colors))
        .border(1.dp, if (FieldSettings.nightVision) Color(0x667A2010) else Color(0x55DCE4FF), shape)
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
