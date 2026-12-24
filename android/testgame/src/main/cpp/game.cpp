// A small game stand-in: 60 frames per second, things that move, a still HUD, and the
// frame number as blocks. Logs when each frame really reached the screen.
// In gate mode it draws a different frame for every refresh instead, to see if the phone
// shows 120 per second when the game itself delivers them.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/choreographer.h>
#include <android/log.h>
#include <android/looper.h>
#include <android/native_window_jni.h>
#include <jni.h>

#include <atomic>
#include <cmath>
#include <cstdio>
#include <deque>
#include <string>
#include <thread>

#include "frame_code.h"

namespace {

const char* kQuadVertex = R"(#version 300 es
uniform vec4 uRect;  // left, top, width, height, as fractions of the screen
out highp vec2 vUv;
void main() {
    vec2 p = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    vUv = p;
    vec2 at = uRect.xy + p * uRect.zw;
    gl_Position = vec4(at.x * 2.0 - 1.0, 1.0 - at.y * 2.0, 0.0, 1.0);
}
)";
const char* kColorFragment = R"(#version 300 es
precision mediump float;
uniform vec4 uColor;
out vec4 oColor;
void main() { oColor = uColor; }
)";
// Walls and a floor that turn and move past, with some detail to follow.
const char* kWorldFragment = R"(#version 300 es
precision highp float;
uniform float uTime;
in vec2 vUv;
out vec4 oColor;
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
void main() {
    float turn = 1.2 * sin(uTime * 0.7);
    vec2 p = vec2((vUv.x - 0.5) * 2.2, vUv.y - 0.45);
    vec3 c;
    if (p.y > 0.0) {
        float far = 0.35 / (p.y + 0.02);
        vec2 g = vec2(p.x * far + turn * 2.0, far + uTime * 1.5);
        float check = mod(floor(g.x * 2.0) + floor(g.y * 2.0), 2.0);
        c = mix(vec3(0.22, 0.20, 0.18), vec3(0.42, 0.38, 0.32), check) * (0.8 + 0.4 * hash(floor(g * 8.0)));
        c = mix(vec3(0.35, 0.40, 0.48), c, clamp(1.5 / far, 0.0, 1.0));
    } else {
        vec2 g = vec2(p.x + turn, p.y) * 6.0;
        float brick = step(0.08, fract(g.x + 0.5 * mod(floor(g.y * 2.0), 2.0))) * step(0.12, fract(g.y * 2.0));
        c = mix(vec3(0.25), vec3(0.50, 0.42, 0.38) * (0.7 + 0.5 * hash(floor(g * vec2(1.0, 2.0)))), brick);
    }
    oColor = vec4(c, 1.0);
}
)";

// Puts the picture the game drew into its own texture on the screen.
const char* kCopyFragment = R"(#version 300 es
precision highp float;
uniform sampler2D uTex;
in vec2 vUv;
out vec4 oColor;
void main() { oColor = vec4(texture(uTex, vec2(vUv.x, 1.0 - vUv.y)).rgb, 1.0); }
)";

struct Counts { std::atomic<int> tap{0}, swipe{0}, two{0}; } counts;

struct Game {
    ANativeWindow* window;
    std::string logPath;
    bool gate = false;
    std::atomic<bool> stop{false};
    std::thread thread;

    EGLDisplay display = EGL_NO_DISPLAY;
    EGLSurface surface = EGL_NO_SURFACE;
    GLuint color = 0, world = 0, vao = 0;
    // Gate mode: the game draws 720 lines into this texture, as it will with MidFrame.
    static constexpr int kLines = 720;
    GLuint copy = 0, texture = 0, fbo = 0;
    int w = 0, h = 0;
    PFNEGLGETNEXTFRAMEIDANDROIDPROC nextFrameId = nullptr;
    PFNEGLGETFRAMETIMESTAMPSANDROIDPROC frameTimes = nullptr;
    AChoreographer* choreographer = nullptr;
    FILE* log = nullptr;
    int64_t firstNs = 0, lastNs = 0, countFrom = 0;
    int refreshes = 0;
    // Goes on after a pause, so a number never comes twice in one log.
    static inline uint32_t frame = 0;
    struct Sent { uint32_t frame; EGLuint64KHR id; };
    std::deque<Sent> sent;

    static GLuint program(const char* fragment) {
        GLuint p = glCreateProgram();
        for (auto [kind, text] : {std::pair{GL_VERTEX_SHADER, kQuadVertex}, std::pair{GL_FRAGMENT_SHADER, fragment}}) {
            GLuint s = glCreateShader(GLenum(kind));
            glShaderSource(s, 1, &text, nullptr);
            glCompileShader(s);
            glAttachShader(p, s);
            glDeleteShader(s);
        }
        glLinkProgram(p);
        GLint ok = 0;
        glGetProgramiv(p, GL_LINK_STATUS, &ok);
        if (!ok) __android_log_print(ANDROID_LOG_ERROR, "TestGame", "shader does not link");
        return p;
    }

    void rect(float x, float y, float w, float h, float r, float g, float b) const {
        glUniform4f(glGetUniformLocation(color, "uRect"), x, y, w, h);
        glUniform4f(glGetUniformLocation(color, "uColor"), r, g, b, 1);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    // Seven bars per digit, like an old clock.
    void number(int value, int digits, float x, float y, float h) const {
        static const int bars[10] = {0x77, 0x24, 0x5D, 0x6D, 0x2E, 0x6B, 0x7B, 0x25, 0x7F, 0x6F};
        const float w = h * 0.25f, t = h * 0.12f, tx = t * 0.5f;
        for (int i = digits - 1; i >= 0; i--, value /= 10) {
            const float l = x + float(i) * w * 1.5f;
            const int b = bars[value % 10];
            if (b & 1) rect(l, y, w, t, 1, 1, 1);
            if (b & 2) rect(l, y, tx, h / 2, 1, 1, 1);
            if (b & 4) rect(l + w - tx, y, tx, h / 2, 1, 1, 1);
            if (b & 8) rect(l, y + h / 2 - t / 2, w, t, 1, 1, 1);
            if (b & 16) rect(l, y + h / 2, tx, h / 2, 1, 1, 1);
            if (b & 32) rect(l + w - tx, y + h / 2, tx, h / 2, 1, 1, 1);
            if (b & 64) rect(l, y + h - t, w, t, 1, 1, 1);
        }
    }

    void makeTexture() {
        h = kLines;
        w = (ANativeWindow_getWidth(window) * h / ANativeWindow_getHeight(window) + 1) / 2 * 2;
        copy = program(kCopyFragment);
        glGenTextures(1, &texture);
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
    }

    // The game's picture at time t: straight to the screen, or by way of the texture.
    void drawFrame(float t) const {
        const int sw = ANativeWindow_getWidth(window), sh = ANativeWindow_getHeight(window);
        if (!gate) return draw(t, sw, sh);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        draw(t, w, h);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, sw, sh);
        glUseProgram(copy);
        glUniform4f(glGetUniformLocation(copy, "uRect"), 0, 0, 1, 1);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void draw(float t, int width, int height) const {
        glViewport(0, 0, width, height);
        glUseProgram(world);
        glUniform4f(glGetUniformLocation(world, "uRect"), 0, 0, 1, 1);
        glUniform1f(glGetUniformLocation(world, "uTime"), t);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

        glUseProgram(color);
        for (int i = 0; i < 24; i++) {  // moving targets
            const float k = float(i), x = 0.5f + 0.46f * std::sin(t * (0.5f + 0.07f * k) + k * 1.7f);
            const float y = 0.45f + 0.28f * std::sin(t * (0.8f + 0.05f * k) + k);
            const float s = 0.02f + 0.002f * k;
            rect(x, y, s, s * 2, 0.75f, 0.2f + 0.02f * k, 0.15f);
            rect(x + s * 0.3f, y + s * 0.4f, s * 0.4f, s * 0.5f, 0.95f, 0.85f, 0.6f);
        }
        // HUD: a map, bars, and one counter each for taps, swipes and two-finger touches.
        rect(0.06f, 0.12f, 0.10f, 0.20f, 0.1f, 0.12f, 0.15f);
        rect(0.10f, 0.20f, 0.01f, 0.02f, 0.9f, 0.8f, 0.2f);
        rect(0.06f, 0.80f, 0.20f, 0.03f, 0.2f, 0.2f, 0.2f);
        rect(0.06f, 0.80f, 0.14f, 0.03f, 0.8f, 0.3f, 0.2f);
        const int shown[3] = {counts.tap, counts.swipe, counts.two};
        for (int i = 0; i < 3; i++) {
            const float y = 0.14f + 0.16f * float(i);
            rect(0.78f, y - 0.02f, 0.18f, 0.14f, 0.1f, 0.12f, 0.15f);
            for (int dot = 0; dot <= i; dot++) rect(0.79f + 0.012f * float(dot), y + 0.04f, 0.008f, 0.016f, 0.9f, 0.8f, 0.2f);
            number(shown[i], 3, 0.84f, y, 0.10f);
        }
        // The frame number, on a black strip so the first and last block have an edge.
        using namespace frame_code;
        rect(kLeft - 0.01f, kTop - 0.01f, kWidth + 0.02f, kHeight + 0.02f, 0, 0, 0);
        const uint32_t bits = encode(frame);
        for (int i = 0; i < kBlocks; i++)
            if (bits >> (kBlocks - 1 - i) & 1) rect(kLeft + kWidth * float(i) / kBlocks, kTop, kWidth / kBlocks, kHeight, 1, 1, 1);
    }

    // Writes one line per frame. Times are in ns, -1 never happened, -2 not known (yet), -3 forgotten.
    void collect(size_t keep) {
        const EGLint what[] = {EGL_REQUESTED_PRESENT_TIME_ANDROID, EGL_RENDERING_COMPLETE_TIME_ANDROID,
                               EGL_COMPOSITION_LATCH_TIME_ANDROID, EGL_FIRST_COMPOSITION_START_TIME_ANDROID,
                               EGL_DISPLAY_PRESENT_TIME_ANDROID};
        constexpr int n = sizeof what / sizeof *what;
        while (!sent.empty()) {
            const Sent s = sent.front();
            EGLnsecsANDROID t[n] = {-3, -3, -3, -3, -3};
            if (!frameTimes || !frameTimes(display, surface, s.id, n, what, t)) eglGetError();
            // Wait for the answer, but not until the system forgets the frame.
            if (t[n - 1] == EGL_TIMESTAMP_PENDING_ANDROID && sent.size() <= keep) return;
            fprintf(log, "%u", s.frame);
            for (EGLnsecsANDROID v : t) fprintf(log, ",%lld", static_cast<long long>(v));
            fputc('\n', log);
            sent.pop_front();
        }
    }

    void onVsync(int64_t now) {
        if (stop) return;
        AChoreographer_postFrameCallback64(choreographer, vsync, this);
        // Screen refreshes this app is told about, per second: "refresh,<time>,<Hz>".
        if (!countFrom) countFrom = now;
        else if (++refreshes, now - countFrom >= 1'000'000'000) {
            fprintf(log, "refresh,%lld,%.1f\n", static_cast<long long>(now), double(refreshes) * 1e9 / double(now - countFrom));
            countFrom = now;
            refreshes = 0;
        }
        if (!gate && now - lastNs < 14'000'000) return;  // every second refresh at 120 Hz
        lastNs = now;
        if (!firstNs) firstNs = now;
        drawFrame(float(double(now - firstNs) * 1e-9));
        EGLuint64KHR id = 0;
        if (nextFrameId) nextFrameId(display, surface, &id);
        if (!eglSwapBuffers(display, surface)) {
            stop = true;
            return;
        }
        sent.push_back({frame++, id});
        collect(gate ? 64 : 6);  // the gate needs to know about every frame
        if (frame % 60 == 0) fflush(log);
    }
    static void vsync(int64_t now, void* self) { static_cast<Game*>(self)->onVsync(now); }

    void run() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        eglInitialize(display, nullptr, nullptr);
        const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
        EGLConfig config = nullptr;
        EGLint n = 0;
        eglChooseConfig(display, want, &config, 1, &n);
        const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        EGLContext context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
        surface = eglCreateWindowSurface(display, config, window, nullptr);
        log = fopen(logPath.c_str(), "a");
        if (n > 0 && log && surface != EGL_NO_SURFACE && eglMakeCurrent(display, surface, surface, context)) {
            if (strstrExt("EGL_ANDROID_get_frame_timestamps") && eglSurfaceAttrib(display, surface, EGL_TIMESTAMPS_ANDROID, EGL_TRUE)) {
                nextFrameId = reinterpret_cast<PFNEGLGETNEXTFRAMEIDANDROIDPROC>(eglGetProcAddress("eglGetNextFrameIdANDROID"));
                frameTimes = reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>(eglGetProcAddress("eglGetFrameTimestampsANDROID"));
            }
            color = program(kColorFragment);
            world = program(kWorldFragment);
            glGenVertexArrays(1, &vao);
            glBindVertexArray(vao);
            if (gate) makeTexture();
            ALooper_prepare(0);
            choreographer = AChoreographer_getInstance();
            AChoreographer_postFrameCallback64(choreographer, vsync, this);
            while (!stop) ALooper_pollOnce(50, nullptr, nullptr, nullptr);
            collect(0);
        }
        if (log) fclose(log);
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface);
        eglDestroyContext(display, context);
        ANativeWindow_release(window);
    }
    bool strstrExt(const char* name) const {
        const char* all = eglQueryString(display, EGL_EXTENSIONS);
        return all && std::string(all).find(name) != std::string::npos;
    }
};

}  // namespace

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_midframe_testgame_GameActivity_##name

JNI(jlong, start)(JNIEnv* env, jobject, jobject surface, jstring path, jboolean gate) {
    Game* g = new Game;
    g->gate = gate;
    g->window = ANativeWindow_fromSurface(env, surface);
    const char* p = env->GetStringUTFChars(path, nullptr);
    g->logPath = p;
    env->ReleaseStringUTFChars(path, p);
    g->thread = std::thread([g] { g->run(); });
    return reinterpret_cast<jlong>(g);
}
JNI(void, stop)(JNIEnv*, jobject, jlong handle) {
    Game* g = reinterpret_cast<Game*>(handle);
    g->stop = true;
    g->thread.join();
    delete g;
}
JNI(void, count)(JNIEnv*, jobject, jint tap, jint swipe, jint two) {
    counts.tap = tap;
    counts.swipe = swipe;
    counts.two = two;
}
