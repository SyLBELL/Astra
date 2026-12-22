#include "astro.h"
#include <cmath>

namespace astro {
static const double D2R = M_PI / 180.0;
static const double R2D = 180.0 / M_PI;
static double norm360(double x) { x = std::fmod(x, 360.0); return x < 0 ? x + 360.0 : x; }

double jdFromUnixMs(double ms) { return ms / 86400000.0 + 2440587.5; }

double gmstDeg(double jd) {
    double T = (jd - 2451545.0) / 36525.0;
    double g = 280.46061837 + 360.98564736629 * (jd - 2451545.0) + 0.000387933 * T * T - T * T * T / 38710000.0;
    return norm360(g);
}

static void sunEcl(double jd, double& lambdaDeg, double& eps) {
    double n = jd - 2451545.0;
    double L = norm360(280.460 + 0.9856474 * n);
    double g = norm360(357.528 + 0.9856003 * n) * D2R;
    lambdaDeg = norm360(L + 1.915 * std::sin(g) + 0.020 * std::sin(2 * g));
    eps = 23.439 - 0.0000004 * n;
}

void sunEq(double jd, double& ra, double& dec) {
    double lam, eps; sunEcl(jd, lam, eps);
    double l = lam * D2R, e = eps * D2R;
    ra = norm360(std::atan2(std::cos(e) * std::sin(l), std::cos(l)) * R2D);
    dec = std::asin(std::sin(e) * std::sin(l)) * R2D;
}

void moonEcl(double jd, double& lon, double& lat, double& par) {
    double T = (jd - 2451545.0) / 36525.0;
    auto s = [&](double a, double b) { return std::sin((a + b * T) * D2R); };
    auto c = [&](double a, double b) { return std::cos((a + b * T) * D2R); };
    lon = 218.32 + 481267.881 * T + 6.29 * s(135.0, 477198.87) - 1.27 * s(259.3, -413335.36) + 0.66 * s(235.7, 890534.22) +
          0.21 * s(269.9, 954397.74) - 0.19 * s(357.5, 35999.05) - 0.11 * s(186.5, 966404.03);
    lat = 5.13 * s(93.3, 483202.02) + 0.28 * s(228.2, 960400.89) - 0.28 * s(318.3, 6003.15) - 0.17 * s(217.6, -407332.21);
    par = 0.9508 + 0.0518 * c(135.0, 477198.87) + 0.0095 * c(259.3, -413335.36) + 0.0078 * c(235.7, 890534.22) +
          0.0028 * c(269.9, 954397.74);
    lon = norm360(lon);
}

void moonEq(double jd, double& ra, double& dec, double& par) {
    double lon, lat; moonEcl(jd, lon, lat, par);
    double l = lon * D2R, b = lat * D2R, e = (23.439 - 0.0000004 * (jd - 2451545.0)) * D2R;
    double x = std::cos(b) * std::cos(l);
    double y = std::cos(e) * std::cos(b) * std::sin(l) - std::sin(e) * std::sin(b);
    double z = std::sin(e) * std::cos(b) * std::sin(l) + std::cos(e) * std::sin(b);
    ra = norm360(std::atan2(y, x) * R2D);
    dec = std::asin(z) * R2D;
}

void bodyAltAz(int body, double jd, double lat, double lon, double ra, double dec, double& alt, double& az) {
    double par = 0;
    if (body == 0) sunEq(jd, ra, dec);
    else if (body == 1) moonEq(jd, ra, dec, par);
    else {  // fixed J2000 point: precess to the date
        double yrs = (jd - 2451545.0) / 365.25;
        double a = ra * D2R, d = dec * D2R;
        double dRa = (0.012811 + 0.005568 * std::sin(a) * std::tan(d)) * yrs;
        double dDec = 0.005568 * std::cos(a) * yrs;
        ra += dRa; dec += dDec;
    }
    double lst = norm360(gmstDeg(jd) + lon);
    double H = (lst - ra) * D2R, d = dec * D2R, la = lat * D2R;
    double sa = std::sin(la) * std::sin(d) + std::cos(la) * std::cos(d) * std::cos(H);
    double a = std::asin(sa < -1 ? -1 : (sa > 1 ? 1 : sa));
    az = norm360(std::atan2(-std::cos(d) * std::sin(H), std::sin(d) * std::cos(la) - std::cos(d) * std::sin(la) * std::cos(H)) * R2D);
    alt = a * R2D;
    if (body == 1) alt -= par * std::cos(a);  // parallax in altitude (deg)
}

void moonInfo(double jd, double& illum, double& phaseAngle, double& age, double& elong) {
    double lon, lat, par; moonEcl(jd, lon, lat, par);
    double sl, eps; sunEcl(jd, sl, eps);
    double cosPsi = std::cos(lat * D2R) * std::cos((lon - sl) * D2R);
    cosPsi = cosPsi < -1 ? -1 : (cosPsi > 1 ? 1 : cosPsi);
    elong = std::acos(cosPsi) * R2D;
    phaseAngle = 180.0 - elong;
    illum = (1.0 - cosPsi) / 2.0;
    age = norm360(lon - sl) / 360.0 * 29.530588;
}

std::vector<double> crossings(int body, double ra, double dec, double lat, double lon, double jd0, double jd1,
                              double altDeg, double stepMin) {
    std::vector<double> out;
    double step = stepMin / 1440.0;
    auto f = [&](double jd) { double a, z; bodyAltAz(body, jd, lat, lon, ra, dec, a, z); return a - altDeg; };
    double t = jd0, v = f(t);
    while (t < jd1) {
        double t2 = std::min(t + step, jd1), v2 = f(t2);
        if ((v < 0 && v2 >= 0) || (v >= 0 && v2 < 0)) {
            double lo = t, hi = t2, flo = v;
            for (int i = 0; i < 40; i++) {
                double mid = 0.5 * (lo + hi), fm = f(mid);
                if ((flo < 0) == (fm < 0)) { lo = mid; flo = fm; } else hi = mid;
            }
            out.push_back(0.5 * (lo + hi));
            out.push_back(v < 0 ? 1.0 : -1.0);
        }
        t = t2; v = v2;
    }
    return out;
}
}  // namespace astro
