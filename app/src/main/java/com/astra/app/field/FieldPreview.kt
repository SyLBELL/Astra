package com.astra.app.field

import com.astra.app.astro.ImageStar
import com.astra.app.camera.Star
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.*

data class PreviewField(val stars: List<ImageStar>, val width: Int, val height: Int, val time: Long)
data class LiveImage(val width: Int, val height: Int, val pixels: IntArray, val frames: Int, val skipped: Int)

/** Low-resolution, display-referred preview only. Original RAW stacking remains independent. */
object FieldPreview {
    @Volatile var live = false
    @Volatile var solving = false
    private var last = 0L
    val field = MutableStateFlow<PreviewField?>(null)
    val image = MutableStateFlow<LiveImage?>(null)
    private var stack = PreviewStack()
    @Synchronized fun due(): Boolean {
        val now=System.currentTimeMillis()
        if ((!live && !solving) || now-last < 2000) return false
        last=now
        return true
    }
    @Synchronized fun submit(stars: List<Star>, w: Int, h: Int, pixels: IntArray, pw: Int, ph: Int) {
        val points=stars.filter { !it.saturated }.sortedByDescending { it.peak }.take(30).map { ImageStar(it.x.toDouble(),it.y.toDouble()) }
        field.value=PreviewField(points,w,h,System.currentTimeMillis())
        if (live) {
            val scaled=points.map { ImageStar(it.x*pw/w,it.y*ph/h) }
            image.value=stack.add(pixels,pw,ph,scaled)
        }
    }
    @Synchronized fun reset() { stack=PreviewStack(); image.value=null; last=0L }
    fun stop() { live=false; solving=false; reset(); field.value=null }
}

/** Translation-only registration with a consensus of at least three stars. */
class PreviewStack {
    private var reference=emptyList<ImageStar>()
    private var sum=FloatArray(0)
    private var weight=IntArray(0)
    private var width=0; private var height=0; private var count=0; private var skipped=0
    fun add(pixels: IntArray, w: Int, h: Int, stars: List<ImageStar>): LiveImage? {
        if (w <= 0 || h <= 0 || pixels.size != w*h) return null
        if (w != width || h != height) {
            width=w; height=h; sum=FloatArray(w*h); weight=IntArray(w*h); reference=emptyList(); count=0; skipped=0
        }
        if (stars.size < 3) { skipped++; return render() }
        if (count == 0) reference=stars
        var dx=0.0; var dy=0.0; var best=if (count == 0) 3 else 0
        if (count > 0) for (a in reference.take(12)) for (b in stars.take(12)) {
            val x=b.x-a.x; val y=b.y-a.y
            val votes=reference.count { r -> stars.any { hypot(it.x-r.x-x,it.y-r.y-y) < 2.0 } }
            if (votes > best) { best=votes; dx=x; dy=y }
        }
        if (best < 3) { skipped++; return render() }
        for (y in 0 until h) for (x in 0 until w) {
            val sx=(x+dx).roundToInt(); val sy=(y+dy).roundToInt()
            if (sx in 0 until w && sy in 0 until h) {
                val i=y*w+x; sum[i]+=pixels[sy*w+sx]; weight[i]++
            }
        }
        count++
        return render()
    }
    private fun render(): LiveImage? = if (count == 0) null else LiveImage(width,height,
        IntArray(sum.size) { i -> if (weight[i] == 0) 0 else (sum[i]/weight[i]).roundToInt().coerceIn(0,255) }, count,skipped)
}
