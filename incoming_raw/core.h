#pragma once
#include <string>
#include <vector>
#include "common.h"
#include "dng.h"

namespace astra {

/** Calibration data at raw (Bayer) resolution. Empty vectors mean "not used". */
struct Calib {
    std::vector<float> sub;      // dark (preferred) or bias master in raw DN, subtracted from every light
    std::vector<float> flat;     // per-pixel gain, about 1.0
    std::vector<uint8_t> hot;    // 1 = hot pixel
};

struct Star { float x = 0, y = 0, flux = 0, peak = 0, hfr = 0, sigMaj = 0, sigMin = 0; bool sat = false; };
struct StarField { std::vector<Star> stars; float bg = 0, noise = 0; };

/** Similarity transform: x' = a x - b y + tx, y' = b x + a y + ty. */
struct Xf { double a = 1, b = 0, tx = 0, ty = 0; bool ok = false; int inl = 0; double rms = 0; };
inline void applyXf(const Xf& t, double x, double y, double& ox, double& oy) { ox = t.a * x - t.b * y + t.tx; oy = t.b * x + t.a * y + t.ty; }
/** Renders output rows [outY0,outY1) of the frame mapped by xf (cur->ref) from a source patch whose first row is srcRow0. Invalid = NaN. */
void warpInto(const Image3& src, int srcRow0, const Xf& xf, int outW, int outY0, int outY1, float* out);

bool loadMaster(const std::string& path, int W, int H, std::vector<float>& out);
bool saveMaster(const std::string& path, int W, int H, int kind, const std::vector<float>& d);

/** Calibrated 2x2 "superpixel" RGB rows [sy0,sy1), normalised so (white-black) = 1.0. out has (sy1-sy0)*(W/2)*3 floats. */
bool superRows(const DngReader& rd, const Calib& c, int sy0, int sy1, float* out);
bool superFrame(const DngReader& rd, const Calib& c, Image3& out);

void lumaOf(const Image3& im, std::vector<float>& luma);
StarField detectStars(const float* luma, int w, int h, float satLevel, float minPeakAbove, int maxStars,
                      float sigmaK = 6.f, int radius = 6);

/** Hot pixels: raw samples far above all four same-colour neighbours in most of the sampled frames. */
void detectHotFromFrames(const std::vector<std::string>& paths, const Geom& fb, int samples, std::vector<uint8_t>& hot);
void detectHotFromMaster(const std::vector<float>& dark, int W, int H, float range, std::vector<uint8_t>& hot);

bool writeTiff16(const std::string& path, const Image3& im, float gain);
bool writePreview8(const std::string& path, const Image3& im, bool stretch = true);
/** In-place display stretch (same curve as the preview) producing values in 0..1. */
void stretchInPlace(Image3& im);
bool saveF3(const std::string& path, const Image3& im);
bool loadF3(const std::string& path, Image3& im);

void autoStretch8(const Image3& im, std::vector<uint8_t>& rgb);
void bgExtract(Image3& im, int degree, std::string& note);
void colorCalibrate(Image3& im, std::string& note);
void denoise(Image3& im, int level);

double median(std::vector<float>& v);

}  // namespace astra
