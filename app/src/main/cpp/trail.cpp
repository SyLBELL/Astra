#include "trail.h"
#include <cstdio>
#include <stdexcept>
#include "core.h"

namespace astra {
namespace {

struct Grad { int w = 0, h = 0; std::vector<float> g; };

Grad gradientOf(const Image3& im) {
    std::vector<float> L; lumaOf(im, L);
    Grad r; r.w = im.w; r.h = im.h; r.g.assign((size_t)im.w * im.h, 0.f);
    for (int y = 1; y < im.h - 1; y++) for (int x = 1; x < im.w - 1; x++)
        r.g[(size_t)y * im.w + x] = std::fabs(L[(size_t)y * im.w + x + 1] - L[(size_t)y * im.w + x - 1]) + std::fabs(L[(size_t)(y + 1) * im.w + x] - L[(size_t)(y - 1) * im.w + x]);
    return r;
}
Grad down(const Grad& a, int f) {
    Grad r; r.w = a.w / f; r.h = a.h / f; r.g.assign((size_t)r.w * r.h, 0.f);
    for (int y = 0; y < r.h; y++) for (int x = 0; x < r.w; x++) {
        float s = 0; for (int j = 0; j < f; j++) for (int i = 0; i < f; i++) s += a.g[(size_t)(y * f + j) * a.w + x * f + i];
        r.g[(size_t)y * r.w + x] = s / (f * f);
    }
    return r;
}
// mean squared difference between A shifted by (sx,sy) and B, ignoring a margin
double ssd(const Grad& A, const Grad& B, int sx, int sy, int m) {
    double s = 0; long n = 0;
    for (int y = m; y < B.h - m; y++) for (int x = m; x < B.w - m; x++) {
        double d = A.g[(size_t)(y + sy) * A.w + x + sx] - B.g[(size_t)y * B.w + x];
        s += d * d; n++;
    }
    return n ? s / n : 1e30;
}
double parabola(double a, double b, double c) { double d = a - 2 * b + c; return std::fabs(d) < 1e-18 ? 0.0 : 0.5 * (a - c) / d; }

/** Shift of frame A content relative to reference B (A(p+s) ~ B(p)), measured on gradient images. */
void measureShift(const Grad& A, const Grad& B, double& sx, double& sy) {
    Grad a4 = down(A, 4), b4 = down(B, 4);
    const int R = 12;
    double best = 1e30; int bx = 0, by = 0;
    for (int dy = -R; dy <= R; dy++) for (int dx = -R; dx <= R; dx++) {
        double v = ssd(a4, b4, dx, dy, R);
        if (v < best) { best = v; bx = dx; by = dy; }
    }
    int cx = bx * 4, cy = by * 4;
    const int r = 4, m = 4 * R + 6;
    best = 1e30; int fx = 0, fy = 0;
    for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++) {
        double v = ssd(A, B, cx + dx, cy + dy, m);
        if (v < best) { best = v; fx = cx + dx; fy = cy + dy; }
    }
    double l = ssd(A, B, fx - 1, fy, m), c = best, rr = ssd(A, B, fx + 1, fy, m);
    double u = ssd(A, B, fx, fy - 1, m), d = ssd(A, B, fx, fy + 1, m);
    sx = fx + std::max(-0.5, std::min(0.5, parabola(l, c, rr)));
    sy = fy + std::max(-0.5, std::min(0.5, parabola(u, c, d)));
}

struct TAcc {
    Image3 mx, sum;
    std::vector<float> lum, cnt;
    bool ready = false;
    void init(int w, int h, int mode) {
        mx = Image3(w, h); sum = Image3(w, h); cnt.assign((size_t)w * h, 0.f);
        if (mode == 1) lum.assign((size_t)w * h, -1.f);
        ready = true;
    }
};

/** Smooth lower envelope of the image (sky glow): block minimum, blur, bilinear upsample. */
void skyFloor(const Image3& im, Image3& fl) {
    const int B = 16;
    int bw = (im.w + B - 1) / B, bh = (im.h + B - 1) / B;
    Image3 mn(bw, bh);
    for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) for (int c = 0; c < 3; c++) {
        float m = 1e30f;
        for (int y = by * B; y < std::min(im.h, (by + 1) * B); y++) for (int x = bx * B; x < std::min(im.w, (bx + 1) * B); x++) m = std::min(m, im.px(x, y)[c]);
        mn.px(bx, by)[c] = m;
    }
    Image3 bl = mn;  // 5x5 box blur on the block grid, twice
    for (int pass = 0; pass < 2; pass++) {
        Image3 t = bl;
        for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) for (int c = 0; c < 3; c++) {
            float s = 0; int n = 0;
            for (int j = -2; j <= 2; j++) for (int i = -2; i <= 2; i++) {
                int x = bx + i, y = by + j;
                if (x < 0 || y < 0 || x >= bw || y >= bh) continue;
                s += t.px(x, y)[c]; n++;
            }
            bl.px(bx, by)[c] = s / n;
        }
    }
    fl = Image3(im.w, im.h);
    for (int y = 0; y < im.h; y++) for (int x = 0; x < im.w; x++) {
        float u = (x + 0.5f) / B - 0.5f, v = (y + 0.5f) / B - 0.5f;
        int x0 = (int)std::floor(u), y0 = (int)std::floor(v);
        float fx = u - x0, fy = v - y0;
        auto at = [&](int xx, int yy, int c) { return bl.px(std::min(std::max(xx, 0), bw - 1), std::min(std::max(yy, 0), bh - 1))[c]; };
        for (int c = 0; c < 3; c++) {
            float a = at(x0, y0, c) + (at(x0 + 1, y0, c) - at(x0, y0, c)) * fx;
            float b = at(x0, y0 + 1, c) + (at(x0 + 1, y0 + 1, c) - at(x0, y0 + 1, c)) * fx;
            fl.px(x, y)[c] = a + (b - a) * fy;
        }
    }
}

float smoothstep(float a, float b, float x) { float t = (float)clampd((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); }

void rotateImg(const Image3& src, Image3& dst, double px, double py, double deg) {
    double r = deg * M_PI / 180.0, c = std::cos(r), s = std::sin(r);
    dst = Image3(src.w, src.h);
    for (int y = 0; y < src.h; y++) for (int x = 0; x < src.w; x++) {
        double dx = x - px, dy = y - py;
        double u = px + c * dx + s * dy, v = py - s * dx + c * dy;
        if (u < 0 || v < 0 || u > src.w - 1 || v > src.h - 1) continue;
        int x0 = (int)u, y0 = (int)v, x1 = std::min(x0 + 1, src.w - 1), y1 = std::min(y0 + 1, src.h - 1);
        float fx = (float)(u - x0), fy = (float)(v - y0);
        const float* a = src.px(x0, y0); const float* b = src.px(x1, y0); const float* cc = src.px(x0, y1); const float* d = src.px(x1, y1);
        float* o = dst.px(x, y);
        for (int k = 0; k < 3; k++) { float t = a[k] + (b[k] - a[k]) * fx, bt = cc[k] + (d[k] - cc[k]) * fx; o[k] = t + (bt - t) * fy; }
    }
}

}  // namespace

std::string runTrail(const std::vector<std::string>& frames, const std::string& darkMaster, const std::string& outMax,
                     const std::string& outMean, const Geom& fb, const TrailParams& P) {
    Prog::reset();
    try {
        const int N = (int)frames.size();
        if (N < 1) return "ERROR: no frames";
        DngReader first;
        if (!first.open(frames[0], fb)) return "ERROR: " + first.info().err;
        const Geom g = first.info().g;
        const int sw = g.W / 2, sh = g.H / 2, T = std::max(1, P.threads);
        Calib cal;
        if (!darkMaster.empty()) loadMaster(darkMaster, g.W, g.H, cal.sub);
        if (P.hotPixel) {
            Prog::setStage("Finding hot pixels");
            if (!cal.sub.empty()) detectHotFromMaster(cal.sub, g.W, g.H, g.white - g.black, cal.hot);
            else detectHotFromFrames(frames, fb, 5, cal.hot);
        }
        std::vector<Xf> xf(N);
        std::string note;
        if (P.stabilize) {
            Prog::setStage("Measuring camera drift");
            int y0 = std::min(sh - 40, std::max(0, (int)(P.horizon * sh)));
            Grad ref;
            {
                DngReader rd; rd.open(frames[0], fb);
                Image3 patch(sw, sh - y0);
                if (!superRows(rd, cal, y0, sh, patch.d.data())) return "ERROR: cannot read foreground rows";
                ref = gradientOf(patch);
            }
            std::atomic<int> done(0);
            double maxShift = 0;
            std::mutex mm;
            parallelFor(N, T, [&](int i, int) {
                DngReader rd;
                if (!rd.open(frames[i], fb)) throw std::runtime_error("cannot open frame");
                Image3 patch(sw, sh - y0);
                if (!superRows(rd, cal, y0, sh, patch.d.data())) throw std::runtime_error("cannot read rows");
                double sx = 0, sy = 0;
                if (i > 0) measureShift(gradientOf(patch), ref, sx, sy);
                xf[i].tx = -sx; xf[i].ty = -sy; xf[i].ok = true;
                { std::lock_guard<std::mutex> l(mm); maxShift = std::max(maxShift, std::hypot(sx, sy)); }
                Prog::set(0.2 * ++done / N);
            });
            char b[64]; snprintf(b, sizeof b, "max drift %.2f px ", maxShift); note += b;
        } else for (auto& x : xf) x.ok = true;
        if (!Prog::ok()) return "ERROR: canceled";

        Prog::setStage("Stacking trails");
        std::vector<TAcc> accs(T);
        std::vector<Image3> src(T), warped(T);
        std::atomic<int> done(0);
        parallelFor(N, T, [&](int i, int tid) {
            DngReader rd;
            if (!rd.open(frames[i], fb)) throw std::runtime_error("cannot open frame");
            if (!superFrame(rd, cal, src[tid])) throw std::runtime_error("cannot decode frame");
            if (warped[tid].w != sw) warped[tid] = Image3(sw, sh);
            warpInto(src[tid], 0, xf[i], sw, 0, sh, warped[tid].d.data());
            TAcc& a = accs[tid];
            if (!a.ready) a.init(sw, sh, P.mode);
            const float w = P.mode == 2 ? (float)std::pow((double)P.decay, (double)(N - 1 - i)) : 1.f;
            const float* v = warped[tid].d.data();
            for (size_t k = 0; k < (size_t)sw * sh; k++, v += 3) {
                if (v[0] != v[0]) continue;
                a.cnt[k] += 1.f;
                for (int c = 0; c < 3; c++) a.sum.d[3 * k + c] += v[c];
                if (P.mode == 1) {
                    float l = (v[0] + v[1] + v[2]) * (1.f / 3.f);
                    if (l > a.lum[k]) { a.lum[k] = l; for (int c = 0; c < 3; c++) a.mx.d[3 * k + c] = v[c]; }
                } else for (int c = 0; c < 3; c++) a.mx.d[3 * k + c] = std::max(a.mx.d[3 * k + c], w * v[c]);
            }
            Prog::set(0.2 + 0.7 * ++done / N);
        });
        if (!Prog::ok()) return "ERROR: canceled";
        Image3 mx(sw, sh), mean(sw, sh);
        std::vector<float> lum, cnt((size_t)sw * sh, 0.f);
        if (P.mode == 1) lum.assign((size_t)sw * sh, -1.f);
        for (auto& a : accs) {
            if (!a.ready) continue;
            for (size_t k = 0; k < (size_t)sw * sh; k++) {
                cnt[k] += a.cnt[k];
                for (int c = 0; c < 3; c++) mean.d[3 * k + c] += a.sum.d[3 * k + c];
                if (P.mode == 1) { if (a.lum[k] > lum[k]) { lum[k] = a.lum[k]; for (int c = 0; c < 3; c++) mx.d[3 * k + c] = a.mx.d[3 * k + c]; } }
                else for (int c = 0; c < 3; c++) mx.d[3 * k + c] = std::max(mx.d[3 * k + c], a.mx.d[3 * k + c]);
            }
        }
        for (size_t k = 0; k < (size_t)sw * sh; k++) if (cnt[k] > 0) for (int c = 0; c < 3; c++) mean.d[3 * k + c] /= cnt[k];
        Prog::setStage("Writing intermediate images");
        if (!saveF3(outMax, mx) || !saveF3(outMean, mean)) return "ERROR: cannot write intermediate files";
        Prog::set(1.0);
        char b[256];
        snprintf(b, sizeof b, "{\"width\":%d,\"height\":%d,\"frames\":%d,\"mode\":%d,\"note\":\"%s\"}", sw, sh, N, P.mode, note.c_str());
        return b;
    } catch (const std::exception& e) {
        return std::string("ERROR: ") + e.what();
    }
}

std::string finishTrail(const std::string& maxPath, const std::string& meanPath, const FinishParams& P,
                        const std::string& outTiff, const std::string& outPreview) {
    try {
        Image3 R, M;
        if (!loadF3(maxPath, R)) return "ERROR: cannot read trail image";
        bool haveMean = loadF3(meanPath, M) && M.w == R.w && M.h == R.h;
        std::string note;
        if (P.circular && P.arcDeg > 0.01f) {
            int steps = (int)std::ceil(std::log2(std::max(1.0f, P.extendDeg / P.arcDeg)));
            steps = std::max(0, std::min(steps, 7));
            // rotate only the stars: the sky glow is kept out of the rotation so it does not leave seams
            Image3 fl; skyFloor(R, fl);
            for (size_t i = 0; i < R.d.size(); i++) R.d[i] = std::max(R.d[i] - fl.d[i], 0.f);
            for (int k = 0; k < steps; k++) {
                Image3 rot;
                rotateImg(R, rot, P.poleX, P.poleY, P.dir * P.arcDeg * std::pow(2.0, k));
                for (size_t i = 0; i < R.d.size(); i++) R.d[i] = std::max(R.d[i], rot.d[i]);
            }
            for (size_t i = 0; i < R.d.size(); i++) R.d[i] += fl.d[i];
            char b[96]; snprintf(b, sizeof b, "circular extension %d doublings (%.0f deg) ", steps, P.arcDeg * std::pow(2.0, steps)); note += b;
        }
        std::string n1;
        if (P.bgExtract) { bgExtract(R, 3, n1); note += n1 + " "; }
        if (P.fgMask && haveMean) {
            double x1 = P.x1, y1 = P.y1, x2 = P.x2, y2 = P.y2;
            if (x2 < x1) { std::swap(x1, x2); std::swap(y1, y2); }
            double dxl = x2 - x1, dyl = y2 - y1, len = std::max(1e-6, std::hypot(dxl, dyl));
            for (int y = 0; y < R.h; y++) for (int x = 0; x < R.w; x++) {
                double d = (dxl * (y - y1) - dyl * (x - x1)) / len;
                if (!P.fgBelow) d = -d;
                float m = smoothstep(-P.feather * 0.5f, P.feather * 0.5f, (float)d);
                float* r = R.px(x, y); const float* mm = M.px(x, y);
                for (int c = 0; c < 3; c++) r[c] = m * mm[c] + (1.f - m) * r[c];
            }
            note += "foreground blended ";
        }
        stretchInPlace(R);
        for (int y = 0; y < R.h; y++) for (int x = 0; x < R.w; x++) {
            float* p = R.px(x, y);
            float l = (p[0] + p[1] + p[2]) * (1.f / 3.f);
            for (int c = 0; c < 3; c++) {
                float v = l + P.saturation * (p[c] - l);
                if (P.boost != 1.f) v = std::pow(std::max(v, 0.f), 1.f / P.boost);
                p[c] = (float)clampd(v, 0, 1);
            }
        }
        if (!outTiff.empty() && !writeTiff16(outTiff, R, 1.f)) return "ERROR: cannot write TIFF";
        if (!outPreview.empty() && !writePreview8(outPreview, R, false)) return "ERROR: cannot write preview";
        char b[256]; snprintf(b, sizeof b, "{\"width\":%d,\"height\":%d,\"note\":\"%s\"}", R.w, R.h, note.c_str());
        return b;
    } catch (const std::exception& e) {
        return std::string("ERROR: ") + e.what();
    }
}

}  // namespace astra
