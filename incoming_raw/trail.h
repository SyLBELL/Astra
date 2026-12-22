#pragma once
#include <string>
#include <vector>
#include "dng.h"

namespace astra {

struct TrailParams {
    int mode = 0;            // 0 maximum (per channel), 1 lighten by luminance (keeps colour), 2 comet (fading tails)
    float decay = 0.97f;     // comet: weight multiplier per frame step back in time
    bool hotPixel = true;
    bool stabilize = false;  // translate frames against the foreground to cancel tripod drift
    float horizon = 0.7f;    // foreground starts below this fraction of the image height
    int threads = 2;
};

/** Stage 1: streaming stack. Writes the trail image and a mean image (for the foreground) as float files. */
std::string runTrail(const std::vector<std::string>& frames, const std::string& darkMaster, const std::string& outMax,
                     const std::string& outMean, const Geom& fb, const TrailParams& p);

struct FinishParams {
    bool circular = false;
    float poleX = 0, poleY = 0;     // pixel position of the celestial pole (output image coordinates)
    float arcDeg = 5.f;             // rotation covered by the captured trails
    float extendDeg = 90.f;         // target total arc length
    int dir = 1;                    // +1 / -1 rotation direction
    bool fgMask = false;
    float x1 = 0, y1 = 0, x2 = 0, y2 = 0;  // horizon line
    float feather = 20.f;
    bool fgBelow = true;
    bool bgExtract = false;
    float saturation = 1.2f;
    float boost = 1.0f;
};

/** Stage 2 (fast, repeatable): circular extension, foreground blend, enhancement, outputs. */
std::string finishTrail(const std::string& maxPath, const std::string& meanPath, const FinishParams& p,
                        const std::string& outTiff, const std::string& outPreview);

}  // namespace astra
