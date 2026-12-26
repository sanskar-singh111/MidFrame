// Test bench for the MidFrame engine. Works on raw RGBA frames so any video can
// be piped through it with ffmpeg.
//
//   midframe scene <id> <w> <h> <fps> <frames> <hud 0|1>   > truth.rgba
//   midframe interp <w> <h> [t]          < real.rgba       > generated.rgba
//
// interp writes one new frame for every pair of neighbouring input frames, and
// one line of statistics per frame to stderr.
#include <EGL/egl.h>
#include <EGL/eglext.h>

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>

#include "../engine/engine.h"

#ifndef MIDFRAME_ROOT
#define MIDFRAME_ROOT "."
#endif

static std::string readFile(const std::string& path) {
    std::ifstream f(path);
    std::stringstream s;
    s << f.rdbuf();
    return s.str();
}

static bool openContext() {
    auto getDisplay = reinterpret_cast<PFNEGLGETPLATFORMDISPLAYEXTPROC>(
        eglGetProcAddress("eglGetPlatformDisplayEXT"));
    if (!getDisplay) return false;
    EGLDisplay d = getDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr);
    if (!eglInitialize(d, nullptr, nullptr)) return false;
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, 0, EGL_NONE};
    EGLConfig cfg;
    EGLint n = 0;
    eglChooseConfig(d, want, &cfg, 1, &n);
    if (n < 1) return false;
    const EGLint ver[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 1, EGL_NONE};
    EGLContext c = eglCreateContext(d, cfg, EGL_NO_CONTEXT, ver);
    return c != EGL_NO_CONTEXT && eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, c);
}

static GLuint newTexture(int w, int h) {
    GLuint t;
    glGenTextures(1, &t);
    glBindTexture(GL_TEXTURE_2D, t);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
    return t;
}

static bool writeTexture(GLuint tex, int w, int h, std::vector<unsigned char>& buf) {
    static GLuint fbo = 0;
    if (!fbo) glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    buf.resize(size_t(w) * h * 4);
    glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf.data());
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    return fwrite(buf.data(), 1, buf.size(), stdout) == buf.size();
}

static int runScene(char** a) {
    const int id = atoi(a[0]), w = atoi(a[1]), h = atoi(a[2]), n = atoi(a[4]), hud = atoi(a[5]);
    const double fps = atof(a[3]);
    const std::string src = readFile(MIDFRAME_ROOT "/bench/shaders/scene.comp");
    const char* text = src.c_str();
    const GLuint prog = glCreateShaderProgramv(GL_COMPUTE_SHADER, 1, &text);
    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[2048];
        glGetProgramInfoLog(prog, sizeof log, nullptr, log);
        fprintf(stderr, "scene.comp: %s\n", log);
        return 1;
    }
    const GLuint tex = newTexture(w, h);
    std::vector<unsigned char> buf;
    for (int i = 0; i < n; i++) {
        glUseProgram(prog);
        glUniform1f(0, float(i / fps));
        glUniform1i(1, id);
        glUniform1i(2, hud);
        glBindImageTexture(0, tex, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA8);
        glDispatchCompute(GLuint(w + 7) / 8, GLuint(h + 7) / 8, 1);
        glMemoryBarrier(GL_FRAMEBUFFER_BARRIER_BIT);
        if (!writeTexture(tex, w, h, buf)) return 1;
    }
    return 0;
}

static int runInterp(int argc, char** a) {
    midframe::Config cfg;
    cfg.width = atoi(a[0]);
    cfg.height = atoi(a[1]);
    const float t = argc > 2 ? float(atof(a[2])) : 0.5f;
    // Overrides for tuning, e.g. MF_SMOOTH=0.002
    if (const char* v = getenv("MF_SMOOTH")) cfg.smoothness = float(atof(v));
    if (const char* v = getenv("MF_ZERO")) cfg.zeroBias = float(atof(v));
    if (const char* v = getenv("MF_CUT")) cfg.cutFraction = float(atof(v));
    if (const char* v = getenv("MF_HUD")) cfg.hudLock = atoi(v) != 0;

    midframe::Engine engine;
    auto load = [](const std::string& name) { return readFile(MIDFRAME_ROOT "/engine/shaders/" + name); };
    if (!engine.init(load, cfg)) {
        fprintf(stderr, "engine: %s\n", engine.error().c_str());
        return 1;
    }
    const GLuint tex = newTexture(cfg.width, cfg.height);
    std::vector<unsigned char> in(size_t(cfg.width) * cfg.height * 4), out;
    for (int i = 0; fread(in.data(), 1, in.size(), stdin) == in.size(); i++) {
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, cfg.width, cfg.height, GL_RGBA, GL_UNSIGNED_BYTE, in.data());
        glFinish();
        const auto start = std::chrono::steady_clock::now();
        engine.pushFrame(tex);
        if (i == 0) continue;
        const midframe::Result r = engine.generate(t);
        glFinish();
        const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count();
        const midframe::Stats s = engine.readStats();
        fprintf(stderr, "pair %d bad %u/%u cut %d ms %.1f changed %.3f\n", i, s.badBlocks, s.totalBlocks, s.sceneCut, ms, s.changed);
        if (!writeTexture(r.texture, cfg.width, cfg.height, out)) return 1;
    }
    if (GLenum e = glGetError()) {
        fprintf(stderr, "OpenGL error 0x%x\n", e);
        return 1;
    }
    return 0;
}

int main(int argc, char** argv) {
    const std::string cmd = argc > 1 ? argv[1] : "";
    if (!((cmd == "scene" && argc == 8) || (cmd == "interp" && (argc == 4 || argc == 5)))) {
        fprintf(stderr, "usage: midframe scene <id 0-4> <w> <h> <fps> <frames> <hud 0|1> > out.rgba\n"
                        "       midframe interp <w> <h> [t] < in.rgba > out.rgba\n");
        return 2;
    }
    if (!openContext()) {
        fprintf(stderr, "no OpenGL ES 3.1 context (needs EGL surfaceless, e.g. Mesa on Linux)\n");
        return 1;
    }
    return cmd == "scene" ? runScene(argv + 2) : runInterp(argc - 2, argv + 2);
}
