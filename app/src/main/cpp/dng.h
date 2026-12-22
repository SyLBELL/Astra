#pragma once
#include <cstdint>
#include <string>
#include <vector>

namespace astra {

/** Geometry supplied by the app (from Camera2 metadata); used when the DNG header cannot be parsed. */
struct Geom {
    int W = 0, H = 0;
    int pat[4] = {1, 2, 0, 1};  // CFA colours row-major (0=R,1=G,2=B); default GBRG
    float black = 64.f, white = 1023.f;
};

struct DngInfo {
    bool ok = false;
    std::string err;
    Geom g;
    bool headerParsed = false;
    std::vector<uint64_t> stripOff;
    uint32_t rowsPerStrip = 0;
    bool sampleBE = false;
};

/** Reads an uncompressed 16-bit CFA DNG (as written by Android's DngCreator) row by row. */
class DngReader {
public:
    DngReader() {}
    ~DngReader();
    DngReader(const DngReader&) = delete;
    DngReader& operator=(const DngReader&) = delete;
    bool open(const std::string& path, const Geom& fallback);
    const DngInfo& info() const { return inf; }
    /** out must hold (y1-y0)*W samples, native-endian. */
    bool readRows(int y0, int y1, uint16_t* out) const;

private:
    int fd = -1;
    DngInfo inf;
};

}  // namespace astra
