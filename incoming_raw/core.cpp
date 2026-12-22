#include "core.h"
#include <cstdio>
#include <cstring>
#include <array>
#include <fcntl.h>
#include <unistd.h>

namespace astra {

double median(std::vector<float>& v) {
    if (v.empty()) return 0;
    size_t m = v.size() / 2;
    std::nth_element(v.begin(), v.begin() + m, v.end());
    return v[m];
}

// ---------------------------------------------------------------- masters
bool loadMaster(const std::string& path, int W, int H, std::vector<float>& out) {
    FILE* f = fopen(path.c_str(), "rb");
    if (!f) return false;
    char magic[4]; int32_t hdr[3];
    bool ok = fread(magic, 1, 4, f) == 4 && memcmp(magic, "ASTM", 4) == 0 && fread(hdr, 4, 3, f) == 3 && hdr[0] == W && hdr[1] == H;
    if (ok) { out.resize((size_t)W * H); ok = fread(out.data(), 4, out.size(), f) == out.size(); }
    fclose(f);
    return ok;
}
bool saveMaster(const std::string& path, int W, int H, int kind, const std::vector<float>& d) {
    FILE* f = fopen(path.c_str(), "wb");
    if (!f) return false;
    int32_t hdr[3] = {W, H, kind};
    fwrite("ASTM", 1, 4, f); fwrite(hdr, 4, 3, f);
    bool ok = fwrite(d.data(), 4, d.size(), f) == d.size();
    fclose(f);
    return ok;
}

// ---------------------------------------------------------------- superpixel decode
bool superRows(const DngReader& rd, const Calib& c, int sy0, int sy1, float* out) {
    const Geom& g = rd.info().g;
    const int W = g.W, H = g.H, sw = W / 2;
    const int r0 = std::max(0, 2 * sy0 - 2), r1 = std::min(H, 2 * sy1 + 2);
    std::vector<uint16_t> raw((size_t)(r1 - r0) * W);
    if (!rd.readRows(r0, r1, raw.data())) return false;
    std::vector<float> pl((size_t)(r1 - r0) * W);
    const float inv = 1.f / (g.white - g.black);
    const bool hasSub = c.sub.size() == (size_t)W * H, hasFlat = c.flat.size() == (size_t)W * H;
    for (int y = r0; y < r1; y++) {
        size_t base = (size_t)(y - r0) * W, gi = (size_t)y * W;
        for (int x = 0; x < W; x++) {
            float v = (float)raw[base + x] - (hasSub ? c.sub[gi + x] : g.black);
            if (hasFlat) { float fl = c.flat[gi + x]; if (fl > 0.05f) v /= fl; }
            pl[base + x] = v * inv;
        }
    }
    if (c.hot.size() == (size_t)W * H) {
        for (int y = 2 * sy0; y < 2 * sy1 && y < H; y++) {
            for (int x = 0; x < W; x++) {
                if (!c.hot[(size_t)y * W + x]) continue;
                float s = 0; int n = 0;
                const int dx[4] = {-2, 2, 0, 0}, dy[4] = {0, 0, -2, 2};
                for (int k = 0; k < 4; k++) {
                    int xx = x + dx[k], yy = y + dy[k];
                    if (xx < 0 || xx >= W || yy < r0 || yy >= r1 || c.hot[(size_t)yy * W + xx]) continue;
                    s += pl[(size_t)(yy - r0) * W + xx]; n++;
                }
                if (n) pl[(size_t)(y - r0) * W + x] = s / n;
            }
        }
    }
    for (int sy = sy0; sy < sy1; sy++) {
        for (int sx = 0; sx < sw; sx++) {
            float acc[3] = {0, 0, 0}; int cnt[3] = {0, 0, 0};
            for (int k = 0; k < 4; k++) {
                int dx = k & 1, dy = k >> 1;
                float v = pl[(size_t)(2 * sy + dy - r0) * W + 2 * sx + dx];
                acc[g.pat[k]] += v; cnt[g.pat[k]]++;
            }
            float* o = out + ((size_t)(sy - sy0) * sw + sx) * 3;
            for (int ch = 0; ch < 3; ch++) o[ch] = cnt[ch] ? acc[ch] / cnt[ch] : 0.f;
        }
    }
    return true;
}

bool superFrame(const DngReader& rd, const Calib& c, Image3& out) {
    const Geom& g = rd.info().g;
    int sw = g.W / 2, sh = g.H / 2;
    if (out.w != sw || out.h != sh) out = Image3(sw, sh);
    const int chunk = 128;
    for (int y = 0; y < sh; y += chunk) {
        int y1 = std::min(sh, y + chunk);
        if (!superRows(rd, c, y, y1, &out.d[(size_t)y * sw * 3])) return false;
    }
    return true;
}

void lumaOf(const Image3& im, std::vector<float>& l) {
    l.resize((size_t)im.w * im.h);
    for (size_t i = 0; i < l.size(); i++) l[i] = (im.d[3 * i] + im.d[3 * i + 1] + im.d[3 * i + 2]) * (1.f / 3.f);
}

// ---------------------------------------------------------------- star detection
StarField detectStars(const float* luma, int w, int h, float satLevel, float minPeakAbove, int maxStars, float sigmaK, int radius) {
    StarField sf;
    const int step = 4;
    std::vector<float> sample;
    sample.reserve((size_t)(w / step + 1) * (h / step + 1));
    for (int y = 0; y < h; y += step) for (int x = 0; x < w; x += step) sample.push_back(luma[(size_t)y * w + x]);
    float bg = (float)median(sample);
    std::vector<float> diffs;
    diffs.reserve(sample.size());
    for (int y = 0; y < h; y += step) for (int x = 0; x + 1 < w; x += step)
        diffs.push_back(std::fabs(luma[(size_t)y * w + x] - luma[(size_t)y * w + x + 1]));
    float sigma = std::max(1.0485f * (float)median(diffs), 1e-6f);
    sf.bg = bg; sf.noise = sigma;
    const float thr = bg + std::max(sigmaK * sigma, minPeakAbove);
    const int margin = radius + 1;
    std::vector<int> cand;
    for (int y = margin; y < h - margin && cand.size() < 800; y++) {
        const float* row = luma + (size_t)y * w;
        for (int x = margin; x < w - margin; x++) {
            float v = row[x];
            if (v <= thr) continue;
            if (v <= row[x - 1] || v <= row[x - w - 1] || v <= row[x - w] || v <= row[x - w + 1]) continue;
            if (v < row[x + 1] || v < row[x + w - 1] || v < row[x + w] || v < row[x + w + 1]) continue;
            cand.push_back(y * w + x);
            if (cand.size() >= 800) break;
        }
    }
    std::sort(cand.begin(), cand.end(), [&](int a, int b) { return luma[a] > luma[b]; });
    const float minSep2 = (float)(radius * radius), r2 = (float)(radius * radius);
    for (int idx : cand) {
        if ((int)sf.stars.size() >= maxStars) break;
        int cx = idx % w, cy = idx / w;
        bool near = false;
        for (auto& s : sf.stars) { float dx = s.x - cx, dy = s.y - cy; if (dx * dx + dy * dy < minSep2) { near = true; break; } }
        if (near) continue;
        float pk = luma[idx] - bg;
        float nb = (luma[idx - 1] + luma[idx + 1] + luma[idx - w] + luma[idx + w]) * 0.25f - bg;
        if (nb < 0.12f * pk) continue;
        double f = 0, sx = 0, sy = 0;
        for (int dy = -radius; dy <= radius; dy++) for (int dx = -radius; dx <= radius; dx++) {
            if (dx * dx + dy * dy > r2) continue;
            float d = luma[(size_t)(cy + dy) * w + cx + dx] - bg - sigma;
            if (d > 0) { f += d; sx += d * dx; sy += d * dy; }
        }
        if (f <= 0) continue;
        float mx = (float)(sx / f), my = (float)(sy / f);
        double hr = 0, ixx = 0, iyy = 0, ixy = 0;
        for (int dy = -radius; dy <= radius; dy++) for (int dx = -radius; dx <= radius; dx++) {
            if (dx * dx + dy * dy > r2) continue;
            float d = luma[(size_t)(cy + dy) * w + cx + dx] - bg - sigma;
            if (d > 0) {
                float ex = dx - mx, ey = dy - my;
                hr += d * std::sqrt(ex * ex + ey * ey); ixx += d * ex * ex; iyy += d * ey * ey; ixy += d * ex * ey;
            }
        }
        float vxx = (float)(ixx / f), vyy = (float)(iyy / f), vxy = (float)(ixy / f);
        float mean = 0.5f * (vxx + vyy), diff = std::sqrt(0.25f * (vxx - vyy) * (vxx - vyy) + vxy * vxy);
        Star s;
        s.x = cx + mx; s.y = cy + my; s.peak = pk; s.flux = (float)f; s.hfr = (float)(hr / f);
        s.sigMaj = std::sqrt(std::max(mean + diff, 0.01f)); s.sigMin = std::sqrt(std::max(mean - diff, 0.01f));
        s.sat = luma[idx] >= satLevel;
        sf.stars.push_back(s);
    }
    (void)minPeakAbove;
    return sf;
}

// ---------------------------------------------------------------- warp
void warpInto(const Image3& src, int srcRow0, const Xf& xf, int outW, int outY0, int outY1, float* out) {
    const float nanv = std::nanf("");
    const double det = xf.a * xf.a + xf.b * xf.b, ia = xf.a / det, ib = xf.b / det;
    const bool ident = std::fabs(xf.a - 1) < 1e-12 && std::fabs(xf.b) < 1e-12 && std::fabs(xf.tx) < 1e-9 && std::fabs(xf.ty) < 1e-9;
    for (int y = outY0; y < outY1; y++) {
        float* o = out + (size_t)(y - outY0) * outW * 3;
        for (int x = 0; x < outW; x++, o += 3) {
            double u, v;
            if (ident) { u = x; v = y; }
            else { double dx = x - xf.tx, dy = y - xf.ty; u = ia * dx + ib * dy; v = -ib * dx + ia * dy; }
            double vv = v - srcRow0;
            if (u < 0 || u > src.w - 1 || vv < 0 || vv > src.h - 1) { o[0] = o[1] = o[2] = nanv; continue; }
            int x0 = (int)u, y0 = (int)vv;
            int x1 = std::min(x0 + 1, src.w - 1), y1 = std::min(y0 + 1, src.h - 1);
            float fx = (float)(u - x0), fy = (float)(vv - y0);
            const float* p00 = src.px(x0, y0); const float* p10 = src.px(x1, y0);
            const float* p01 = src.px(x0, y1); const float* p11 = src.px(x1, y1);
            for (int c = 0; c < 3; c++) {
                float a = p00[c] + (p10[c] - p00[c]) * fx, b = p01[c] + (p11[c] - p01[c]) * fx;
                o[c] = a + (b - a) * fy;
            }
        }
    }
}


// ---------------------------------------------------------------- hot pixels
template <typename T>
static void hotScan(const T* a, int W, int H, float thr, std::vector<uint16_t>& hit) {
    for (int y = 2; y < H - 2; y++) {
        for (int x = 2; x < W - 2; x++) {
            size_t i = (size_t)y * W + x;
            float v = (float)a[i];
            float m = std::max(std::max((float)a[i - 2], (float)a[i + 2]), std::max((float)a[i - 2 * (size_t)W], (float)a[i + 2 * (size_t)W]));
            if (v - m > thr) hit[i]++;
        }
    }
}

void detectHotFromFrames(const std::vector<std::string>& paths, const Geom& fb, int samples, std::vector<uint8_t>& hot) {
    if (paths.empty()) return;
    int n = std::min<int>(samples, (int)paths.size());
    std::vector<uint16_t> hit;
    int W = 0, H = 0, used = 0;
    for (int k = 0; k < n; k++) {
        size_t idx = n == 1 ? 0 : (size_t)k * (paths.size() - 1) / (n - 1);
        DngReader rd;
        if (!rd.open(paths[idx], fb)) continue;
        const Geom& g = rd.info().g;
        if (hit.empty()) { W = g.W; H = g.H; hit.assign((size_t)W * H, 0); }
        if (g.W != W || g.H != H) continue;
        std::vector<uint16_t> raw((size_t)W * H);
        if (!rd.readRows(0, H, raw.data())) continue;
        std::vector<float> d;
        for (size_t i = 2; i + 2 < raw.size(); i += 61) d.push_back(std::fabs((float)raw[i] - (float)raw[i + 2]));
        float sigma = 1.0485f * (float)median(d);
        float thr = std::max(8.f * sigma, 0.02f * (g.white - g.black));
        hotScan(raw.data(), W, H, thr, hit);
        used++;
    }
    if (used == 0) return;
    hot.assign((size_t)W * H, 0);
    int need = std::max(1, (int)std::ceil(0.8 * used));
    for (size_t i = 0; i < hit.size(); i++) hot[i] = hit[i] >= need ? 1 : 0;
}

void detectHotFromMaster(const std::vector<float>& dark, int W, int H, float range, std::vector<uint8_t>& hot) {
    std::vector<uint16_t> hit((size_t)W * H, 0);
    std::vector<float> d;
    for (size_t i = 2; i + 2 < dark.size(); i += 61) d.push_back(std::fabs(dark[i] - dark[i + 2]));
    float sigma = 1.0485f * (float)median(d);
    hotScan(dark.data(), W, H, std::max(8.f * sigma, 0.02f * range), hit);
    hot.assign((size_t)W * H, 0);
    for (size_t i = 0; i < hit.size(); i++) hot[i] = hit[i] ? 1 : 0;
}

// ---------------------------------------------------------------- file output
static void put16(FILE* f, uint16_t v) { uint8_t b[2] = {(uint8_t)(v & 255), (uint8_t)(v >> 8)}; fwrite(b, 1, 2, f); }
static void put32(FILE* f, uint32_t v) { uint8_t b[4] = {(uint8_t)v, (uint8_t)(v >> 8), (uint8_t)(v >> 16), (uint8_t)(v >> 24)}; fwrite(b, 1, 4, f); }

bool writeTiff16(const std::string& path, const Image3& im, float gain) {
    FILE* f = fopen(path.c_str(), "wb");
    if (!f) return false;
    const uint32_t W = im.w, H = im.h;
    const uint16_t nEnt = 11;
    const uint32_t ifdOff = 8, bitsOff = ifdOff + 2 + nEnt * 12 + 4, dataOff = bitsOff + 8;
    const uint32_t bytes = W * H * 6;
    fwrite("II", 1, 2, f); put16(f, 42); put32(f, ifdOff);
    put16(f, nEnt);
    auto ent = [&](uint16_t tag, uint16_t type, uint32_t cnt, uint32_t val) { put16(f, tag); put16(f, type); put32(f, cnt); put32(f, val); };
    ent(256, 4, 1, W); ent(257, 4, 1, H); ent(258, 3, 3, bitsOff); ent(259, 3, 1, 1); ent(262, 3, 1, 2);
    ent(273, 4, 1, dataOff); ent(277, 3, 1, 3); ent(278, 4, 1, H); ent(279, 4, 1, bytes); ent(284, 3, 1, 1); ent(339, 3, 1, 1);
    put32(f, 0);
    put16(f, 16); put16(f, 16); put16(f, 16); put16(f, 0);
    std::vector<uint8_t> row((size_t)W * 6);
    for (uint32_t y = 0; y < H; y++) {
        const float* p = im.px(0, y);
        for (uint32_t i = 0; i < W * 3; i++) {
            float v = p[i] * gain;
            uint16_t q = (uint16_t)(clampd(v, 0.0, 1.0) * 65535.0 + 0.5);
            row[2 * i] = (uint8_t)(q & 255); row[2 * i + 1] = (uint8_t)(q >> 8);
        }
        fwrite(row.data(), 1, row.size(), f);
    }
    fclose(f);
    return true;
}

bool writePreview8(const std::string& path, const Image3& im, bool stretch) {
    std::vector<uint8_t> rgb;
    if (stretch) autoStretch8(im, rgb);
    else {
        rgb.resize((size_t)im.w * im.h * 3);
        for (size_t i = 0; i < rgb.size(); i++) rgb[i] = (uint8_t)(clampd(im.d[i], 0, 1) * 255.0 + 0.5);
    }
    FILE* f = fopen(path.c_str(), "wb");
    if (!f) return false;
    fwrite("APRV", 1, 4, f); put32(f, im.w); put32(f, im.h);
    bool ok = fwrite(rgb.data(), 1, rgb.size(), f) == rgb.size();
    fclose(f);
    return ok;
}

bool saveF3(const std::string& path, const Image3& im) {
    FILE* f = fopen(path.c_str(), "wb");
    if (!f) return false;
    int32_t h[2] = {im.w, im.h};
    fwrite("AST3", 1, 4, f); fwrite(h, 4, 2, f);
    bool ok = fwrite(im.d.data(), 4, im.d.size(), f) == im.d.size();
    fclose(f);
    return ok;
}
bool loadF3(const std::string& path, Image3& im) {
    FILE* f = fopen(path.c_str(), "rb");
    if (!f) return false;
    char m[4]; int32_t h[2];
    bool ok = fread(m, 1, 4, f) == 4 && memcmp(m, "AST3", 4) == 0 && fread(h, 4, 2, f) == 2 && h[0] > 0 && h[1] > 0;
    if (ok) { im = Image3(h[0], h[1]); ok = fread(im.d.data(), 4, im.d.size(), f) == im.d.size(); }
    fclose(f);
    return ok;
}

// ---------------------------------------------------------------- tone mapping
static float mtf(float m, float x) {
    if (x <= 0) return 0;
    if (x >= 1) return 1;
    return ((m - 1.f) * x) / ((2.f * m - 1.f) * x - m);
}

void autoStretch8(const Image3& im, std::vector<uint8_t>& rgb) {
    rgb.assign((size_t)im.w * im.h * 3, 0);
    for (int c = 0; c < 3; c++) {
        std::vector<float> s;
        size_t n = (size_t)im.w * im.h;
        for (size_t i = 0; i < n; i += 7) s.push_back(im.d[3 * i + c]);
        float med = (float)median(s);
        for (auto& v : s) v = std::fabs(v - med);
        float mad = 1.4826f * (float)median(s);
        float c0 = std::max(0.f, med - 2.8f * mad);
        float xm = (med - c0) / std::max(1.f - c0, 1e-6f);
        xm = std::min(std::max(xm, 1e-5f), 0.99f);
        float target = 0.25f;
        float m = mtf(target, xm);  // midtones balance that maps the median to the target
        // solve mtf(m, xm) = target for m
        m = (xm * (target - 1.f)) / (2.f * target * xm - target - xm);
        for (size_t i = 0; i < n; i++) {
            float x = (im.d[3 * i + c] - c0) / std::max(1.f - c0, 1e-6f);
            float y = mtf(m, std::min(std::max(x, 0.f), 1.f));
            rgb[3 * i + c] = (uint8_t)(clampd(y, 0, 1) * 255.f + 0.5f);
        }
    }
}

void stretchInPlace(Image3& im) {
    std::vector<uint8_t> rgb;
    autoStretch8(im, rgb);
    for (size_t i = 0; i < rgb.size(); i++) im.d[i] = rgb[i] / 255.f;
}

// ---------------------------------------------------------------- background / colour / noise
static bool solveLinear(std::vector<double>& A, std::vector<double>& b, int n) {
    for (int i = 0; i < n; i++) {
        int p = i;
        for (int r = i + 1; r < n; r++) if (std::fabs(A[r * n + i]) > std::fabs(A[p * n + i])) p = r;
        if (std::fabs(A[p * n + i]) < 1e-12) return false;
        if (p != i) { for (int c = 0; c < n; c++) std::swap(A[i * n + c], A[p * n + c]); std::swap(b[i], b[p]); }
        for (int r = i + 1; r < n; r++) {
            double f = A[r * n + i] / A[i * n + i];
            for (int c = i; c < n; c++) A[r * n + c] -= f * A[i * n + c];
            b[r] -= f * b[i];
        }
    }
    for (int i = n - 1; i >= 0; i--) {
        double s = b[i];
        for (int c = i + 1; c < n; c++) s -= A[i * n + c] * b[c];
        b[i] = s / A[i * n + i];
    }
    return true;
}

static void polyTerms(double u, double v, int degree, double* t, int& n) {
    n = 0;
    for (int i = 0; i <= degree; i++) for (int j = 0; i + j <= degree; j++) t[n++] = std::pow(u, i) * std::pow(v, j);
}

void bgExtract(Image3& im, int degree, std::string& note) {
    const int gx = 24, gy = 18;
    int nt; double tt[32]; polyTerms(0, 0, degree, tt, nt);
    double worst = 0;
    for (int c = 0; c < 3; c++) {
        std::vector<std::array<double, 3>> pts;
        for (int j = 0; j < gy; j++) for (int i = 0; i < gx; i++) {
            int x0 = i * im.w / gx, x1 = (i + 1) * im.w / gx, y0 = j * im.h / gy, y1 = (j + 1) * im.h / gy;
            std::vector<float> v;
            for (int y = y0; y < y1; y += 3) for (int x = x0; x < x1; x += 3) v.push_back(im.px(x, y)[c]);
            if (v.size() < 8) continue;
            size_t k = (size_t)(0.2 * v.size());
            std::nth_element(v.begin(), v.begin() + k, v.end());
            pts.push_back({((i + 0.5) / gx) * 2 - 1, ((j + 0.5) / gy) * 2 - 1, (double)v[k]});
        }
        std::vector<double> coef(nt, 0.0);
        std::vector<char> use(pts.size(), 1);
        for (int it = 0; it < 4; it++) {
            std::vector<double> A((size_t)nt * nt, 0.0), b(nt, 0.0);
            for (size_t p = 0; p < pts.size(); p++) {
                if (!use[p]) continue;
                double t[32]; int n; polyTerms(pts[p][0], pts[p][1], degree, t, n);
                for (int r = 0; r < nt; r++) { b[r] += t[r] * pts[p][2]; for (int q = 0; q < nt; q++) A[r * nt + q] += t[r] * t[q]; }
            }
            std::vector<double> sol = b;
            if (!solveLinear(A, sol, nt)) break;
            coef = sol;
            std::vector<double> res;
            for (size_t p = 0; p < pts.size(); p++) {
                double t[32]; int n; polyTerms(pts[p][0], pts[p][1], degree, t, n);
                double m = 0; for (int r = 0; r < nt; r++) m += coef[r] * t[r];
                res.push_back(pts[p][2] - m);
            }
            std::vector<float> ar; for (double r : res) ar.push_back((float)std::fabs(r));
            double sg = 1.4826 * median(ar) + 1e-9;
            for (size_t p = 0; p < pts.size(); p++) use[p] = std::fabs(res[p]) < 2.0 * sg;
        }
        // evaluate, subtract, keep the median level
        double mid = 0; { double t[32]; int n; polyTerms(0, 0, degree, t, n); for (int r = 0; r < nt; r++) mid += coef[r] * t[r]; }
        double lo = 1e9, hi = -1e9;
        for (int y = 0; y < im.h; y++) {
            double v = ((y + 0.5) / im.h) * 2 - 1;
            for (int x = 0; x < im.w; x++) {
                double u = ((x + 0.5) / im.w) * 2 - 1;
                double t[32]; int n; polyTerms(u, v, degree, t, n);
                double m = 0; for (int r = 0; r < nt; r++) m += coef[r] * t[r];
                im.px(x, y)[c] -= (float)(m - mid);
                if ((x & 63) == 0 && (y & 63) == 0) { lo = std::min(lo, m); hi = std::max(hi, m); }
            }
        }
        worst = std::max(worst, hi - lo);
    }
    char buf[96]; snprintf(buf, sizeof buf, "background model range %.4f", worst);
    note = buf;
}

void colorCalibrate(Image3& im, std::string& note) {
    size_t n = (size_t)im.w * im.h;
    float bg[3];
    for (int c = 0; c < 3; c++) {
        std::vector<float> s; for (size_t i = 0; i < n; i += 11) s.push_back(im.d[3 * i + c]);
        bg[c] = (float)median(s);
    }
    for (size_t i = 0; i < n; i++) { im.d[3 * i] -= bg[0] - bg[1]; im.d[3 * i + 2] -= bg[2] - bg[1]; }
    std::vector<float> l; lumaOf(im, l);
    StarField sf = detectStars(l.data(), im.w, im.h, 0.98f, 0.01f, 250, 6.f, 5);
    std::vector<float> rg, bgr;
    for (auto& s : sf.stars) {
        if (s.sat) continue;
        double sum[3] = {0, 0, 0}; int cx = (int)std::lround(s.x), cy = (int)std::lround(s.y);
        for (int dy = -3; dy <= 3; dy++) for (int dx = -3; dx <= 3; dx++) {
            if (dx * dx + dy * dy > 9) continue;
            const float* p = im.px(cx + dx, cy + dy);
            for (int c = 0; c < 3; c++) sum[c] += p[c] - bg[1];
        }
        if (sum[1] > 0 && sum[0] > 0 && sum[2] > 0) { rg.push_back((float)(sum[0] / sum[1])); bgr.push_back((float)(sum[2] / sum[1])); }
    }
    char buf[128];
    if (rg.size() >= 20) {
        float gr = 1.f / (float)median(rg), gb = 1.f / (float)median(bgr);
        gr = (float)clampd(gr, 0.5, 2.0); gb = (float)clampd(gb, 0.5, 2.0);
        for (size_t i = 0; i < n; i++) {
            im.d[3 * i] = bg[1] + (im.d[3 * i] - bg[1]) * gr;
            im.d[3 * i + 2] = bg[1] + (im.d[3 * i + 2] - bg[1]) * gb;
        }
        snprintf(buf, sizeof buf, "colour calibration: %zu stars, gains R %.3f B %.3f", rg.size(), gr, gb);
    } else snprintf(buf, sizeof buf, "colour calibration: background neutralised only (%zu usable stars)", rg.size());
    note = buf;
}

static void gaussBlur(std::vector<float>& a, int w, int h, float sigma) {
    int r = std::max(1, (int)std::ceil(sigma * 3));
    std::vector<float> k(2 * r + 1); float s = 0;
    for (int i = -r; i <= r; i++) { k[i + r] = std::exp(-0.5f * i * i / (sigma * sigma)); s += k[i + r]; }
    for (auto& v : k) v /= s;
    std::vector<float> t(a.size());
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
        float acc = 0;
        for (int i = -r; i <= r; i++) acc += k[i + r] * a[(size_t)y * w + std::min(std::max(x + i, 0), w - 1)];
        t[(size_t)y * w + x] = acc;
    }
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
        float acc = 0;
        for (int i = -r; i <= r; i++) acc += k[i + r] * t[(size_t)std::min(std::max(y + i, 0), h - 1) * w + x];
        a[(size_t)y * w + x] = acc;
    }
}

void denoise(Image3& im, int level) {
    if (level <= 0) return;
    size_t n = (size_t)im.w * im.h;
    std::vector<float> Y(n), Cb(n), Cr(n);
    for (size_t i = 0; i < n; i++) {
        float R = im.d[3 * i], G = im.d[3 * i + 1], B = im.d[3 * i + 2];
        Y[i] = 0.3f * R + 0.59f * G + 0.11f * B; Cb[i] = B - Y[i]; Cr[i] = R - Y[i];
    }
    const float csig[4] = {0, 1.5f, 2.5f, 4.f};
    gaussBlur(Cb, im.w, im.h, csig[std::min(level, 3)]);
    gaussBlur(Cr, im.w, im.h, csig[std::min(level, 3)]);
    // edge-aware luminance smoothing (small bilateral filter), range sigma tied to the measured noise
    std::vector<float> d; for (size_t i = 0; i + 1 < n; i += 13) d.push_back(std::fabs(Y[i] - Y[i + 1]));
    float noise = std::max(1.0485f * (float)median(d), 1e-5f);
    float rs = noise * (level == 1 ? 1.5f : (level == 2 ? 2.5f : 3.5f));
    std::vector<float> Yo(Y);
    for (int y = 2; y < im.h - 2; y++) for (int x = 2; x < im.w - 2; x++) {
        float c = Y[(size_t)y * im.w + x], acc = 0, wsum = 0;
        for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
            float v = Y[(size_t)(y + dy) * im.w + x + dx];
            float wgt = std::exp(-(dx * dx + dy * dy) / 4.5f) * std::exp(-(v - c) * (v - c) / (2 * rs * rs));
            acc += wgt * v; wsum += wgt;
        }
        Yo[(size_t)y * im.w + x] = acc / wsum;
    }
    for (size_t i = 0; i < n; i++) {
        float R = Cr[i] + Yo[i], B = Cb[i] + Yo[i];
        float G = (Yo[i] - 0.3f * R - 0.11f * B) / 0.59f;
        im.d[3 * i] = R; im.d[3 * i + 1] = G; im.d[3 * i + 2] = B;
    }
}

}  // namespace astra
