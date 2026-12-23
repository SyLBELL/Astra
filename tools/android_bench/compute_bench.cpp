#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <thread>
#include <vector>

constexpr int W = 2000, H = 1500, C = 4, REPS = 5;
using Clock = std::chrono::steady_clock;
using Buffer = std::vector<float>;

static double elapsed(Clock::time_point start) {
    return std::chrono::duration<double, std::milli>(Clock::now() - start).count();
}
template<class F> static double median_ms(F fn) {
    fn();
    std::vector<double> times;
    for (int i = 0; i < REPS; ++i) {
        auto t = Clock::now();
        fn();
        times.push_back(elapsed(t));
    }
    std::sort(times.begin(), times.end());
    return times[times.size()/2];
}

static void cpu_rows(const Buffer& in, Buffer& out, int y0, int y1) {
    for (int y = y0; y < y1; ++y) for (int x = 0; x < W; ++x) {
        float sx = std::clamp(x - 2.3f, 0.f, float(W-1));
        float sy = std::clamp(y - 1.7f, 0.f, float(H-1));
        int ix = int(sx), iy = int(sy);
        int jx = std::min(ix+1, W-1), jy = std::min(iy+1, H-1);
        float fx = sx-ix, fy = sy-iy;
        for (int c = 0; c < C; ++c) {
            float a = in[(iy*W+ix)*C+c] * (1-fx) + in[(iy*W+jx)*C+c] * fx;
            float b = in[(jy*W+ix)*C+c] * (1-fx) + in[(jy*W+jx)*C+c] * fx;
            out[(y*W+x)*C+c] = a*(1-fy) + b*fy;
        }
    }
}
static void cpu_warp(const Buffer& in, Buffer& out, int threads) {
    if (threads == 1) { cpu_rows(in, out, 0, H); return; }
    std::vector<std::thread> workers;
    for (int i = 0; i < threads; ++i)
        workers.emplace_back(cpu_rows, std::cref(in), std::ref(out), H*i/threads, H*(i+1)/threads);
    for (auto& worker : workers) worker.join();
}

static const char* shader = R"GLSL(#version 310 es
precision highp float;
precision highp int;
layout(local_size_x=16, local_size_y=16) in;
layout(std430, binding=0) readonly buffer InputData { vec4 src[]; };
layout(std430, binding=1) writeonly buffer OutputData { vec4 dst[]; };
const int w=2000, h=1500;
void main() {
    ivec2 p=ivec2(gl_GlobalInvocationID.xy);
    if (p.x>=w || p.y>=h) return;
    vec2 s=clamp(vec2(p)-vec2(2.3,1.7),vec2(0),vec2(w-1,h-1));
    ivec2 a=ivec2(s), b=min(a+ivec2(1),ivec2(w-1,h-1));
    vec2 f=s-vec2(a);
    vec4 top=mix(src[a.y*w+a.x],src[a.y*w+b.x],f.x);
    vec4 bot=mix(src[b.y*w+a.x],src[b.y*w+b.x],f.x);
    dst[p.y*w+p.x]=mix(top,bot,f.y);
}
)GLSL";

static GLuint program() {
    GLuint s=glCreateShader(GL_COMPUTE_SHADER);
    glShaderSource(s, 1, &shader, nullptr);
    glCompileShader(s);
    GLint ok=0; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[4096]={}; glGetShaderInfoLog(s,sizeof(log),nullptr,log);
        std::fprintf(stderr,"Shader compile: %s\n",log); glDeleteShader(s); return 0;
    }
    GLuint p=glCreateProgram(); glAttachShader(p,s); glLinkProgram(p); glDeleteShader(s);
    glGetProgramiv(p,GL_LINK_STATUS,&ok);
    if (!ok) {
        char log[4096]={}; glGetProgramInfoLog(p,sizeof(log),nullptr,log);
        std::fprintf(stderr,"Program link: %s\n",log); glDeleteProgram(p); return 0;
    }
    return p;
}

int main() {
    EGLDisplay display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLint major=0,minor=0;
    if (display==EGL_NO_DISPLAY || !eglInitialize(display,&major,&minor)) {
        std::fprintf(stderr,"EGL initialization failed: 0x%x\n",eglGetError()); return 1;
    }
    EGLint attrs[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT_KHR,
                    EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_NONE};
    EGLConfig config; EGLint count=0;
    if (!eglChooseConfig(display,attrs,&config,1,&count) || count<1) {
        std::fprintf(stderr,"No EGL config\n"); return 1;
    }
    eglBindAPI(EGL_OPENGL_ES_API);
    EGLint ctxattrs[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
    EGLContext ctx=eglCreateContext(display,config,EGL_NO_CONTEXT,ctxattrs);
    EGLint surfattrs[]={EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE};
    EGLSurface surf=eglCreatePbufferSurface(display,config,surfattrs);
    if (ctx==EGL_NO_CONTEXT || surf==EGL_NO_SURFACE || !eglMakeCurrent(display,surf,surf,ctx)) {
        std::fprintf(stderr,"EGL context failed: 0x%x\n",eglGetError()); return 1;
    }
    std::printf("renderer=%s\nversion=%s\n",glGetString(GL_RENDERER),glGetString(GL_VERSION));
    GLuint prog=program();
    if (!prog) return 1;
    GLint64 maxBlock=0; glGetInteger64v(GL_MAX_SHADER_STORAGE_BLOCK_SIZE,&maxBlock);
    const size_t bytes=size_t(W)*H*C*sizeof(float);
    std::printf("bytes_per_buffer=%zu max_ssbo=%lld\n",bytes,(long long)maxBlock);
    if (maxBlock < (GLint64)bytes) { std::fprintf(stderr,"SSBO limit too small\n"); return 1; }
    Buffer input(size_t(W)*H*C), reference(input.size()), output(input.size());
    for (size_t i=0;i<input.size();++i) input[i]=float((i*37u+(i>>8)*13u)%1024u)/1023.f;
    double cpu1=median_ms([&]{cpu_warp(input,reference,1);});
    double cpu4=median_ms([&]{cpu_warp(input,output,4);});
    GLuint buffers[2]; glGenBuffers(2,buffers);
    glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[0]);
    glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,input.data(),GL_STATIC_DRAW);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,buffers[0]);
    glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[1]);
    glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,nullptr,GL_DYNAMIC_READ);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,buffers[1]);
    glUseProgram(prog);
    auto dispatch=[&] {
        glDispatchCompute((W+15)/16,(H+15)/16,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT | GL_BUFFER_UPDATE_BARRIER_BIT);
        glFinish();
    };
    auto readback=[&] {
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[1]);
        void* p=glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,bytes,GL_MAP_READ_BIT);
        if (!p) { std::fprintf(stderr,"Map failed: 0x%x\n",glGetError()); std::exit(2); }
        std::memcpy(output.data(),p,bytes);
        if (!glUnmapBuffer(GL_SHADER_STORAGE_BUFFER)) { std::fprintf(stderr,"Unmap failed\n"); std::exit(2); }
    };
    double resident=median_ms(dispatch);
    double transfer=median_ms([&] {
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[0]);
        glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,bytes,input.data());
        dispatch(); readback();
    });
    float maxDiff=0; double sum=0;
    for (size_t i=0;i<output.size();++i) {
        float d=std::fabs(reference[i]-output[i]);
        maxDiff=std::max(maxDiff,d); sum+=d;
    }
    GLenum err=glGetError();
    std::printf("cpu_1_thread_ms=%.2f\ncpu_4_threads_ms=%.2f\ngpu_resident_ms=%.2f\ngpu_transfer_inclusive_ms=%.2f\nmax_abs_diff=%.8f\nmean_abs_diff=%.10f\ngl_error=0x%x\n",
                cpu1,cpu4,resident,transfer,maxDiff,sum/output.size(),err);
    glDeleteBuffers(2,buffers); glDeleteProgram(prog);
    eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
    eglDestroySurface(display,surf); eglDestroyContext(display,ctx); eglTerminate(display);
    return err!=GL_NO_ERROR || maxDiff>0.001f;
}
