#pragma once
#include <vector>

namespace astro {
// body: 0 = Sun, 1 = Moon, 2 = fixed equatorial point (ra, dec in degrees, J2000 ~ of date)
double jdFromUnixMs(double ms);
double gmstDeg(double jd);
void sunEq(double jd, double& raDeg, double& decDeg);
/** Geocentric Moon: ecliptic lon/lat (deg), parallax (deg), equatorial ra/dec (deg). */
void moonEcl(double jd, double& lon, double& lat, double& parallax);
void moonEq(double jd, double& raDeg, double& decDeg, double& parallaxDeg);
/** Topocentric altitude / azimuth (azimuth from north, clockwise), degrees. Moon parallax included. */
void bodyAltAz(int body, double jd, double latDeg, double lonDeg, double ra, double dec, double& alt, double& az);
/** illumination 0..1, phase angle deg, age in days, elongation deg */
void moonInfo(double jd, double& illum, double& phaseAngle, double& ageDays, double& elongation);
/** Altitude threshold crossings between jd0 and jd1. Output pairs (jd, dir) with dir=+1 rising, -1 falling. */
std::vector<double> crossings(int body, double ra, double dec, double lat, double lon, double jd0, double jd1,
                              double altDeg, double stepMinutes = 2.0);
}  // namespace astro
