#include "dng.h"
#include <libraw/libraw.h>
#include <opencv2/core.hpp>
#include <opencv2/core/ocl.hpp>
#include <opencv2/imgproc.hpp>
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <vector>

using Clock=std::chrono::steady_clock;
template<class F> static double median_ms(F fn) {
    fn();
    std::vector<double> t;
    for(int i=0;i<5;i++) {
        auto start=Clock::now(); fn();
        t.push_back(std::chrono::duration<double,std::milli>(Clock::now()-start).count());
    }
    std::sort(t.begin(),t.end()); return t[2];
}
static bool read_astra(const char* path,std::vector<uint16_t>& out) {
    astra::DngReader rd; astra::Geom fallback;
    if(!rd.open(path,fallback)) return false;
    const auto& g=rd.info().g;
    if(!rd.info().headerParsed || g.W!=4000 || g.H!=3000) return false;
    out.resize(size_t(g.W)*g.H);
    return rd.readRows(0,g.H,out.data());
}
static bool read_raw(const char* path,std::vector<uint16_t>& out) {
    LibRaw raw;
    if(raw.open_file(path)!=LIBRAW_SUCCESS || raw.unpack()!=LIBRAW_SUCCESS) return false;
    const auto& s=raw.imgdata.sizes;
    auto* data=raw.imgdata.rawdata.raw_image;
    if(!data || s.width!=4000 || s.height!=3000) return false;
    out.resize(size_t(s.width)*s.height);
    for(int y=0;y<s.height;y++)
        std::memcpy(out.data()+size_t(y)*s.width,data+size_t(y+s.top_margin)*s.raw_width+s.left_margin,s.width*sizeof(uint16_t));
    return true;
}
int main(int argc,char** argv) {
    if(argc<2) { std::fprintf(stderr,"Pass DNG paths\n"); return 2; }
    std::printf("opencv=%s libraw=%s\n",CV_VERSION,LibRaw::version());
    bool ok=true;
    for(int i=1;i<argc;i++) {
        std::vector<uint16_t> a,b;
        if(!read_astra(argv[i],a) || !read_raw(argv[i],b)) {
            std::fprintf(stderr,"Decode failed: %d\n",i); ok=false; continue;
        }
        size_t different=0;
        if(a.size()!=b.size()) { ok=false; continue; }
        for(size_t k=0;k<a.size();k++) different+=a[k]!=b[k];
        bool good=true;
        double astra=median_ms([&]{good=read_astra(argv[i],a)&&good;});
        double libraw=median_ms([&]{good=read_raw(argv[i],b)&&good;});
        std::printf("file=%d samples=%zu different=%zu astra_ms=%.2f libraw_ms=%.2f\n",i,a.size(),different,astra,libraw);
        ok=ok && good && different==0;
    }
    cv::setNumThreads(4);
    constexpr int w=2000,h=1500;
    cv::Mat src(h,w,CV_32FC4),dst;
    for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
        auto& v=src.at<cv::Vec4f>(y,x);
        for(int c=0;c<4;c++) {
            size_t i=(size_t(y)*w+x)*4+c;
            v[c]=float((i*37u+(i>>8)*13u)%1024u)/1023.f;
        }
    }
    double coeff[]={1,0,2.3,0,1,1.7}; cv::Mat m(2,3,CV_64F,coeff);
    double cpu=median_ms([&]{cv::warpAffine(src,dst,m,{w,h},cv::INTER_LINEAR,cv::BORDER_REPLICATE);});
    bool have=cv::ocl::haveOpenCL();
    cv::ocl::setUseOpenCL(true);
    bool enabled=cv::ocl::useOpenCL();
    std::printf("opencv_cpu_warp_4_threads_ms=%.2f opencl_available=%d enabled=%d\n",cpu,have,enabled);
    if(enabled) {
        cv::UMat u=src.getUMat(cv::ACCESS_READ),v;
        cv::ocl::finish();
        double resident=median_ms([&]{cv::warpAffine(u,v,m,{w,h},cv::INTER_LINEAR,cv::BORDER_REPLICATE); cv::ocl::finish();});
        double transfer=median_ms([&]{
            cv::UMat in,out; src.copyTo(in);
            cv::warpAffine(in,out,m,{w,h},cv::INTER_LINEAR,cv::BORDER_REPLICATE);
            cv::Mat back=out.getMat(cv::ACCESS_READ); back.copyTo(dst);
        });
        std::printf("opencv_umat_resident_ms=%.2f transfer_ms=%.2f\n",resident,transfer);
    }
    return ok?0:1;
}
