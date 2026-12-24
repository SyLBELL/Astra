package com.astra.app.ui

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astra.app.device.GalleryItem
import com.astra.app.device.GalleryRepo
import com.astra.app.device.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtDate(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
private fun fmtSize(b: Long): String = if (b >= 1_000_000) "%.1f MB".format(b / 1e6) else "%.0f KB".format(b / 1e3)

@Composable
fun GalleryScreen(onBack: () -> Unit, onStacking: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var tab by remember { mutableStateOf(0) }
    var openPhoto by remember { mutableStateOf<GalleryItem?>(null) }
    var openLog by remember { mutableStateOf<GalleryItem?>(null) }
    var logCategory by remember { mutableStateOf<LogCategory?>(null) }
    var photoFolder by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            loading = true
            items = withContext(Dispatchers.IO) { GalleryRepo.load(ctx) }
            loading = false
        }
    }
    LaunchedEffect(Unit) { reload() }

    val photos = items.filter { it.isPhoto }
    val logs = items.filter { it.isLog }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!LocalFeatureSheet.current) TextButton(onClick = onBack) { Text("Camera") }
            Text("Photos & reports", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 8.dp))
            TextButton(onClick = onStacking) { Text("Stacking") }
            TextButton(onClick = { reload() }) { Text("Refresh") }
        }
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Photos (${photos.size})") })
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Logs and reports (${logs.size})") })
        }
        Spacer(Modifier.padding(2.dp))

        if (loading) {
            Text("Loading", Modifier.padding(16.dp), color = AstraColors.Dim)
        } else if (tab == 0) {
            if (photos.isEmpty()) {
                Text("No photos yet. Shoot something in the Camera screen.", Modifier.padding(16.dp), color = AstraColors.Dim)
            } else {
                val folders = photos.groupBy { it.relativePath.ifBlank { "Download/ASTRA/Other" } }.toSortedMap()
                if (photoFolder == null) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        folders.forEach { (path, files) ->
                            item(key = path) {
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AstraColors.Panel)
                                        .clickable { photoFolder = path }.padding(14.dp),
                                ) {
                                    val folder = path.trimEnd('/').substringAfterLast('/').ifBlank { "ASTRA" }
                                    Text(folder, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Text(path.trimEnd('/').substringBeforeLast('/', "ASTRA").substringAfterLast('/'), color = AstraColors.Dim, style = MaterialTheme.typography.labelSmall)
                                    Text("${files.size} photos · ${files.sumOf { it.size }.let(::fmtSize)}", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { photoFolder = null }) { Text("All folders") }
                            Text(photoFolder!!.removePrefix("Download/ASTRA/").trimEnd('/'), style = MaterialTheme.typography.titleSmall)
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3), contentPadding = PaddingValues(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(folders[photoFolder].orEmpty(), key = { it.uri.toString() }) { item ->
                                Thumb(item, Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).clickable { openPhoto = item })
                            }
                        }
                    }
                }
            }
        } else {
            val grouped = logs.groupBy { LogCategory.fromName(it.name) }
            if (logs.isEmpty()) {
                Text("No logs yet.", Modifier.padding(16.dp), color = AstraColors.Dim)
            } else if (logCategory == null) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LogCategory.values().filter { grouped[it]?.isNotEmpty() == true }) { category ->
                        Text(
                            category.folder + " (" + grouped[category].orEmpty().size + ")",
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AstraColors.Panel)
                                .clickable { logCategory = category }.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    TextButton(onClick = { logCategory = null }) { Text("All log folders") }
                    Text(logCategory?.folder.orEmpty(), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium)
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(grouped[logCategory].orEmpty(), key = { it.uri.toString() }) { item ->
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AstraColors.Panel)
                                    .clickable { openLog = item }.padding(10.dp),
                            ) {
                                Text(item.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                                Text(fmtDate(item.dateMs) + "   " + fmtSize(item.size), color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }

    openPhoto?.let { item ->
        PhotoViewer(item, onClose = { openPhoto = null }, onDeleted = { openPhoto = null; reload() })
    }
    openLog?.let { item -> LogViewer(item, onClose = { openLog = null }) }
}

@Composable
private fun Thumb(item: GalleryItem, modifier: Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(item.uri) { mutableStateOf(GalleryRepo.cached(item)?.asImageBitmap()) }
    var failed by remember(item.uri) { mutableStateOf(false) }
    LaunchedEffect(item.uri) {
        if (bmp == null) {
            val b = GalleryRepo.thumbnail(ctx, item, 320)
            if (b != null) bmp = b.asImageBitmap() else failed = true
        }
    }
    Box(modifier.background(AstraColors.Panel), contentAlignment = Alignment.Center) {
        bmp?.let { Image(bitmap = it, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (bmp == null) {
            Text(if (failed) item.ext else "...", color = AstraColors.Dim, style = MaterialTheme.typography.labelMedium)
        }
        Text(
            item.ext,
            Modifier.align(Alignment.BottomStart).padding(4.dp).clip(RoundedCornerShape(4.dp))
                .background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun PhotoViewer(item: GalleryItem, onClose: () -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    var bmp by remember(item.uri) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember(item.uri) { mutableStateOf(false) }
    var scale by remember(item.uri) { mutableFloatStateOf(1f) }
    var offset by remember(item.uri) { mutableStateOf(Offset.Zero) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(item.uri) {
        val b = GalleryRepo.full(ctx, item)
        if (b != null) bmp = b.asImageBitmap() else failed = true
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val image = bmp
            if (image != null) {
                Image(
                    bitmap = image, contentDescription = item.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                        .pointerInput(item.uri) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 8f)
                                offset = if (scale > 1f) offset + pan else Offset.Zero
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                )
            } else {
                Text(
                    if (failed) "This ${item.ext} cannot be previewed here. Use Open with..." else "Decoding...",
                    Modifier.align(Alignment.Center).padding(24.dp), color = AstraColors.Dim,
                )
            }
            Column(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x99000000)).padding(8.dp)) {
                Text(item.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Text("${fmtDate(item.dateMs)}   ${fmtSize(item.size)}", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                TextButton(onClick = onClose) { Text("Close") }
                TextButton(onClick = {
                    val i = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(item.uri, item.mime.ifEmpty { "image/*" })
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try { ctx.startActivity(i) } catch (e: Exception) { /* no viewer installed */ }
                }) { Text("Open with") }
                TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = AstraColors.Amber) }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this file?") },
            text = { Text(item.name) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    GalleryRepo.delete(ctx, item)
                    onDeleted()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LogViewer(item: GalleryItem, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var text by remember(item.uri) { mutableStateOf("Loading...") }
    LaunchedEffect(item.uri) {
        text = withContext(Dispatchers.IO) { GalleryRepo.readText(ctx, item.uri) }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onClose) { Text("Close") }
                TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text("Copy") }
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, item.name)
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    try { ctx.startActivity(Intent.createChooser(send, "Share log")) } catch (e: Exception) { /* nothing to share with */ }
                }) { Text("Share") }
            }
            Text(item.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = AstraColors.Dim)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
                Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
