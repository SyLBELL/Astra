#include "stack.h"
#include <array>
#include <cstdio>
#include <cstdlib>
#include <stdexcept>
#include <sys/stat.h>
#include <unordered_map>
#include "core.h"

namespace astra {
namespace {

bool solveSim(const std::vector<std::array<double, 4>>& p, Xf& t) {
    size_t n = p.size();
    if (n < 3) return false;
    double mx = 0, my = 0, mX = 0, mY = 0;
    for (auto& q : p) { mx += q[0]; my += q[1]; mX += q[2]; mY += q[3]; }
    mx /= n; my /= n; mX /= n; mY /= n;
    double S = 0, A = 0, B = 0;
    for (auto& q : p) {
        double dx = q[0] - mx, dy = q[1] - my, dX = q[2] - mX, dY = q[3] - mY;
        S += dx * dx + dy * dy; A += dx * dX + dy * dY; B += dx * dY - dy * dX;
    }
    if (S < 1e-9) return false;
    t.a = A / S; t.b = B / S;
    t.tx = mX - t.a * mx + t.b * my; t.ty = mY - t.b * mx - t.a * my;
    return true;
}

std::vector<std::pair<int, int>> matchNN(const std::vector<Star>& ref, const std::vector<Star>& cur, const Xf& t, double radius) {
    std::vector<int> bR(cur.size(), -1), bC(ref.size(), -1);
    std::vector<double> dR(cur.size(), 1e18), dC(ref.size(), 1e18);
    for (size_t j = 0; j < cur.size(); j++) {
        double x, y; applyXf(t, cur[j].x, cur[j].y, x, y);
        for (size_t k = 0; k < ref.size(); k++) {
            double dx = ref[k].x - x, dy = ref[k].y - y, d = dx * dx + dy * dy;
            if (d < dR[j]) { dR[j] = d; bR[j] = (int)k; }
            if (d < dC[k]) { dC[k] = d; bC[k] = (int)j; }
        }
    }
    std::vector<std::pair<int, int>> m;
    for (size_t j = 0; j < cur.size(); j++)
        if (bR[j] >= 0 && bC[bR[j]] == (int)j && dR[j] <= radius * radius) m.push_back({bR[j], (int)j});
    return m;
}

bool voteTranslation(const std::vector<Star>& ref, const std::vector<Star>& cur, double maxShift, Xf& out) {
    const double bin = 3.0;
    size_t nr = std::min<size_t>(ref.size(), 60), nc = std::min<size_t>(cur.size(), 60);
    std::unordered_map<long long, int> votes;
    auto key = [](int bx, int by) { return ((long long)bx << 32) ^ (unsigned)by; };
    for (size_t i = 0; i < nc; i++) for (size_t j = 0; j < nr; j++) {
        double dx = ref[j].x - cur[i].x, dy = ref[j].y - cur[i].y;
        if (std::fabs(dx) > maxShift || std::fabs(dy) > maxShift) continue;
        votes[key((int)std::floor(dx / bin), (int)std::floor(dy / bin))]++;
    }
    long long bk = 0; int bc = 0;
    for (auto& kv : votes) if (kv.second > bc) { bc = kv.second; bk = kv.first; }
    if (bc < 4) return false;
    int bbx = (int)(bk >> 32), bby = (int)(unsigned)(bk & 0xffffffff);
    double sx = 0, sy = 0; int n = 0;
    for (size_t i = 0; i < nc; i++) for (size_t j = 0; j < nr; j++) {
        double dx = ref[j].x - cur[i].x, dy = ref[j].y - cur[i].y;
        int bx = (int)std::floor(dx / bin), by = (int)std::floor(dy / bin);
        if (std::abs(bx - bbx) <= 1 && std::abs(by - bby) <= 1) { sx += dx; sy += dy; n++; }
    }
    if (!n) return false;
    out = Xf(); out.tx = sx / n; out.ty = sy / n;
    return true;
}

// Two matched pairs fully determine a similarity transform: used for RANSAC hypotheses.
bool simFrom2(const std::array<double, 4>& p, const std::array<double, 4>& q, Xf& t) {
    double ux = p[0] - q[0], uy = p[1] - q[1];      // cur difference
    double vx = p[2] - q[2], vy = p[3] - q[3];      // ref difference
    double d = ux * ux + uy * uy;
    if (d < 25.0) return false;                     // stars too close together give an unstable angle
    t.a = (ux * vx + uy * vy) / d; t.b = (ux * vy - uy * vx) / d;
    t.tx = p[2] - (t.a * p[0] - t.b * p[1]); t.ty = p[3] - (t.b * p[0] + t.a * p[1]);
    return true;
}

bool registerStars(const std::vector<Star>& ref, const std::vector<Star>& cur, const Xf& guess, double maxShift, Xf& out) {
    static const bool dbg = getenv("ASTRA_DEBUG") != nullptr;
    // only the brightest stars have centroids good enough for registration
    std::vector<Star> R(ref.begin(), ref.begin() + std::min<size_t>(ref.size(), 90));
    std::vector<Star> C(cur.begin(), cur.begin() + std::min<size_t>(cur.size(), 90));
    if (R.size() < 6 || C.size() < 6) return false;
    Xf t = guess;
    auto m = matchNN(R, C, t, 12.0);
    if (m.size() < 8) {
        Xf v;
        if (!voteTranslation(R, C, maxShift, v)) return false;
        t = v;
        m = matchNN(R, C, t, 8.0);
    }
    if (dbg) fprintf(stderr, "  initial matches %zu\n", m.size());
    if (m.size() < 6) return false;
    // RANSAC over the tentative matches
    uint32_t rng = 12345u;
    auto rnd = [&](size_t n) { rng = rng * 1664525u + 1013904223u; return (size_t)((rng >> 8) % n); };
    std::vector<std::array<double, 4>> pr;
    for (auto& pq : m) pr.push_back({C[pq.second].x, C[pq.second].y, R[pq.first].x, R[pq.first].y});
    Xf bestT; int bestN = 0;
    for (int it = 0; it < 400; it++) {
        size_t i = rnd(pr.size()), j = rnd(pr.size());
        if (i == j) continue;
        Xf h;
        if (!simFrom2(pr[i], pr[j], h)) continue;
        double sc = std::hypot(h.a, h.b);
        if (sc < 0.98 || sc > 1.02) continue;
        int n = 0;
        for (auto& q : pr) { double x, y; applyXf(h, q[0], q[1], x, y); if (std::hypot(q[2] - x, q[3] - y) < 1.5) n++; }
        if (n > bestN) { bestN = n; bestT = h; }
    }
    if (bestN < 6) return false;
    t = bestT;
    // refine: least squares on inliers, re-match with a tighter radius, repeat
    for (int it = 0; it < 4; it++) {
        auto mm = matchNN(R, C, t, 2.5);
        if (mm.size() < 6) return false;
        std::vector<std::array<double, 4>> in;
        for (auto& pq : mm) in.push_back({C[pq.second].x, C[pq.second].y, R[pq.first].x, R[pq.first].y});
        Xf nt;
        if (!solveSim(in, nt)) return false;
        t = nt; m = mm;
    }
    double ss = 0;
    for (auto& pq : m) { double x, y; applyXf(t, C[pq.second].x, C[pq.second].y, x, y); double d = std::hypot(R[pq.first].x - x, R[pq.first].y - y); ss += d * d; }
    t.ok = true; t.inl = (int)m.size(); t.rms = std::sqrt(ss / m.size());
    double sc = std::hypot(t.a, t.b);
    if (dbg) fprintf(stderr, "  final inl %zu (ransac %d) rms %.3f scale %.5f\n", m.size(), bestN, t.rms, sc);
    if (sc < 0.97 || sc > 1.03 || t.rms > 1.2 || t.inl < 8) return false;
    out = t;
    return true;
}

struct FrameRec {
    std::string path;
    int64_t size = 0;
    Xf xf;
    bool analysed = false, regOk = false, keep = true;
    int stars = 0;
    float hfr = 1, noise = 1e-3f, bg = 0, flux = 0, weight = 1, quality = 1;
    std::vector<Star> st;
};

int64_t fileSize(const std::string& p) { struct stat s; return stat(p.c_str(), &s) == 0 ? (int64_t)s.st_size : -1; }

bool loadFrame(const std::string& path, const Geom& fb, const Calib& cal, Image3& img) {
    DngReader rd;
    if (!rd.open(path, fb)) return false;
    return superFrame(rd, cal, img);
}

struct Acc {
    Image3 a, b;               // sum (or max) and sum of squares
    std::vector<float> wt;
    void init(int w, int h, bool needB) { a = Image3(w, h); if (needB) b = Image3(w, h); wt.assign((size_t)w * h, 0.f); }
    bool ready() const { return a.w > 0; }
};

enum PassKind { SUM, SUMSQ, SIGMA, MAXP };

void runPass(PassKind kind, const std::vector<int>& idx, std::vector<FrameRec>& fr, const Calib& cal, const Geom& fb, int threads,
             const Image3* mu, const Image3* sg, float kappa, bool useW, int sw, int sh, Acc& out, double pBase, double pSpan) {
    std::vector<Acc> accs(threads);
    std::vector<Image3> src(threads), warped(threads);
    std::atomic<int> done(0);
    const bool needB = kind == SUMSQ || kind == SIGMA;
    parallelFor((int)idx.size(), threads, [&](int k, int tid) {
        FrameRec& f = fr[idx[k]];
        Acc& ac = accs[tid];
        if (!ac.ready()) ac.init(sw, sh, needB);
        if (!loadFrame(f.path, fb, cal, src[tid])) throw std::runtime_error("cannot decode " + f.path);
        if (warped[tid].w != sw) warped[tid] = Image3(sw, sh);
        warpInto(src[tid], 0, f.xf, sw, 0, sh, warped[tid].d.data());
        float w = useW ? f.weight : 1.f;
        const float* v = warped[tid].d.data();
        size_t n = (size_t)sw * sh;
        for (size_t i = 0; i < n; i++, v += 3) {
            if (v[0] != v[0]) continue;
            switch (kind) {
                case MAXP: for (int c = 0; c < 3; c++) ac.a.d[3 * i + c] = std::max(ac.a.d[3 * i + c], v[c]); ac.wt[i] = 1; break;
                case SUM: for (int c = 0; c < 3; c++) ac.a.d[3 * i + c] += w * v[c]; ac.wt[i] += w; break;
                case SUMSQ: for (int c = 0; c < 3; c++) { ac.a.d[3 * i + c] += w * v[c]; ac.b.d[3 * i + c] += w * v[c] * v[c]; } ac.wt[i] += w; break;
                case SIGMA: for (int c = 0; c < 3; c++) {
                        float m = mu->d[3 * i + c], s = std::max(sg->d[3 * i + c], 1e-5f);
                        if (std::fabs(v[c] - m) <= kappa * s) { ac.a.d[3 * i + c] += w * v[c]; ac.b.d[3 * i + c] += w * v[c] * v[c]; }
                    }
                    ac.wt[i] += w; break;
            }
        }
        int d = ++done;
        Prog::set(pBase + pSpan * d / (double)idx.size());
    });
    out.init(sw, sh, needB);
    for (auto& ac : accs) {
        if (!ac.ready()) continue;
        size_t n = out.a.d.size();
        if (kind == MAXP) { for (size_t i = 0; i < n; i++) out.a.d[i] = std::max(out.a.d[i], ac.a.d[i]); }
        else for (size_t i = 0; i < n; i++) out.a.d[i] += ac.a.d[i];
        if (needB) for (size_t i = 0; i < n; i++) out.b.d[i] += ac.b.d[i];
        for (size_t i = 0; i < out.wt.size(); i++) out.wt[i] += ac.wt[i];
    }
}

void medianStack(const std::vector<int>& idx, std::vector<FrameRec>& fr, const Calib& cal, const Geom& fb, int threads,
                 int sw, int sh, Image3& out, double pBase, double pSpan) {
    const size_t N = idx.size();
    size_t budget = 160u * 1024 * 1024;
    int rows = (int)std::min<size_t>((size_t)sh, std::max<size_t>(4, budget / (N * sw * 3 * 4)));
    out = Image3(sw, sh);
    int strips = (sh + rows - 1) / rows;
    for (int s = 0; s < strips; s++) {
        if (!Prog::ok()) return;
        int y0 = s * rows, y1 = std::min(sh, y0 + rows), nr = y1 - y0;
        std::vector<float> buf(N * (size_t)nr * sw * 3);
        parallelFor((int)N, threads, [&](int k, int) {
            FrameRec& f = fr[idx[k]];
            float* dst = &buf[(size_t)k * nr * sw * 3];
            // source rows needed for this output strip
            double vmin = 1e18, vmax = -1e18;
            const double det = f.xf.a * f.xf.a + f.xf.b * f.xf.b;
            for (int cy : {y0, y1}) for (int cx : {0, sw}) {
                double dx = cx - f.xf.tx, dy = cy - f.xf.ty;
                double v = (-f.xf.b * dx + f.xf.a * dy) / det;
                vmin = std::min(vmin, v); vmax = std::max(vmax, v);
            }
            int r0 = std::max(0, (int)std::floor(vmin) - 2), r1 = std::min(sh, (int)std::ceil(vmax) + 3);
            if (r1 <= r0) { std::fill(dst, dst + (size_t)nr * sw * 3, std::nanf("")); return; }
            DngReader rd;
            if (!rd.open(f.path, fb)) throw std::runtime_error("cannot open " + f.path);
            Image3 patch(sw, r1 - r0);
            if (!superRows(rd, cal, r0, r1, patch.d.data())) throw std::runtime_error("cannot read rows");
            warpInto(patch, r0, f.xf, sw, y0, y1, dst);
        });
        std::vector<float> vals;
        vals.reserve(N);
        for (int y = 0; y < nr; y++) for (int x = 0; x < sw; x++) for (int c = 0; c < 3; c++) {
            vals.clear();
            for (size_t k = 0; k < N; k++) {
                float v = buf[(k * nr + y) * sw * 3 + (size_t)x * 3 + c];
                if (v == v) vals.push_back(v);
            }
            float m = 0;
            if (!vals.empty()) { size_t h = vals.size() / 2; std::nth_element(vals.begin(), vals.begin() + h, vals.end()); m = vals[h]; }
            out.px(x, y0 + y)[c] = m;
        }
        Prog::set(pBase + pSpan * (s + 1) / strips);
    }
}

bool readCache(const std::string& path, std::vector<FrameRec>& fr, int& ref, int maxStars) {
    FILE* f = fopen(path.c_str(), "r");
    if (!f) return false;
    char line[4096]; int n = 0, ms = 0, rf = 0;
    bool ok = fgets(line, sizeof line, f) && sscanf(line, "ASTRA-REG 1 %d %d %d", &n, &rf, &ms) == 3 && n == (int)fr.size() && ms == maxStars;
    for (int i = 0; ok && i < n; i++) {
        if (!fgets(line, sizeof line, f)) { ok = false; break; }
        char p[2048]; long long sz; int rok, st, inl;
        double a, b, tx, ty, hfr, noise, bg, flux, rms;
        if (sscanf(line, "%2047[^\t]\t%lld\t%d\t%lf\t%lf\t%lf\t%lf\t%d\t%lf\t%lf\t%lf\t%lf\t%d\t%lf", p, &sz, &rok, &a, &b, &tx, &ty, &st, &hfr, &noise, &bg, &flux, &inl, &rms) != 14 ||
            fr[i].path != p || fr[i].size != sz) { ok = false; break; }
        FrameRec& r = fr[i];
        r.regOk = rok; r.xf.a = a; r.xf.b = b; r.xf.tx = tx; r.xf.ty = ty; r.xf.ok = rok; r.xf.inl = inl; r.xf.rms = rms;
        r.stars = st; r.hfr = (float)hfr; r.noise = (float)noise; r.bg = (float)bg; r.flux = (float)flux; r.analysed = true;
    }
    fclose(f);
    if (ok) ref = rf;
    return ok;
}
void writeCache(const std::string& path, const std::vector<FrameRec>& fr, int ref, int maxStars) {
    FILE* f = fopen(path.c_str(), "w");
    if (!f) return;
    fprintf(f, "ASTRA-REG 1 %d %d %d\n", (int)fr.size(), ref, maxStars);
    for (auto& r : fr)
        fprintf(f, "%s\t%lld\t%d\t%.12g\t%.12g\t%.9g\t%.9g\t%d\t%.6g\t%.9g\t%.9g\t%.9g\t%d\t%.6g\n", r.path.c_str(), (long long)r.size, r.regOk ? 1 : 0,
                r.xf.a, r.xf.b, r.xf.tx, r.xf.ty, r.stars, r.hfr, r.noise, r.bg, r.flux, r.xf.inl, r.xf.rms);
    fclose(f);
}

}  // namespace

// =====================================================================================
std::string runStack(const StackPaths& P, const Geom& fb, const StackParams& sp) {
    Prog::reset();
    try {
        const int N = (int)P.lights.size();
        if (N < 1) return "ERROR: no light frames";
        DngReader first;
        if (!first.open(P.lights[0], fb)) return "ERROR: " + first.info().err;
        const Geom g = first.info().g;
        const int sw = g.W / 2, sh = g.H / 2;
        Calib cal;
        Prog::setStage("Loading calibration");
        std::string note;
        if (!P.dark.empty() && loadMaster(P.dark, g.W, g.H, cal.sub)) note += "dark ";
        else if (!P.bias.empty() && loadMaster(P.bias, g.W, g.H, cal.sub)) note += "bias ";
        if (!P.flat.empty() && loadMaster(P.flat, g.W, g.H, cal.flat)) note += "flat ";
        if (sp.hotPixel) {
            Prog::setStage("Finding hot pixels");
            if (!cal.sub.empty() && !P.dark.empty()) detectHotFromMaster(cal.sub, g.W, g.H, g.white - g.black, cal.hot);
            else detectHotFromFrames(P.lights, fb, 5, cal.hot);
            size_t nh = 0; for (auto v : cal.hot) nh += v;
            note += "hot=" + std::to_string(nh) + " ";
        }
        if (!Prog::ok()) return "ERROR: canceled";

        std::vector<FrameRec> fr(N);
        for (int i = 0; i < N; i++) { fr[i].path = P.lights[i]; fr[i].size = fileSize(P.lights[i]); }
        int ref = 0;
        bool cached = !P.regCache.empty() && readCache(P.regCache, fr, ref, sp.maxStars);
        const int T = std::max(1, sp.threads);
        const bool needReg = sp.align;
        if (!cached) {
            Prog::setStage("Detecting stars");
            std::vector<Image3> buf(T);
            std::atomic<int> done(0);
            parallelFor(N, T, [&](int i, int tid) {
                FrameRec& f = fr[i];
                if (!loadFrame(f.path, fb, cal, buf[tid])) throw std::runtime_error("cannot decode " + f.path);
                std::vector<float> l; lumaOf(buf[tid], l);
                StarField sf = detectStars(l.data(), sw, sh, 0.98f, sp.minPeak, sp.maxStars);
                f.st = sf.stars; f.noise = std::max(sf.noise, 1e-5f); f.bg = sf.bg;
                std::vector<float> hf, fl;
                for (auto& s : f.st) if (!s.sat && hf.size() < 30) { hf.push_back(s.hfr); fl.push_back(s.flux); }
                f.stars = (int)f.st.size();
                f.hfr = hf.empty() ? 3.f : std::max(0.5f, (float)median(hf));
                f.flux = fl.empty() ? 0.f : (float)median(fl);
                f.analysed = true;
                Prog::set(0.15 * ++done / N);
            });
            if (!Prog::ok()) return "ERROR: canceled";
            // reference = frame with the best quality score
            double best = -1;
            for (int i = 0; i < N; i++) {
                double sc = fr[i].stars * (fr[i].flux / fr[i].noise) / (fr[i].hfr * fr[i].hfr);
                if (sc > best) { best = sc; ref = i; }
            }
            if (needReg) {
                Prog::setStage("Registering frames");
                fr[ref].xf = Xf(); fr[ref].xf.ok = true; fr[ref].regOk = true;
                double maxShift = 0.5 * std::min(sw, sh);
                for (int dir : {1, -1}) {
                    Xf prev; prev.ok = true;
                    for (int i = ref + dir; i >= 0 && i < N; i += dir) {
                        Xf t;
                        if (registerStars(fr[ref].st, fr[i].st, prev, maxShift, t)) { fr[i].xf = t; fr[i].regOk = true; prev = t; }
                        else fr[i].regOk = false;
                    }
                }
            } else for (auto& f : fr) { f.regOk = true; f.xf = Xf(); f.xf.ok = true; }
            if (!P.regCache.empty()) writeCache(P.regCache, fr, ref, sp.maxStars);
        }
        Prog::set(0.2);

        // quality, rejection, weights
        std::vector<float> w, sc;
        for (auto& f : fr) w.push_back(1.f / (f.noise * f.noise * f.hfr * f.hfr));
        float medW = (float)median(w);
        { std::vector<float> s; for (auto& f : fr) s.push_back((float)f.stars); sc = s; }
        float medStars = std::max(1.f, (float)median(sc));
        int rejected = 0, failedReg = 0;
        for (int i = 0; i < N; i++) {
            FrameRec& f = fr[i];
            float starFactor = std::min(1.f, f.stars / medStars);
            f.quality = (w[i] / medW) * starFactor * starFactor;
            f.keep = true;
            if (needReg && !f.regOk) { f.keep = false; failedReg++; }
            else if (sp.rejectBad && f.quality < sp.rejectFrac) { f.keep = false; rejected++; }
        }
        std::vector<int> idx;
        double wsum = 0;
        for (int i = 0; i < N; i++) if (fr[i].keep) { idx.push_back(i); wsum += w[i]; }
        if (idx.empty()) return "ERROR: all frames were rejected";
        for (int i : idx) fr[i].weight = (float)clampd(w[i] / (wsum / idx.size()), 0.2, 3.0);

        Image3 result;
        const int passes = sp.method == 2 ? 1 + std::max(1, sp.iterations) : (sp.method == 1 ? 1 : 1);
        double span = 0.7 / passes;
        Prog::setStage("Stacking");
        if (sp.method == 1) {
            medianStack(idx, fr, cal, fb, T, sw, sh, result, 0.2, 0.7);
        } else if (sp.method == 4) {
            Acc a; runPass(MAXP, idx, fr, cal, fb, T, nullptr, nullptr, 0, false, sw, sh, a, 0.2, 0.7);
            result = a.a;
        } else if (sp.method == 2) {
            Acc a; runPass(SUMSQ, idx, fr, cal, fb, T, nullptr, nullptr, 0, false, sw, sh, a, 0.2, span);
            Image3 mu(sw, sh), sg(sw, sh);
            auto finish = [&](const Acc& ac) {
                for (size_t i = 0; i < ac.wt.size(); i++) for (int c = 0; c < 3; c++) {
                    float wt = ac.wt[i];
                    if (wt <= 0) continue;
                    float m = ac.a.d[3 * i + c] / wt;
                    float var = ac.b.d[3 * i + c] / wt - m * m;
                    mu.d[3 * i + c] = m; sg.d[3 * i + c] = std::sqrt(std::max(var, 1e-10f));
                }
            };
            finish(a);
            for (int it = 0; it < std::max(1, sp.iterations); it++) {
                Acc b; runPass(SIGMA, idx, fr, cal, fb, T, &mu, &sg, sp.kappa, false, sw, sh, b, 0.2 + span * (it + 1), span);
                if (!Prog::ok()) return "ERROR: canceled";
                finish(b);
            }
            result = mu;
        } else {  // 0 average, 3 weighted average
            Acc a; runPass(SUM, idx, fr, cal, fb, T, nullptr, nullptr, 0, sp.method == 3, sw, sh, a, 0.2, 0.7);
            result = Image3(sw, sh);
            for (size_t i = 0; i < a.wt.size(); i++) if (a.wt[i] > 0) for (int c = 0; c < 3; c++) result.d[3 * i + c] = a.a.d[3 * i + c] / a.wt[i];
        }
        if (!Prog::ok()) return "ERROR: canceled";

        Prog::setStage("Post-processing");
        std::string n1, n2;
        if (sp.bgExtract) { bgExtract(result, 3, n1); note += n1 + " "; }
        if (sp.colorCal) { colorCalibrate(result, n2); note += n2 + " "; }
        if (sp.denoise > 0) { denoise(result, sp.denoise); note += "denoise " + std::to_string(sp.denoise) + " "; }
        Prog::set(0.95);
        Prog::setStage("Writing files");
        if (!P.outTiff.empty() && !writeTiff16(P.outTiff, result, sp.tiffGain)) return "ERROR: cannot write TIFF";
        if (!P.outPreview.empty() && !writePreview8(P.outPreview, result)) return "ERROR: cannot write preview";
        Prog::set(1.0);

        std::string js = "{\"width\":" + std::to_string(sw) + ",\"height\":" + std::to_string(sh) + ",\"method\":" + std::to_string(sp.method) +
                         ",\"frames\":" + std::to_string(N) + ",\"used\":" + std::to_string(idx.size()) + ",\"rejected\":" + std::to_string(rejected) +
                         ",\"failedReg\":" + std::to_string(failedReg) + ",\"ref\":" + std::to_string(ref) + ",\"cached\":" + (cached ? "true" : "false") +
                         ",\"note\":\"" + note + "\",\"perFrame\":[";
        for (int i = 0; i < N; i++) {
            char b[256];
            snprintf(b, sizeof b, "%s{\"i\":%d,\"keep\":%d,\"reg\":%d,\"q\":%.3f,\"stars\":%d,\"hfr\":%.2f,\"noise\":%.5f,\"inl\":%d,\"rms\":%.3f,\"dx\":%.2f,\"dy\":%.2f}",
                     i ? "," : "", i, fr[i].keep ? 1 : 0, fr[i].regOk ? 1 : 0, fr[i].quality, fr[i].stars, fr[i].hfr, fr[i].noise, fr[i].xf.inl, fr[i].xf.rms, fr[i].xf.tx, fr[i].xf.ty);
            js += b;
        }
        js += "]}";
        return js;
    } catch (const std::exception& e) {
        return std::string("ERROR: ") + e.what();
    }
}

// =====================================================================================
int buildMaster(const std::vector<std::string>& frames, int kind, const std::string& biasMaster, const std::string& outPath,
                const Geom& fb, int threads) {
    (void)threads;
    Prog::reset();
    try {
        if (frames.empty()) return 1;
        DngReader first;
        if (!first.open(frames[0], fb)) return 2;
        const Geom g = first.info().g;
        const size_t n = (size_t)g.W * g.H;
        std::vector<float> sum(n, 0.f), sq(n, 0.f);
        std::vector<uint16_t> raw(n);
        Prog::setStage("Averaging calibration frames");
        const int F = (int)frames.size();
        for (int i = 0; i < F; i++) {
            DngReader rd;
            if (!rd.open(frames[i], fb) || rd.info().g.W != g.W || rd.info().g.H != g.H || !rd.readRows(0, g.H, raw.data())) return 3;
            for (size_t k = 0; k < n; k++) { float v = raw[k]; sum[k] += v; sq[k] += v * v; }
            Prog::set(0.5 * (i + 1) / F);
            if (!Prog::ok()) return 9;
        }
        std::vector<float> mu(n), sg(n);
        for (size_t k = 0; k < n; k++) { mu[k] = sum[k] / F; sg[k] = std::sqrt(std::max(sq[k] / F - mu[k] * mu[k], 1.f)); }
        std::vector<float> out = mu;
        if (F >= 5) {  // kappa-sigma clipped mean rejects cosmic-ray hits and transient hot pixels
            std::fill(sum.begin(), sum.end(), 0.f);
            std::vector<int> cnt(n, 0);
            for (int i = 0; i < F; i++) {
                DngReader rd;
                if (!rd.open(frames[i], fb) || !rd.readRows(0, g.H, raw.data())) return 3;
                for (size_t k = 0; k < n; k++) { float v = raw[k]; if (std::fabs(v - mu[k]) <= 3.f * sg[k]) { sum[k] += v; cnt[k]++; } }
                Prog::set(0.5 + 0.4 * (i + 1) / F);
            }
            for (size_t k = 0; k < n; k++) if (cnt[k] > 0) out[k] = sum[k] / cnt[k];
        }
        if (kind == 2) {  // flat: remove bias, then normalise each CFA colour to a mean gain of 1
            std::vector<float> bias;
            if (!biasMaster.empty() && loadMaster(biasMaster, g.W, g.H, bias)) for (size_t k = 0; k < n; k++) out[k] -= bias[k];
            else for (size_t k = 0; k < n; k++) out[k] -= g.black;
            double s[3] = {0, 0, 0}; double c[3] = {0, 0, 0};
            for (int y = g.H / 5; y < g.H * 4 / 5; y++) for (int x = g.W / 5; x < g.W * 4 / 5; x++) {
                int col = g.pat[(y & 1) * 2 + (x & 1)];
                s[col] += out[(size_t)y * g.W + x]; c[col]++;
            }
            float m[3];
            for (int k = 0; k < 3; k++) m[k] = c[k] > 0 ? (float)(s[k] / c[k]) : 1.f;
            for (int y = 0; y < g.H; y++) for (int x = 0; x < g.W; x++) {
                size_t i = (size_t)y * g.W + x;
                float v = out[i] / std::max(m[g.pat[(y & 1) * 2 + (x & 1)]], 1.f);
                out[i] = (float)clampd(v, 0.05, 5.0);
            }
        }
        if (!saveMaster(outPath, g.W, g.H, kind, out)) return 4;
        Prog::set(1.0);
        return 0;
    } catch (const std::exception&) {
        return 5;
    }
}

}  // namespace astra
