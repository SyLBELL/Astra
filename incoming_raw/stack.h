#pragma once
#include <string>
#include <vector>
#include "dng.h"

namespace astra {

struct StackParams {
    int method = 0;          // 0 average, 1 median, 2 sigma clipping, 3 weighted average, 4 maximum
    float kappa = 3.f;       // sigma clipping threshold
    int iterations = 1;      // sigma clipping refinement passes
    bool align = true;
    bool rejectBad = true;
    bool hotPixel = true;
    bool bgExtract = false;
    bool colorCal = false;
    int denoise = 0;         // 0..3
    int threads = 2;
    float rejectFrac = 0.4f; // frames below this fraction of the median quality are dropped
    int maxStars = 150;
    float minPeak = 0.01f;   // minimum star peak above the background (fraction of full range)
    float tiffGain = 1.f;
};

struct StackPaths {
    std::vector<std::string> lights;
    std::string dark, flat, bias;       // master files (may be empty)
    std::string regCache;               // cache of registration results (may be empty)
    std::string outTiff, outPreview;
};

/** Returns a JSON report, or a string starting with "ERROR:". */
std::string runStack(const StackPaths& p, const Geom& fb, const StackParams& sp);

/** kind: 0 dark, 1 bias, 2 flat. biasMaster (optional) is subtracted from flats. Returns 0 on success. */
int buildMaster(const std::vector<std::string>& frames, int kind, const std::string& biasMaster,
                const std::string& outPath, const Geom& fb, int threads);

}  // namespace astra
