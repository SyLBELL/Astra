#include <cstdio>
#include <dirent.h>
#include <algorithm>
#include "cpp/trail.h"
using namespace astra;
int main(int argc, char** argv) {
    std::vector<std::string> v; std::string dir = argv[1]; DIR* d = opendir(dir.c_str()); dirent* e;
    while ((e = readdir(d))) { std::string n = e->d_name; if (n.size() > 4 && n.substr(n.size() - 4) == ".dng") v.push_back(dir + "/" + n); }
    closedir(d); std::sort(v.begin(), v.end());
    Geom fb; fb.W = 1200; fb.H = 900;
    TrailParams tp; tp.mode = atoi(argv[2]); tp.stabilize = argc > 4; tp.threads = 3;
    std::string r = runTrail(v, "", "/tmp/astra-tests/t_max.f3", "/tmp/astra-tests/t_mean.f3", fb, tp); printf("%s\n", r.c_str());
    if (r.rfind("ERROR", 0) == 0) return 1;
    FinishParams fp; fp.circular = argc > 3; fp.poleX = 300; fp.poleY = 225; fp.arcDeg = 8; fp.extendDeg = 60; fp.fgMask = argc > 3; fp.x1 = 0; fp.y1 = 330; fp.x2 = 600; fp.y2 = 300; fp.feather = 20;
    std::string finished = finishTrail("/tmp/astra-tests/t_max.f3", "/tmp/astra-tests/t_mean.f3", fp, "/tmp/astra-tests/t_out.tif", "/tmp/astra-tests/t_out.prv");
    printf("%s\n", finished.c_str());
    return finished.rfind("ERROR", 0) == 0;
}
