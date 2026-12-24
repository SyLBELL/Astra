package com.astra.app.device

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.max

data class GalleryItem(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val dateMs: Long,
    val relativePath: String,
) {
    val ext: String get() = name.substringAfterLast('.', "").uppercase()
    val isPhoto: Boolean get() = ext == "JPG" || ext == "JPEG" || ext == "DNG"
    val isLog: Boolean get() = ext == "LOG" || ext == "TXT" || ext == "JSON"
}

/** Lists what ASTRA saved under Download/ASTRA* and decodes thumbnails / full images. */
object GalleryRepo {
    private val gate = Semaphore(2)
    private val cache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun load(ctx: Context): List<GalleryItem> {
        val out = ArrayList<GalleryItem>()
        val projection = arrayOf(
            MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.SIZE, MediaStore.Downloads.DATE_ADDED,
            MediaStore.Downloads.RELATIVE_PATH,
        )
        try {
            ctx.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection,
                "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?", arrayOf("Download/ASTRA%"),
                "${MediaStore.Downloads.DATE_ADDED} DESC",
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val iMime = c.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                val iDate = c.getColumnIndexOrThrow(MediaStore.Downloads.DATE_ADDED)
                val iPath = c.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)
                while (c.moveToNext()) {
                    out.add(
                        GalleryItem(
                            ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(iId)),
                            c.getString(iName) ?: "?", c.getString(iMime) ?: "", c.getLong(iSize), c.getLong(iDate) * 1000L,
                            c.getString(iPath).orEmpty(),
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // empty list on failure
        }
        return out
    }

    fun cached(item: GalleryItem): Bitmap? = cache.get(item.uri.toString())

    fun decode(ctx: Context, uri: Uri, maxSide: Int): Bitmap? = try {
        val src = ImageDecoder.createSource(ctx.contentResolver, uri)
        ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            val side = max(info.size.width, info.size.height)
            dec.setTargetSampleSize(Integer.highestOneBit((side / maxSide).coerceAtLeast(1)))
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (e: Throwable) {
        null
    }

    suspend fun thumbnail(ctx: Context, item: GalleryItem, size: Int): Bitmap? {
        cached(item)?.let { return it }
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                val b = decode(ctx, item.uri, size)
                if (b != null) cache.put(item.uri.toString(), b)
                b
            }
        }
    }

    suspend fun full(ctx: Context, item: GalleryItem): Bitmap? =
        withContext(Dispatchers.IO) { decode(ctx, item.uri, 4096) }

    fun readText(ctx: Context, uri: Uri): String = try {
        ctx.contentResolver.openInputStream(uri)?.use { String(it.readBytes()) }?.take(300_000) ?: "(empty)"
    } catch (e: Exception) {
        "Cannot read this file: ${e.message}"
    }

    fun delete(ctx: Context, item: GalleryItem): Boolean = try {
        ctx.contentResolver.delete(item.uri, null, null) > 0
    } catch (e: Exception) {
        false
    }
}
