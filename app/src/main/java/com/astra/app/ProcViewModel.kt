package com.astra.app

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.astra.app.data.AstraDb
import com.astra.app.nat.Native
import com.astra.app.process.FinishOpts
import com.astra.app.process.Files
import com.astra.app.process.ProcessJob
import com.astra.app.process.ProcessScheduler
import com.astra.app.process.Processing
import com.astra.app.process.StackOpts
import com.astra.app.process.TrailOpts
import com.astra.app.process.VideoOpts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** State of the stacking / startrail / video processing screens. */
class ProcViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app
    private val db = AstraDb.get(app)
    val sessions = db.sessions().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    var selectedId by mutableLongStateOf(0L)
    var counts by mutableStateOf(listOf(0, 0, 0, 0, 0))        // L D F B T
    var lightKinds by mutableStateOf(listOf<Pair<String, Int>>())   // light frame sets in the session, e.g. L1, L2
    var st by mutableStateOf(StackOpts())
    var tr by mutableStateOf(TrailOpts())
    var fin by mutableStateOf(FinishOpts())
    var vid by mutableStateOf(VideoOpts())
    var preview by mutableStateOf<Bitmap?>(null)
    var previewBusy by mutableStateOf(false)
    var trailReady by mutableStateOf(false)
    var message by mutableStateOf("")

    fun select(id: Long) {
        selectedId = id
        preview = null
        viewModelScope.launch {
            counts = listOf("L", "D", "F", "B", "T").map { db.frames().count(id, it) }
            lightKinds = db.frames().kinds(id).filter { it.startsWith("L") }.sorted().map { it to db.frames().count(id, it) }
            val k = lightKinds.maxByOrNull { it.second }?.first ?: "L"
            st = st.copy(kind = k); tr = tr.copy(kind = k)
            trailReady = Files.workDir(ctx, id).resolve("trail_max.f3").exists()
        }
    }

    fun outputs(id: Long) = db.outputs().watch(id)

    fun enqueue(type: String) {
        if (selectedId == 0L) return
        message = ""
        ProcessScheduler.enqueue(ctx, ProcessJob(type, selectedId, st, tr, vid))
    }

    fun refreshTrail() {
        viewModelScope.launch { trailReady = Files.workDir(ctx, selectedId).resolve("trail_max.f3").exists() }
    }

    private suspend fun load(path: String): Bitmap? = withContext(Dispatchers.Default) {
        val px = Native.readPreview(path)
        if (px.size < 3) null else Bitmap.createBitmap(px, 2, px[0], px[0], px[1], Bitmap.Config.ARGB_8888)
    }

    fun renderTrailPreview() {
        val s = sessions.value.firstOrNull { it.id == selectedId } ?: return
        viewModelScope.launch {
            previewBusy = true
            val path = Processing.finishTrail(ctx, s, fin, save = false)
            if (path != null) preview = load(path)
            previewBusy = false
        }
    }

    fun saveTrail() {
        val s = sessions.value.firstOrNull { it.id == selectedId } ?: return
        viewModelScope.launch {
            previewBusy = true
            val r = Processing.finishTrail(ctx, s, fin, save = true)
            message = r ?: "Saving failed"
            previewBusy = false
        }
    }
}
