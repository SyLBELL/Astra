#include <cstdio>
#include <cstdlib>
#include <dirent.h>
#include <algorithm>
#include "cpp/stack.h"
#include "cpp/core.h"
using namespace astra;
int main(int argc, char** argv) {
    std::string dir = argv[1]; int method = atoi(argv[2]); std::string out = argv[3];
    StackPaths P; std::vector<std::string> names;
    DIR* d = opendir(dir.c_str()); dirent* e;
    while ((e = readdir(d))) { std::string n = e->d_name; if (n.size() > 4 && n.substr(n.size() - 4) == ".dng") names.push_back(n); }
    closedir(d); std::sort(names.begin(), names.end());
    for (auto& n : names) P.lights.push_back(dir + "/" + n);
    P.outTiff = out + ".tif"; P.outPreview = out + ".prv"; P.regCache = out + ".reg";
    if (argc > 4) P.dark = argv[4];
    StackParams sp; sp.method = method; sp.threads = 3; sp.bgExtract = argc > 5; sp.colorCal = argc > 5; sp.denoise = argc > 5 ? 1 : 0; sp.minPeak = 0.02f;
    Geom fb; fb.W = 1200; fb.H = 900;
    std::string js = runStack(P, fb, sp);
    FILE* f = fopen((out + ".json").c_str(), "w"); fputs(js.c_str(), f); fclose(f);
    printf("%s\n", js.substr(0, 400).c_str());
    return js.rfind("ERROR", 0) == 0;
}
