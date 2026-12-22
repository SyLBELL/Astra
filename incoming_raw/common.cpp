#include "common.h"
#include <chrono>

namespace astra {
std::atomic<int> Prog::value(0);
std::atomic<bool> Prog::canceled(false);
std::atomic<bool> Prog::paused(false);
static std::mutex g_stageMutex;
static std::string g_stage;

void Prog::setStage(const std::string& s) { std::lock_guard<std::mutex> l(g_stageMutex); g_stage = s; }
std::string Prog::stage() { std::lock_guard<std::mutex> l(g_stageMutex); return g_stage; }
void Prog::reset() { value = 0; canceled = false; paused = false; setStage(""); }
void Prog::set(double frac) { value = (int)(clampd(frac, 0.0, 1.0) * 1000.0); }
bool Prog::ok() {
    while (paused.load() && !canceled.load()) std::this_thread::sleep_for(std::chrono::milliseconds(200));
    return !canceled.load();
}

void parallelFor(int n, int threads, const std::function<void(int, int)>& fn) {
    if (threads <= 1 || n <= 1) {
        for (int i = 0; i < n; i++) { if (!Prog::ok()) return; fn(i, 0); }
        return;
    }
    std::atomic<int> next(0);
    std::exception_ptr err;
    std::mutex em;
    std::vector<std::thread> ts;
    for (int t = 0; t < threads; t++) {
        ts.emplace_back([&, t]() {
            try {
                for (;;) {
                    int i = next.fetch_add(1);
                    if (i >= n) break;
                    if (!Prog::ok()) break;
                    fn(i, t);
                }
            } catch (...) {
                std::lock_guard<std::mutex> l(em);
                if (!err) err = std::current_exception();
                Prog::canceled = true;
            }
        });
    }
    for (auto& th : ts) th.join();
    if (err) std::rethrow_exception(err);
}
}  // namespace astra
