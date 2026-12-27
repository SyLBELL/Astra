package com.astra.app.astro

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

data class ImageStar(val x: Double, val y: Double)
data class CatalogStar(val name: String, val ra: Double, val dec: Double, val magnitude: Double)
data class PlateSolution(val ra: Double, val dec: Double, val rotation: Double, val pixelsPerRadian: Double, val matches: Int, val rmsPx: Double)

/** Offline triangle matching followed by independent star verification. Coordinates are J2000 degrees. */
class PlateSolver(stars: InputStream, triangles: InputStream) {
    private val catalog = stars.bufferedReader().useLines { lines -> lines.map { line ->
        val p = line.split('\t')
        CatalogStar(p[0], p[1].toDouble(), p[2].toDouble(), p[3].toDouble())
    }.toList() }
    private data class Triangle(val a: Int, val b: Int, val c: Int, val middle: Int, val short: Int)
    private val index: Map<Int, List<Triangle>> = run {
        val b = ByteBuffer.wrap(triangles.use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
        val out = HashMap<Int, MutableList<Triangle>>()
        while (b.remaining() >= 10) {
            fun u() = b.short.toInt() and 65535
            val t = Triangle(u(), u(), u(), u(), u())
            out.getOrPut((t.middle / 20) * 100 + t.short / 20) { ArrayList() }.add(t)
        }
        out
    }
    private data class V(val x: Double, val y: Double, val z: Double) {
        fun dot(v: V) = x*v.x + y*v.y + z*v.z
        operator fun plus(v: V) = V(x+v.x,y+v.y,z+v.z)
        operator fun times(s: Double) = V(x*s,y*s,z*s)
        fun unit() = this * (1 / sqrt(dot(this)))
    }
    private fun vector(ra: Double, dec: Double): V {
        val r = Math.toRadians(ra); val d = Math.toRadians(dec)
        return V(cos(d)*cos(r), cos(d)*sin(r), sin(d))
    }
    private val vectors = catalog.map { vector(it.ra, it.dec) }
    private class Tangent(val center: V, val east: V, val north: V) {
        fun project(v: V): ImageStar? {
            val z = v.dot(center)
            return if (z > 0.2) ImageStar(v.dot(east)/z, v.dot(north)/z) else null
        }
        fun inverse(p: ImageStar) = (center + east*p.x + north*p.y).unit()
    }
    private fun tangent(v: V): Tangent {
        val ra = atan2(v.y, v.x); val dec = asin(v.z.coerceIn(-1.0, 1.0))
        return Tangent(v, V(-sin(ra), cos(ra), 0.0), V(-sin(dec)*cos(ra), -sin(dec)*sin(ra), cos(dec)))
    }
    private fun distance(a: ImageStar, b: ImageStar) = hypot(a.x-b.x, a.y-b.y)
    private fun ordered(a: ImageStar, b: ImageStar, c: ImageStar): Triple<List<ImageStar>, Int, Int>? {
        val points = listOf(a,b,c)
        val sides = listOf(distance(b,c), distance(a,c), distance(a,b))
        val order = sides.indices.sortedByDescending { sides[it] }
        val l = sides[order[0]]
        if (l < 8 || (sides[order[0]]-sides[order[1]])/l < .015 || (sides[order[1]]-sides[order[2]])/l < .015) return null
        return Triple(order.map { points[it] }, (sides[order[1]]/l*1000).roundToInt(), (sides[order[2]]/l*1000).roundToInt())
    }
    private data class Transform(val a: Double, val b: Double, val tx: Double, val ty: Double, val parity: Double) {
        fun forward(p: ImageStar) = ImageStar(a*p.x - b*p.y*parity + tx, b*p.x + a*p.y*parity + ty)
        fun inverse(p: ImageStar): ImageStar {
            val x = p.x-tx; val y = p.y-ty; val d = a*a+b*b
            return ImageStar((a*x+b*y)/d, (-b*x+a*y)/d*parity)
        }
    }
    private fun fit(src: List<ImageStar>, dst: List<ImageStar>, parity: Double): Transform? {
        if (src.size < 2) return null
        val sx = src.map { it.x }.average(); val sy = src.map { it.y*parity }.average()
        val dx = dst.map { it.x }.average(); val dy = dst.map { it.y }.average()
        var aa=0.0; var bb=0.0; var den=0.0
        for (i in src.indices) {
            val x=src[i].x-sx; val y=src[i].y*parity-sy
            val u=dst[i].x-dx; val v=dst[i].y-dy
            aa += x*u+y*v; bb += x*v-y*u; den += x*x+y*y
        }
        if (den < 1e-12) return null
        val a=aa/den; val b=bb/den
        if (a*a+b*b < 1e-8) return null
        return Transform(a,b,dx-a*sx+b*sy,dy-b*sx-a*sy,parity)
    }
    private data class Match(val sky: Int, val image: ImageStar, val error: Double)
    private fun match(tan: Tangent, transform: Transform, image: List<ImageStar>, radius: Double): List<Match> {
        val candidates = ArrayList<Match>()
        for (i in vectors.indices) {
            val p = tan.project(vectors[i]) ?: continue
            val q = transform.forward(p)
            val nearest = image.minByOrNull { distance(it,q) } ?: continue
            val error = distance(nearest,q)
            if (error <= radius) candidates.add(Match(i,nearest,error))
        }
        val used = HashSet<ImageStar>()
        return candidates.sortedBy { it.error }.filter { used.add(it.image) }
    }
    fun solve(points: List<ImageStar>, width: Int, height: Int): PlateSolution? {
        if (points.size < 5 || width <= 0 || height <= 0) return null
        val image = points.take(30)
        val anchors = image.take(12)
        val radius = max(3.0, width * .009)
        // Bound work on ambiguous fields so the UI can recover on mobile hardware.
        val deadline = System.nanoTime() + 8_000_000_000L
        var best: PlateSolution? = null
        for (i in 0 until anchors.size-2) for (j in i+1 until anchors.size-1) for (k in j+1 until anchors.size) {
            if (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted)
                return best?.takeIf { it.matches >= 7 && it.rmsPx < radius * .8 }
            val tri = ordered(anchors[i], anchors[j], anchors[k]) ?: continue
            val mr=tri.second; val sr=tri.third
            for (mb in (mr-30).coerceAtLeast(0)/20..(mr+30).coerceAtMost(1000)/20)
                for (sb in (sr-30).coerceAtLeast(0)/20..(sr+30).coerceAtMost(1000)/20) {
                    for (t in index[mb*100+sb].orEmpty()) {
                        if (abs(t.middle-mr)>30 || abs(t.short-sr)>30) continue
                        val tan = tangent(vectors[t.a])
                        val src = listOf(tan.project(vectors[t.a])!!, tan.project(vectors[t.b])!!, tan.project(vectors[t.c])!!)
                        for (parity in listOf(1.0,-1.0)) {
                            var tr = fit(src.take(2), tri.first.take(2), parity) ?: continue
                            if (distance(tr.forward(src[2]), tri.first[2]) > radius*2) continue
                            var matches = match(tan,tr,image,radius*2)
                            if (matches.size < 5) continue
                            tr = fit(matches.mapNotNull { tan.project(vectors[it.sky]) }, matches.map { it.image }, parity) ?: continue
                            matches = match(tan,tr,image,radius)
                            if (matches.size < 5) continue
                            val rms = sqrt(matches.map { it.error*it.error }.average())
                            val center = tan.inverse(tr.inverse(ImageStar(width/2.0,height/2.0)))
                            val result = PlateSolution((Math.toDegrees(atan2(center.y,center.x))+360)%360,
                                Math.toDegrees(asin(center.z.coerceIn(-1.0,1.0))), Math.toDegrees(atan2(tr.b,tr.a)),
                                hypot(tr.a,tr.b), matches.size,rms)
                            if (best == null || result.matches > best.matches || (result.matches == best.matches && rms < best.rmsPx)) best=result
                            if (matches.size >= 10 && rms < radius/2) return result
                        }
                    }
                }
        }
        return best?.takeIf { it.matches >= 7 && it.rmsPx < radius * .8 }
    }
}
