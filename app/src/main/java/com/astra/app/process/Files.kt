package com.astra.app.process

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Resolves the public paths stored in the database (relative to external storage) to readable files. */
class Files(private val ctx: Context) {
    private val temps = ArrayList<File>()

    fun readable(rel: String): File? {
        val direct = File(Environment.getExternalStorageDirectory(), rel)
        if (direct.canRead() && direct.length() > 0) return direct
        // fall back to MediaStore and copy (scoped storage devices that refuse the direct path)
        val dir = rel.substringBeforeLast('/') + "/"
        val name = rel.substringAfterLast('/')
        val uri = ctx.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(dir, name), null,
        )?.use { c ->
            if (c.moveToFirst()) android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null
        } ?: return null
        val tmp = File(ctx.cacheDir, "proc_$name").also { temps.add(it) }
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            tmp
        } catch (e: Exception) {
            null
        }
    }

    fun cleanup() { temps.forEach { runCatching { it.delete() } }; temps.clear() }

    companion object {
        fun workDir(ctx: Context, sessionId: Long): File = File(ctx.filesDir, "proc/$sessionId").also { it.mkdirs() }
    }
}
