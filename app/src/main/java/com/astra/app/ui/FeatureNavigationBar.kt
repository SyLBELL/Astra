package com.astra.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

internal data class FeatureAction(
    val label: String,
    val checked: Boolean? = null,
    val onClick: () -> Unit,
)

/** Gallery remains visible while the other camera features scroll horizontally. */
@Composable
internal fun FeatureNavigationBar(onGallery: () -> Unit, actions: List<FeatureAction>) {
    Row(
        Modifier.fillMaxWidth().height(54.dp).background(Color(0xFF101117)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeatureButton(
            FeatureAction("Gallery", onClick = onGallery),
            Modifier.padding(start = 8.dp, end = 6.dp),
            pinned = true,
        )
        Box(Modifier.width(1.dp).height(28.dp).background(Color(0xFF383B49)))
        Row(
            Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions.forEach { action -> FeatureButton(action) }
        }
    }
}

@Composable
private fun FeatureButton(action: FeatureAction, modifier: Modifier = Modifier, pinned: Boolean = false) {
    val shape = RoundedCornerShape(8.dp)
    val highlighted = pinned || action.checked == true
    Box(
        modifier.height(46.dp).clip(shape)
            .background(if (highlighted) Color(0xFF252932) else Color(0xFF171922))
            .border(1.dp, if (highlighted) AstraColors.Amber else Color(0xFF383B49), shape)
            .semantics {
                if (action.checked != null) stateDescription = if (action.checked) "On" else "Off"
            }
            .clickable(onClick = action.onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            action.label,
            color = if (highlighted) AstraColors.Ink else AstraColors.Dim,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}
