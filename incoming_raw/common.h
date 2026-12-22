#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <exception>
#include <functional>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace astra {

/** Shared progress / cancel / pause state for long native jobs (polled from Kotlin). */
struct Prog {
    static std::atomic<int> value;      // 0..1000
    static std::atomic<bool> canceled;
    static std::atomic<bool> paused;
    static void setStage(const std::string& s);
    static std::string stage();
    static void reset();
    static void set(double frac);
    /** false when canceled; blocks while paused. */
    static bool ok();
};

struct Image3 {
    int w = 0, h = 0;
    std::vector<float> d;  // interleaved RGB
    Image3() {}
    Image3(int W, int H) : w(W), h(H), d((size_t)W * H * 3, 0.f) {}
    float* px(int x, int y) { return &d[((size_t)y * w + x) * 3]; }
    const float* px(int x, int y) const { return &d[((size_t)y * w + x) * 3]; }
    void fill(float v) { std::fill(d.begin(), d.end(), v); }
};

void parallelFor(int n, int threads, const std::function<void(int idx, int tid)>& fn);

inline double clampd(double v, double lo, double hi) { return v < lo ? lo : (v > hi ? hi : v); }

}  // namespace astra
