#include <cstdlib>
#include "cpp/astro.h"
#include <cstdio>
int main(int argc, char** argv) {
    // args: jdStart lat lon
    double jd0 = atof(argv[1]), lat = atof(argv[2]), lon = atof(argv[3]);
    // Sun rise/set, twilights
    double th[] = {-0.833, -6, -12, -18};
    for (double h : th) {
        auto c = astro::crossings(0, 0, 0, lat, lon, jd0, jd0 + 1.0, h);
        for (size_t i = 0; i < c.size(); i += 2) printf("SUN %.1f %.6f %d\n", h, c[i], (int)c[i + 1]);
    }
    auto m = astro::crossings(1, 0, 0, lat, lon, jd0, jd0 + 1.0, -0.5667);
    for (size_t i = 0; i < m.size(); i += 2) printf("MOON %.6f %d\n", m[i], (int)m[i + 1]);
    // positions at several times
    for (int k = 0; k < 6; k++) {
        double jd = jd0 + k * 0.17;
        double a, z, il, pa, ag, el;
        astro::bodyAltAz(0, jd, lat, lon, 0, 0, a, z); printf("SUNPOS %.6f %.4f %.4f\n", jd, a, z);
        astro::bodyAltAz(1, jd, lat, lon, 0, 0, a, z); printf("MOONPOS %.6f %.4f %.4f\n", jd, a, z);
        astro::moonInfo(jd, il, pa, ag, el); printf("MOONINFO %.6f %.5f %.3f\n", jd, il, ag);
        astro::bodyAltAz(2, jd, lat, lon, 266.405, -28.936, a, z); printf("GC %.6f %.4f %.4f\n", jd, a, z);
    }
}
