#include <cstdio>
#include <dirent.h>
#include <algorithm>
#include "cpp/stack.h"
using namespace astra;
static std::vector<std::string> list(const std::string& dir) {
    std::vector<std::string> v; DIR* d = opendir(dir.c_str()); dirent* e;
    while ((e = readdir(d))) { std::string n = e->d_name; if (n.size() > 4 && n.substr(n.size() - 4) == ".dng") v.push_back(dir + "/" + n); }
    closedir(d); std::sort(v.begin(), v.end()); return v;
}
int main() {
    Geom fb; fb.W = 1200; fb.H = 900;
    int r1 = buildMaster(list("/tmp/astra-tests/dng_dark"), 0, "", "/tmp/astra-tests/master_dark.astm", fb, 2);
    int r2 = buildMaster(list("/tmp/astra-tests/dng_flat"), 2, "", "/tmp/astra-tests/master_flat.astm", fb, 2);
    printf("dark %d flat %d\n", r1, r2);
    return r1 || r2;
}
