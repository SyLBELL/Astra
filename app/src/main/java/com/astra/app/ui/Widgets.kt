package com.astra.app.ui

import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val LocalFeatureSheet = staticCompositionLocalOf { false }

@Composable
fun FeatureSheet(visible: Boolean, title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val panelHeight = maxHeight * 0.88f
        AnimatedVisibility(visible, modifier = Modifier.align(Alignment.Center), enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize().background(Color(0x44000000)).clickable(onClick = onClose))
        }
        AnimatedVisibility(
            visible, modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(230, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(190, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(150)),
        ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = panelHeight)
                .padding(horizontal = 8.dp, vertical = 6.dp).glassPanel()
                .clickable { },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onClose) { Text("Close") }
            }
            CompositionLocalProvider(LocalFeatureSheet provides true) { content() }
        }
        }
    }
}

/** Common frame of the feature screens with a scrolling body. */
@Composable
fun ScreenFrame(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (LocalFeatureSheet.current) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
            Box(Modifier.size(16.dp))
        }
        return
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Camera") }
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
            Box(Modifier.size(24.dp))
        }
    }
}

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xA6242835)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = AstraColors.Red)
        content()
    }
}

/** Press-and-hold repeating, outlined step button. */
@Composable
fun StepperButton(label: String, onStep: () -> Unit) {
    val current by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(width = 52.dp, height = 38.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF151823))
            .border(1.5.dp, Color(0xFF6B7080), RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    current()
                    val rep = scope.launch { delay(450); while (true) { current(); delay(110) } }
                    tryAwaitRelease()
                    rep.cancel()
                })
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.titleMedium, color = AstraColors.Ink) }
}

@Composable
fun StepRow(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = AstraColors.Dim, style = MaterialTheme.typography.bodyMedium)
        StepperButton("\u2212", onMinus)
        Text(value, Modifier.padding(horizontal = 10.dp).size(width = 92.dp, height = 22.dp), fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        StepperButton("+", onPlus)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChoiceRow(label: String? = null, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label != null) Text(label, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEachIndexed { i, o -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o) }) }
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, note: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (note != null) Text(note, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun InfoLines(lines: List<String>, color: Color = AstraColors.Ink, mono: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { Text(it, color = color, style = MaterialTheme.typography.bodySmall, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default) }
    }
}

@Composable
fun Warn(lines: List<String>) { if (lines.isNotEmpty()) InfoLines(lines, AstraColors.Amber) }

@Composable
fun Primary(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(text) }
}

@Composable
fun Clickable(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)) { content() }
}

fun fmtDur(ms: Long): String {
    val m = ms / 60_000L
    return if (m >= 60) "${m / 60} h ${m % 60} min" else if (m >= 1) "$m min" else "${ms / 1000} s"
}
fun fmtSecs(ns: Long): String { val s = ns / 1e9; return if (s >= 1.0) (if (s == Math.floor(s)) "${s.toInt()} s" else "%.1f s".format(s)) else "1/${Math.round(1.0 / s)} s" }

/** Progress of the background processing job (stacking, trail, video). */
@Composable
fun ProcessStatus() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val s by com.astra.app.process.ProcessHub.state.collectAsState()
    if (!s.running && s.message.isEmpty() && s.finishedMs == 0L) return
    Section("Processing") {
        if (s.running) {
            Text("${s.title}", style = MaterialTheme.typography.bodyMedium)
            Text(s.stage, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { com.astra.app.process.ProcessScheduler.cancel(ctx) }) { Text("Cancel") }
        } else {
            Text(if (s.ok) "Done" else "Failed", color = if (s.ok) AstraColors.Ink else AstraColors.Amber, style = MaterialTheme.typography.bodyMedium)
            Text(s.message, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
    }
}
