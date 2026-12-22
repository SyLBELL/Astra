#include "dng.h"
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <cstring>

namespace astra {
namespace {
struct TF {
    int fd = -1;
    uint64_t size = 0;
    bool be = false;
    bool rd(uint64_t off, void* b, size_t n) const { return pread(fd, b, n, (off_t)off) == (ssize_t)n; }
    uint16_t u16(const uint8_t* p) const { return be ? (uint16_t)((p[0] << 8) | p[1]) : (uint16_t)((p[1] << 8) | p[0]); }
    uint32_t u32(const uint8_t* p) const {
        return be ? ((uint32_t)p[0] << 24 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 8 | p[3])
                  : ((uint32_t)p[3] << 24 | (uint32_t)p[2] << 16 | (uint32_t)p[1] << 8 | p[0]);
    }
};
int typeSize(int t) {
    switch (t) {
        case 1: case 2: case 6: case 7: return 1;
        case 3: case 8: return 2;
        case 4: case 9: case 11: return 4;
        case 5: case 10: case 12: return 8;
        default: return 0;
    }
}
bool values(const TF& f, const uint8_t* e, std::vector<double>& out) {
    int type = f.u16(e + 2);
    uint32_t cnt = f.u32(e + 4);
    int ts = typeSize(type);
    out.clear();
    if (!ts || cnt == 0 || cnt > 1000000) return false;
    uint64_t bytes = (uint64_t)ts * cnt;
    std::vector<uint8_t> buf(bytes);
    if (bytes <= 4) memcpy(buf.data(), e + 8, bytes);
    else { uint32_t off = f.u32(e + 8); if (!f.rd(off, buf.data(), bytes)) return false; }
    for (uint32_t i = 0; i < cnt; i++) {
        const uint8_t* p = &buf[(size_t)i * ts];
        double v = 0;
        switch (type) {
            case 1: case 2: case 7: v = p[0]; break;
            case 6: v = (int8_t)p[0]; break;
            case 3: v = f.u16(p); break;
            case 8: v = (int16_t)f.u16(p); break;
            case 4: v = f.u32(p); break;
            case 9: v = (int32_t)f.u32(p); break;
            case 5: { double d = f.u32(p + 4); v = d != 0 ? f.u32(p) / d : 0; } break;
            case 10: { double d = (int32_t)f.u32(p + 4); v = d != 0 ? (int32_t)f.u32(p) / d : 0; } break;
            case 11: { uint32_t u = f.u32(p); float fl; memcpy(&fl, &u, 4); v = fl; } break;
            default: v = 0;
        }
        out.push_back(v);
    }
    return true;
}
struct Ifd {
    uint32_t w = 0, h = 0;
    int bits = 0, comp = 1, photo = -1, spp = 1;
    uint32_t rps = 0;
    std::vector<uint64_t> offs;
    std::vector<uint32_t> subs;
    int cfa[4] = {-1, -1, -1, -1};
    float black = -1, white = -1;
    uint32_t next = 0;
};
bool parseIfd(const TF& f, uint64_t off, Ifd& r) {
    uint8_t cb[2];
    if (!f.rd(off, cb, 2)) return false;
    int n = f.u16(cb);
    if (n <= 0 || n > 500) return false;
    std::vector<uint8_t> ent((size_t)n * 12 + 4);
    if (!f.rd(off + 2, ent.data(), ent.size())) return false;
    for (int i = 0; i < n; i++) {
        const uint8_t* e = &ent[(size_t)i * 12];
        int tag = f.u16(e);
        std::vector<double> v;
        if (!values(f, e, v)) continue;
        switch (tag) {
            case 256: r.w = (uint32_t)v[0]; break;
            case 257: r.h = (uint32_t)v[0]; break;
            case 258: r.bits = (int)v[0]; break;
            case 259: r.comp = (int)v[0]; break;
            case 262: r.photo = (int)v[0]; break;
            case 277: r.spp = (int)v[0]; break;
            case 278: r.rps = (uint32_t)v[0]; break;
            case 273: for (double d : v) r.offs.push_back((uint64_t)d); break;
            case 330: for (double d : v) r.subs.push_back((uint32_t)d); break;
            case 33422: if (v.size() >= 4) for (int k = 0; k < 4; k++) r.cfa[k] = (int)v[k]; break;
            case 50714: { double s = 0; for (double d : v) s += d; r.black = (float)(s / v.size()); } break;
            case 50717: r.white = (float)v[0]; break;
            default: break;
        }
    }
    r.next = f.u32(&ent[(size_t)n * 12]);
    return true;
}
}  // namespace

DngReader::~DngReader() { if (fd >= 0) close(fd); }

bool DngReader::open(const std::string& path, const Geom& fb) {
    if (fd >= 0) { close(fd); fd = -1; }
    inf = DngInfo();
    fd = ::open(path.c_str(), O_RDONLY);
    if (fd < 0) { inf.err = "cannot open " + path; return false; }
    struct stat st;
    fstat(fd, &st);
    TF f; f.fd = fd; f.size = (uint64_t)st.st_size;
    std::vector<Ifd> ifds;
    uint8_t h[8];
    if (f.rd(0, h, 8) && ((h[0] == 'I' && h[1] == 'I') || (h[0] == 'M' && h[1] == 'M'))) {
        f.be = h[0] == 'M';
        if (f.u16(h + 2) == 42) {
            uint64_t off = f.u32(h + 4);
            int guard = 0;
            while (off && guard++ < 8) {
                Ifd d;
                if (!parseIfd(f, off, d)) break;
                ifds.push_back(d);
                for (uint32_t s : d.subs) { Ifd sd; if (parseIfd(f, s, sd)) ifds.push_back(sd); }
                off = d.next;
            }
        }
    }
    const Ifd* best = nullptr;
    for (auto& d : ifds) {
        if (d.w == 0 || d.h == 0 || d.bits != 16 || d.comp != 1 || d.offs.empty() || d.spp != 1) continue;
        if (d.photo == 32803) { best = &d; break; }
        if (!best || (uint64_t)d.w * d.h > (uint64_t)best->w * best->h) best = &d;
    }
    inf.g = fb;
    if (best) {
        inf.headerParsed = true;
        inf.g.W = (int)best->w; inf.g.H = (int)best->h;
        inf.stripOff = best->offs;
        inf.rowsPerStrip = best->rps ? best->rps : best->h;
        bool cfaOk = best->cfa[0] >= 0;
        int cfa[4] = {best->cfa[0], best->cfa[1], best->cfa[2], best->cfa[3]};
        float bl = best->black, wl = best->white;
        for (auto& d : ifds) {
            if (!cfaOk && d.cfa[0] >= 0) { cfaOk = true; for (int k = 0; k < 4; k++) cfa[k] = d.cfa[k]; }
            if (bl < 0 && d.black >= 0) bl = d.black;
            if (wl < 0 && d.white >= 0) wl = d.white;
        }
        if (cfaOk) for (int k = 0; k < 4; k++) inf.g.pat[k] = cfa[k] == 0 ? 0 : (cfa[k] == 2 ? 2 : 1);
        if (bl >= 0) inf.g.black = bl;
        if (wl > 0) inf.g.white = wl;
    } else {
        if (fb.W <= 0 || fb.H <= 0) { inf.err = "DNG header not understood and no fallback geometry"; return false; }
        uint64_t bytes = (uint64_t)fb.W * fb.H * 2;
        if (f.size < bytes) { inf.err = "file smaller than the raw frame"; return false; }
        inf.stripOff = {f.size - bytes};  // DngCreator stores the image data last
        inf.rowsPerStrip = (uint32_t)fb.H;
    }
    int W = inf.g.W, H = inf.g.H;
    if (W <= 0 || H <= 0) { inf.err = "bad geometry"; return false; }
    // detect byte order of the samples (do not trust the header: compare against the white level)
    inf.sampleBE = f.be;
    {
        int y0 = H / 2, y1 = std::min(H, y0 + 8);
        std::vector<uint8_t> raw((size_t)(y1 - y0) * W * 2);
        DngInfo tmp = inf;
        // read raw bytes of the sample rows without swapping
        int y = y0; size_t pos = 0;
        bool good = true;
        while (y < y1 && good) {
            uint32_t s = tmp.rowsPerStrip ? (uint32_t)y / tmp.rowsPerStrip : 0;
            if (s >= tmp.stripOff.size()) { good = false; break; }
            uint32_t rowsIn = std::min<uint32_t>((uint32_t)y1 - y, (s + 1) * tmp.rowsPerStrip - y);
            uint64_t o = tmp.stripOff[s] + (uint64_t)(y - s * tmp.rowsPerStrip) * W * 2;
            good = f.rd(o, &raw[pos], (size_t)rowsIn * W * 2);
            pos += (size_t)rowsIn * W * 2; y += rowsIn;
        }
        if (!good) { inf.err = "cannot read sample rows"; return false; }
        double lim = inf.g.white * 1.25;
        size_t nbe = 0, nle = 0, n = raw.size() / 2;
        for (size_t i = 0; i < n; i++) {
            uint16_t be = (uint16_t)((raw[2 * i] << 8) | raw[2 * i + 1]);
            uint16_t le = (uint16_t)((raw[2 * i + 1] << 8) | raw[2 * i]);
            if (be > lim) nbe++;
            if (le > lim) nle++;
        }
        if (nbe != nle) inf.sampleBE = nbe < nle;
    }
    inf.ok = true;
    return true;
}

bool DngReader::readRows(int y0, int y1, uint16_t* out) const {
    if (!inf.ok || y0 < 0 || y1 > inf.g.H || y0 > y1) return false;
    int W = inf.g.W;
    int y = y0;
    uint8_t* dst = reinterpret_cast<uint8_t*>(out);
    while (y < y1) {
        uint32_t s = (uint32_t)y / inf.rowsPerStrip;
        if (s >= inf.stripOff.size()) return false;
        uint32_t rowsIn = std::min<uint32_t>((uint32_t)y1 - y, (s + 1) * inf.rowsPerStrip - y);
        uint64_t o = inf.stripOff[s] + (uint64_t)(y - s * inf.rowsPerStrip) * W * 2;
        size_t n = (size_t)rowsIn * W * 2;
        if (pread(fd, dst, n, (off_t)o) != (ssize_t)n) return false;
        dst += n; y += rowsIn;
    }
    // samples are little-endian on every Android ABI we build; swap when the file is big-endian
    if (inf.sampleBE) {
        size_t total = (size_t)(y1 - y0) * W;
        for (size_t i = 0; i < total; i++) out[i] = (uint16_t)((out[i] >> 8) | (out[i] << 8));
    }
    return true;
}
}  // namespace astra
