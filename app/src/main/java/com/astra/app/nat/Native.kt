package com.astra.app.nat

/** JNI bridge to libastra_native (astronomy, DNG decoding, stacking, startrails). */
object Native {
    init { System.loadLibrary("astra_native") }

    // body: 0 = Sun, 1 = Moon, 2 = fixed point (ra, dec in degrees)
    external fun astroBodyAltAz(body: Int, jd: Double, lat: Double, lon: Double, ra: Double, dec: Double): DoubleArray
    /** pairs of (jd, direction) where direction is +1 rising, -1 falling */
    external fun astroCrossings(body: Int, ra: Double, dec: Double, lat: Double, lon: Double, jd0: Double, jd1: Double, altDeg: Double): DoubleArray
    /** [illumination 0..1, phase angle, age in days, elongation] */
    external fun astroMoonInfo(jd: Double): DoubleArray

    /** [ok, W, H, cfa0..3, black, white, sampleBigEndian, headerParsed]; geom = [W, H, cfa0..3, black, white] fallback */
    external fun probeDng(path: String, geom: IntArray): IntArray
    external fun buildMaster(paths: Array<String>, kind: Int, biasMaster: String, outPath: String, geom: IntArray, threads: Int): Int

    /** ints: method, iterations, align, rejectBad, hotPixel, bgExtract, colorCal, denoise, threads, maxStars; floats: kappa, rejectFrac, minPeak, tiffGain */
    external fun stackRun(paths: Array<String>, geom: IntArray, ints: IntArray, floats: FloatArray, dark: String, flat: String, bias: String,
                          regCache: String, outTiff: String, outPreview: String): String
    /** ints: mode, hotPixel, stabilize, threads; floats: decay, horizon */
    external fun trailStack(paths: Array<String>, geom: IntArray, ints: IntArray, floats: FloatArray, dark: String, outMax: String, outMean: String): String
    /** ints: circular, dir, fgMask, fgBelow, bgExtract; floats: poleX, poleY, arcDeg, extendDeg, x1, y1, x2, y2, feather, saturation, boost */
    external fun trailFinish(maxPath: String, meanPath: String, ints: IntArray, floats: FloatArray, outTiff: String, outPreview: String): String

    /** [width, height, ARGB pixels...] or an empty array */
    external fun readPreview(path: String): IntArray

    external fun progress(): Int
    external fun stage(): String
    external fun cancel(flag: Boolean)
    external fun pause(flag: Boolean)
    external fun reset()
}
