package com.astra.app.field

import android.content.Context
import com.astra.app.data.AstraDb
import com.astra.app.data.AstraJson
import com.astra.app.data.FrameEntity
import com.astra.app.session.SessionMeta
import kotlinx.serialization.decodeFromString
import kotlin.math.abs

data class DarkSet(val sessionId: Long, val name: String, val meta: SessionMeta, val frames: List<FrameEntity>)

/** Library entries reference existing RAWs. Deleting a source session removes its availability. */
object DarkLibrary {
    suspend fun entries(ctx: Context): List<DarkSet> {
        val db=AstraDb.get(ctx)
        return db.sessions().list().mapNotNull { s ->
            val frames=db.frames().byKind(s.id,"D").filter { it.rawPath != null }
            val meta=runCatching { AstraJson.decodeFromString<SessionMeta>(s.metaJson) }.getOrNull()
            if (frames.size < 3 || meta == null) null else DarkSet(s.id,s.name,meta,frames)
        }
    }
    fun compatible(dark: DarkSet, meta: SessionMeta, lights: List<FrameEntity>): Boolean {
        val ref=lights.firstOrNull() ?: return false
        if (dark.meta.cameraId != meta.cameraId || !dark.meta.geom().contentEquals(meta.geom())) return false
        fun same(f: FrameEntity) = f.iso == ref.iso && ref.exposureNs > 0 && abs(f.exposureNs-ref.exposureNs).toDouble()/ref.exposureNs <= .02
        return lights.all(::same) && dark.frames.all(::same)
    }
}
