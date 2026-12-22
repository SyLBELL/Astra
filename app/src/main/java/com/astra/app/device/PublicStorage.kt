package com.astra.app.device

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream
import java.io.File
import android.net.Uri
import android.os.ParcelFileDescriptor

data class SavedFile(val path: String, val bytes: Long)

/**
 * Saves files to the public Download/ASTRA folder through MediaStore (Android 10+).
 * Needs no storage permission, and the files show up in any file manager and over USB.
 */
object PublicStorage {
    const val FOLDER = "ASTRA"

    class Pending internal constructor(
        private val context: Context, private val uri: Uri,
        val pfd: ParcelFileDescriptor, val path: String,
    ) {
        fun finish() {
            pfd.close()
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        }
        fun abort() {
            runCatching { pfd.close() }
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    fun openPending(context: Context, name: String, mime: String, folder: String = FOLDER): Pending {
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$folder")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }) ?: error("MediaStore refused to create $name")
        val fd = try { resolver.openFileDescriptor(uri, "rw") ?: error("Cannot open $name") }
            catch (e: Exception) { resolver.delete(uri, null, null); throw e }
        return Pending(context, uri, fd, "Download/$folder/$name")
    }

    fun copyIn(context: Context, file: File, name: String, mime: String, folder: String): SavedFile =
        saveToDownloads(context, name, mime, folder) { out -> file.inputStream().use { it.copyTo(out) } }

    fun saveToDownloads(
        context: Context,
        displayName: String,
        mimeType: String,
        subfolder: String = FOLDER,
        write: (OutputStream) -> Unit,
    ): SavedFile {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$subfolder")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore refused to create $displayName")
        try {
            val out = resolver.openOutputStream(uri) ?: error("Cannot open output stream for $displayName")
            out.use(write)
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        val size = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
        return SavedFile("Download/$subfolder/$displayName", size)
    }
}
