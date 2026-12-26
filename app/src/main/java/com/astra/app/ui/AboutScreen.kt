package com.astra.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalUriHandler
import com.astra.app.R

@Composable
fun AboutScreen(onBack: () -> Unit, onPermissions: () -> Unit) {
    val uri = LocalUriHandler.current
    ScreenFrame("About", onBack) {
        Image(
            painter = painterResource(R.drawable.astra_lockup),
            contentDescription = "Astra Astronomy Camera. Vibecoded For Infinix GT 30 Pro.",
            modifier = Modifier.fillMaxWidth().aspectRatio(1152f / 200f),
        )
        OutlinedButton(onClick = onPermissions) { Text("Permissions and battery") }
        Text("ASTRA", style = MaterialTheme.typography.titleMedium)
        Text("Smartphone astrophotography and RAW capture.", color = AstraColors.Dim)
        Text("Sky catalog: HYG v4.1 by David Nash / Astronexus.", color = AstraColors.Dim)
        OutlinedButton(onClick = { uri.openUri("https://github.com/astronexus/HYG-Database") }) { Text("HYG catalog source") }
        OutlinedButton(onClick = { uri.openUri("https://creativecommons.org/licenses/by-sa/4.0/") }) { Text("CC BY-SA 4.0 license") }
    }
}
