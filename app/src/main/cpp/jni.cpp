#include <jni.h>
#include <cstdio>
#include <string>
#include <vector>
#include "astro.h"
#include "common.h"
#include "core.h"
#include "dng.h"
#include "stack.h"
#include "trail.h"

using namespace astra;

namespace {
std::string str(JNIEnv* e, jstring s) {
    if (!s) return "";
    const char* c = e->GetStringUTFChars(s, nullptr);
    std::string r = c ? c : "";
    if (c) e->ReleaseStringUTFChars(s, c);
    return r;
}
std::vector<std::string> strs(JNIEnv* e, jobjectArray a) {
    std::vector<std::string> v;
    if (!a) return v;
    jsize n = e->GetArrayLength(a);
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)e->GetObjectArrayElement(a, i);
        v.push_back(str(e, s));
        e->DeleteLocalRef(s);
    }
    return v;
}
Geom geomOf(JNIEnv* e, jintArray a) {
    Geom g;
    jint b[8] = {0, 0, 1, 2, 0, 1, 64, 1023};
    if (a && e->GetArrayLength(a) >= 8) e->GetIntArrayRegion(a, 0, 8, b);
    g.W = b[0]; g.H = b[1];
    for (int i = 0; i < 4; i++) g.pat[i] = b[2 + i];
    g.black = (float)b[6]; g.white = (float)b[7];
    return g;
}
jdoubleArray darr(JNIEnv* e, const std::vector<double>& v) {
    jdoubleArray r = e->NewDoubleArray((jsize)v.size());
    if (!v.empty()) e->SetDoubleArrayRegion(r, 0, (jsize)v.size(), v.data());
    return r;
}
}  // namespace

extern "C" {

#define JN(ret, name) JNIEXPORT ret JNICALL Java_com_astra_app_nat_Native_##name

JN(jdoubleArray, astroBodyAltAz)(JNIEnv* e, jobject, jint body, jdouble jd, jdouble lat, jdouble lon, jdouble ra, jdouble dec) {
    double alt = 0, az = 0;
    astro::bodyAltAz(body, jd, lat, lon, ra, dec, alt, az);
    return darr(e, {alt, az});
}

JN(jdoubleArray, astroCrossings)(JNIEnv* e, jobject, jint body, jdouble ra, jdouble dec, jdouble lat, jdouble lon, jdouble jd0, jdouble jd1, jdouble altDeg) {
    return darr(e, astro::crossings(body, ra, dec, lat, lon, jd0, jd1, altDeg));
}

JN(jdoubleArray, astroMoonInfo)(JNIEnv* e, jobject, jdouble jd) {
    double il, pa, ag, el;
    astro::moonInfo(jd, il, pa, ag, el);
    return darr(e, {il, pa, ag, el});
}

/** [ok, W, H, pat0..3, black, white, sampleBigEndian, headerParsed] */
JN(jintArray, probeDng)(JNIEnv* e, jobject, jstring path, jintArray fb) {
    DngReader rd;
    bool ok = rd.open(str(e, path), geomOf(e, fb));
    const DngInfo& i = rd.info();
    jint v[11] = {ok ? 1 : 0, i.g.W, i.g.H, i.g.pat[0], i.g.pat[1], i.g.pat[2], i.g.pat[3], (jint)i.g.black, (jint)i.g.white, i.sampleBE ? 1 : 0, i.headerParsed ? 1 : 0};
    jintArray r = e->NewIntArray(11);
    e->SetIntArrayRegion(r, 0, 11, v);
    return r;
}

JN(jint, buildMaster)(JNIEnv* e, jobject, jobjectArray paths, jint kind, jstring bias, jstring out, jintArray geom, jint threads) {
    return astra::buildMaster(strs(e, paths), kind, str(e, bias), str(e, out), geomOf(e, geom), threads);
}

/** ints: method, iterations, align, rejectBad, hotPixel, bgExtract, colorCal, denoise, threads, maxStars
 *  floats: kappa, rejectFrac, minPeak, tiffGain */
JN(jstring, stackRun)(JNIEnv* e, jobject, jobjectArray paths, jintArray geom, jintArray ints, jfloatArray floats,
                      jstring dark, jstring flat, jstring bias, jstring regCache, jstring outTiff, jstring outPreview) {
    jint iv[10] = {0, 1, 1, 1, 1, 0, 0, 0, 2, 150};
    jfloat fv[4] = {3.f, 0.4f, 0.01f, 1.f};
    if (ints && e->GetArrayLength(ints) >= 10) e->GetIntArrayRegion(ints, 0, 10, iv);
    if (floats && e->GetArrayLength(floats) >= 4) e->GetFloatArrayRegion(floats, 0, 4, fv);
    StackParams sp;
    sp.method = iv[0]; sp.iterations = iv[1]; sp.align = iv[2] != 0; sp.rejectBad = iv[3] != 0; sp.hotPixel = iv[4] != 0;
    sp.bgExtract = iv[5] != 0; sp.colorCal = iv[6] != 0; sp.denoise = iv[7]; sp.threads = iv[8]; sp.maxStars = iv[9];
    sp.kappa = fv[0]; sp.rejectFrac = fv[1]; sp.minPeak = fv[2]; sp.tiffGain = fv[3];
    StackPaths P;
    P.lights = strs(e, paths); P.dark = str(e, dark); P.flat = str(e, flat); P.bias = str(e, bias);
    P.regCache = str(e, regCache); P.outTiff = str(e, outTiff); P.outPreview = str(e, outPreview);
    std::string r = runStack(P, geomOf(e, geom), sp);
    return e->NewStringUTF(r.c_str());
}

/** ints: mode, hotPixel, stabilize, threads   floats: decay, horizon */
JN(jstring, trailStack)(JNIEnv* e, jobject, jobjectArray paths, jintArray geom, jintArray ints, jfloatArray floats,
                        jstring dark, jstring outMax, jstring outMean) {
    jint iv[4] = {0, 1, 0, 2};
    jfloat fv[2] = {0.97f, 0.7f};
    if (ints && e->GetArrayLength(ints) >= 4) e->GetIntArrayRegion(ints, 0, 4, iv);
    if (floats && e->GetArrayLength(floats) >= 2) e->GetFloatArrayRegion(floats, 0, 2, fv);
    TrailParams tp;
    tp.mode = iv[0]; tp.hotPixel = iv[1] != 0; tp.stabilize = iv[2] != 0; tp.threads = iv[3]; tp.decay = fv[0]; tp.horizon = fv[1];
    std::string r = runTrail(strs(e, paths), str(e, dark), str(e, outMax), str(e, outMean), geomOf(e, geom), tp);
    return e->NewStringUTF(r.c_str());
}

/** ints: circular, dir, fgMask, fgBelow, bgExtract
 *  floats: poleX, poleY, arcDeg, extendDeg, x1, y1, x2, y2, feather, saturation, boost */
JN(jstring, trailFinish)(JNIEnv* e, jobject, jstring maxPath, jstring meanPath, jintArray ints, jfloatArray floats,
                         jstring outTiff, jstring outPreview) {
    jint iv[5] = {0, 1, 0, 1, 0};
    jfloat fv[11] = {0, 0, 5, 90, 0, 0, 0, 0, 20, 1.2f, 1.f};
    if (ints && e->GetArrayLength(ints) >= 5) e->GetIntArrayRegion(ints, 0, 5, iv);
    if (floats && e->GetArrayLength(floats) >= 11) e->GetFloatArrayRegion(floats, 0, 11, fv);
    FinishParams fp;
    fp.circular = iv[0] != 0; fp.dir = iv[1]; fp.fgMask = iv[2] != 0; fp.fgBelow = iv[3] != 0; fp.bgExtract = iv[4] != 0;
    fp.poleX = fv[0]; fp.poleY = fv[1]; fp.arcDeg = fv[2]; fp.extendDeg = fv[3];
    fp.x1 = fv[4]; fp.y1 = fv[5]; fp.x2 = fv[6]; fp.y2 = fv[7]; fp.feather = fv[8]; fp.saturation = fv[9]; fp.boost = fv[10];
    std::string r = finishTrail(str(e, maxPath), str(e, meanPath), fp, str(e, outTiff), str(e, outPreview));
    return e->NewStringUTF(r.c_str());
}

/** Reads a preview written by the native engine: [w, h, argb pixels...] or an empty array on failure. */
JN(jintArray, readPreview)(JNIEnv* e, jobject, jstring path) {
    std::string p = str(e, path);
    FILE* f = fopen(p.c_str(), "rb");
    if (!f) return e->NewIntArray(0);
    char m[4]; int32_t wh[2];
    if (fread(m, 1, 4, f) != 4 || fread(wh, 4, 2, f) != 2 || wh[0] <= 0 || wh[1] <= 0) { fclose(f); return e->NewIntArray(0); }
    size_t n = (size_t)wh[0] * wh[1];
    std::vector<uint8_t> rgb(n * 3);
    if (fread(rgb.data(), 1, rgb.size(), f) != rgb.size()) { fclose(f); return e->NewIntArray(0); }
    fclose(f);
    std::vector<jint> out(n + 2);
    out[0] = wh[0]; out[1] = wh[1];
    for (size_t i = 0; i < n; i++)
        out[i + 2] = (jint)(0xFF000000u | ((uint32_t)rgb[3 * i] << 16) | ((uint32_t)rgb[3 * i + 1] << 8) | rgb[3 * i + 2]);
    jintArray r = e->NewIntArray((jsize)out.size());
    e->SetIntArrayRegion(r, 0, (jsize)out.size(), out.data());
    return r;
}

JN(jint, progress)(JNIEnv*, jobject) { return Prog::value.load(); }
JN(jstring, stage)(JNIEnv* e, jobject) { return e->NewStringUTF(Prog::stage().c_str()); }
JN(void, cancel)(JNIEnv*, jobject, jboolean f) { Prog::canceled = f != 0; }
JN(void, pause)(JNIEnv*, jobject, jboolean f) { Prog::paused = f != 0; }
JN(void, reset)(JNIEnv*, jobject) { Prog::reset(); }

}  // extern "C"
