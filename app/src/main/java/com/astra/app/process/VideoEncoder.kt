package com.astra.app.process

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import com.astra.app.device.PublicStorage
import java.io.File
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** Encodes still frames into an MP4 with MediaCodec + MediaMuxer, including a simple brightness deflicker. */
object VideoEncoder {
    class Out(val path: String, val message: String)

    private fun even(v: Int) = v and 1.inv()

    private fun pickCodec(mime: String): MediaCodecInfo? =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }

    /** Gain per frame that evens out residual brightness steps (moving average in log space). */
    fun deflickerGains(levels: List<Float>): FloatArray {
        val n = levels.size
        val g = FloatArray(n) { 1f }
        if (n < 5) return g
        val lg = levels.map { ln(max(it, 0.02f).toDouble()) }
        for (i in 0 until n) {
            var s = 0.0
            var c = 0
            for (j in max(0, i - 3)..min(n - 1, i + 3)) { s += lg[j]; c++ }
            val smooth = s / c
            g[i] = exp(smooth - lg[i]).toFloat().coerceIn(0.8f, 1.25f)
        }
        return g
    }

    fun render(
        ctx: Context, files: List<File>, levels: List<Float>, name: String, folder: String,
        fps0: Int, width0: Int, hevc: Boolean, deflicker: Boolean, rotationDeg: Int,
        progress: (Int, Int) -> Unit, cancelled: () -> Boolean,
    ): Out {
        if (files.isEmpty()) error("no frames to encode")
        var mime = if (hevc && pickCodec(MediaFormat.MIMETYPE_VIDEO_HEVC) != null) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val info = pickCodec(mime) ?: error("no hardware encoder for $mime")
        val vc = info.getCapabilitiesForType(mime).videoCapabilities
        // orientation of the frames after rotation decides landscape or portrait output
        val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(files[0].path, probe)
        val rotated = rotationDeg % 180 != 0
        val srcW = if (rotated) probe.outHeight else probe.outWidth
        val srcH = if (rotated) probe.outWidth else probe.outHeight
        val portrait = srcH > srcW
        var w: Int
        var h: Int
        if (portrait) { h = even(width0); w = even(width0 * 9 / 16) } else { w = even(width0); h = even(width0 * 9 / 16) }
        var note = ""
        if (!vc.isSizeSupported(w, h)) {
            val alt = if (portrait) 1088 to 1920 else 1920 to 1088
            note += "Requested size not supported, using ${alt.first}x${alt.second}. "
            w = alt.first; h = alt.second
            if (!vc.isSizeSupported(w, h)) { w = if (portrait) 720 else 1280; h = if (portrait) 1280 else 720 }
        }
        var fps = fps0
        if (fps > 30) {
            val upper = try { vc.getSupportedFrameRatesFor(w, h).upper.toInt() } catch (e: Exception) { 30 }
            if (upper < fps) { note += "This encoder cannot do $fps fps at ${w}x$h, using 30. "; fps = 30 }
        }
        val gains = if (deflicker) deflickerGains(levels) else FloatArray(files.size) { 1f }
        val format = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (w.toLong() * h * fps / 8).toInt().coerceIn(2_000_000, 80_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val pending = PublicStorage.openPending(ctx, name, "video/mp4", folder)
        val codec = MediaCodec.createEncoderByType(mime)
        var muxer: MediaMuxer? = null
        var track = -1
        var started = false
        val binfo = MediaCodec.BufferInfo()
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val mux = MediaMuxer(pending.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux

            fun drain(end: Boolean) {
                while (true) {
                    val idx = codec.dequeueOutputBuffer(binfo, if (end) 10_000L else 0L)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!end) return else continue }
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(codec.outputFormat); mux.start(); started = true; continue }
                    if (idx < 0) continue
                    val buf = codec.getOutputBuffer(idx)!!
                    if (binfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) binfo.size = 0
                    if (binfo.size > 0 && started) {
                        buf.position(binfo.offset); buf.limit(binfo.offset + binfo.size)
                        mux.writeSampleData(track, buf, binfo)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (binfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }

            val pixels = IntArray(w * h)
            for ((i, f) in files.withIndex()) {
                if (cancelled()) error("canceled")
                val bmp = frameBitmap(f, w, h, rotationDeg) ?: continue
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                bmp.recycle()
                var inIdx = codec.dequeueInputBuffer(10_000L)
                while (inIdx < 0) { drain(false); inIdx = codec.dequeueInputBuffer(10_000L) }
                val img = codec.getInputImage(inIdx) ?: error("encoder gave no input image")
                fillYuv(img, pixels, w, h, gains[i])
                codec.queueInputBuffer(inIdx, 0, w * h * 3 / 2, i * 1_000_000L / fps, 0)
                drain(false)
                progress(i + 1, files.size)
            }
            var inIdx = codec.dequeueInputBuffer(10_000L)
            while (inIdx < 0) { drain(false); inIdx = codec.dequeueInputBuffer(10_000L) }
            codec.queueInputBuffer(inIdx, 0, 0, files.size * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
            codec.stop()
            if (started) mux.stop()
            mux.release(); muxer = null
            codec.release()
            pending.finish()
            return Out(pending.path, "$note${files.size} frames, ${w}x$h at $fps fps (${if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) "HEVC" else "H.264"}), %.1f s".format(files.size.toFloat() / fps))
        } catch (e: Exception) {
            runCatching { codec.stop() }; runCatching { codec.release() }
            runCatching { muxer?.release() }
            pending.abort()
            throw e
        }
    }

    private fun frameBitmap(f: File, w: Int, h: Int, rotationDeg: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        val longSide = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longSide / (sample * 2) >= max(w, h)) sample *= 2
        val src = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        var b = src
        if (rotationDeg % 360 != 0) {
            val m = Matrix().apply { postRotate(rotationDeg.toFloat()) }
            b = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (b !== src) src.recycle()
        }
        // centre crop to the output aspect, then scale
        val target = w.toFloat() / h
        val cw: Int
        val ch: Int
        if (b.width.toFloat() / b.height > target) { ch = b.height; cw = (ch * target).toInt() } else { cw = b.width; ch = (cw / target).toInt() }
        val crop = Bitmap.createBitmap(b, (b.width - cw) / 2, (b.height - ch) / 2, cw, ch)
        if (crop !== b) b.recycle()
        val scaled = Bitmap.createScaledBitmap(crop, w, h, true)
        if (scaled !== crop) crop.recycle()
        return scaled
    }

    private fun fillYuv(img: android.media.Image, px: IntArray, w: Int, h: Int, gain: Float) {
        val py = img.planes[0]; val pu = img.planes[1]; val pv = img.planes[2]
        val yb = py.buffer; val ub = pu.buffer; val vb = pv.buffer
        val yRow = py.rowStride; val yPix = py.pixelStride
        val uRow = pu.rowStride; val uPix = pu.pixelStride
        val vRow = pv.rowStride; val vPix = pv.pixelStride
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = px[y * w + x]
                val r = min(255, ((c shr 16 and 255) * gain).toInt())
                val g = min(255, ((c shr 8 and 255) * gain).toInt())
                val b = min(255, ((c and 255) * gain).toInt())
                yb.put(y * yRow + x * yPix, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
                if ((y and 1) == 0 && (x and 1) == 0) {
                    ub.put((y / 2) * uRow + (x / 2) * uPix, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                    vb.put((y / 2) * vRow + (x / 2) * vPix, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
                }
            }
        }
    }
}
