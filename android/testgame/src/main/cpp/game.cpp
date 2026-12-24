// A small game stand-in: 60 frames per second, things that move, a still HUD, and the
// frame number as blocks. Logs when each frame really reached the screen.
// In gate mode it draws a different frame for every refresh instead, to see if the phone
// shows 120 per second when the game itself delivers them. In MidFrame mode it draws 60 frames
// of a 3D scene (play.h, world.h, hud.h), MidFrame builds the frames in between and the game
// shows both in turn.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#include <android/asset_manager_jni.h>
#include <android/choreographer.h>
#include <android/log.h>
#include <android/looper.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <sys/resource.h>

#include <atomic>
#include <cmath>
#include <cstdio>
#include <ctime>
#include <deque>
#include <memory>
#include <string>
#include <thread>

#include "frame_code.h"
#include "hud.h"
#include "in_game.h"
#include "play.h"
#include "world.h"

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
// All plain rectangles of a frame in one call, later ones over earlier ones.
const char* kColorVertex = R"(#version 300 es
layout(location = 0) in vec4 aRect;  // as uRect above
layout(location = 1) in vec3 aColor;
flat out mediump vec3 vColor;
void main() {
    vec2 at = aRect.xy + vec2(gl_VertexID & 1, gl_VertexID >> 1) * aRect.zw;
    vColor = aColor;
    gl_Position = vec4(at.x * 2.0 - 1.0, 1.0 - at.y * 2.0, 0.0, 1.0);
}
)";
const char* kColorFragment = R"(#version 300 es
precision mediump float;
flat in vec3 vColor;
out vec4 oColor;
void main() { oColor = vec4(vColor, 1.0); }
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

enum Mode { kPlain = 0, kGate = 1, kMidFrame = 2 };
std::atomic<bool> midframeOn{true};
std::atomic<int> hangMs{0};        // stand still once for this long, to test the stall log
std::atomic<int> secondsLeft{-1};  // of the 10 minute run: -1 no such run, -2 waiting for the cable to be pulled

struct Game {
    ANativeWindow* window;
    std::string logPath;
    Mode mode = kPlain;
    AAssetManager* assets = nullptr;
    InGame inGame;
    std::unique_ptr<Play> play;
    World scene;
    Hud hud;
    float hudWidth = 0;
    Readout readout;
    double readAt = 0;
    std::atomic<bool> stop{false};
    std::thread thread;

    int windowW = 0, windowH = 0;  // when the game started

    EGLDisplay display = EGL_NO_DISPLAY;
    EGLSurface surface = EGL_NO_SURFACE;
    EGLConfig config = nullptr;
    EGLContext context = EGL_NO_CONTEXT;
    GLuint color = 0, world = 0, vao = 0;
    GLuint rectVao = 0, rectBuffer = 0;
    mutable std::vector<float> rects;
    // Gate mode: the game draws 720 lines into this texture, as it does with MidFrame.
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

    static GLuint program(const char* fragment, const char* vertex = kQuadVertex) {
        GLuint p = glCreateProgram();
        for (auto [kind, text] : {std::pair{GL_VERTEX_SHADER, vertex}, std::pair{GL_FRAGMENT_SHADER, fragment}}) {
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
        for (float v : {x, y, w, h, r, g, b}) rects.push_back(v);
    }
    void drawRects() const {
        glUseProgram(color);
        glBindVertexArray(rectVao);
        glBindBuffer(GL_ARRAY_BUFFER, rectBuffer);
        glBufferData(GL_ARRAY_BUFFER, GLsizeiptr(rects.size() * sizeof(float)), rects.data(), GL_STREAM_DRAW);
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, GLsizei(rects.size() / 7));
        glBindVertexArray(vao);
        rects.clear();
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

    void show(GLuint picture) const {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, ANativeWindow_getWidth(window), ANativeWindow_getHeight(window));
        glUseProgram(copy);
        glUniform4f(glGetUniformLocation(copy, "uRect"), 0, 0, 1, 1);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, picture);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    bool prepare() {
        glGenVertexArrays(1, &rectVao);
        glGenBuffers(1, &rectBuffer);
        glBindVertexArray(rectVao);
        glBindBuffer(GL_ARRAY_BUFFER, rectBuffer);
        for (GLuint i : {0u, 1u}) {
            glEnableVertexAttribArray(i);
            glVertexAttribPointer(i, i ? 3 : 4, GL_FLOAT, GL_FALSE, 7 * sizeof(float), reinterpret_cast<const void*>(i * 4 * sizeof(float)));
            glVertexAttribDivisor(i, 1);
        }
        glBindVertexArray(vao);
        if (mode == kPlain) return true;
        copy = program(kCopyFragment);
        if (mode == kMidFrame) {
            glUseProgram(copy);
            glUniform4f(glGetUniformLocation(copy, "uRect"), 0, 0, 1, 1);
            if (!inGame.setup(assets, w, h)) return false;
            inGame.screen.open(display, surface, w, h, copy, inGame.cutFraction(), &inGame.stalls);
            hudWidth = kHudHeight * float(w) / float(h);
            const auto build = [](const char* vertex, const char* fragment) { return program(fragment, vertex); };
            scene.setup(*play, build);
            hud.setup(build);
            glBindVertexArray(vao);
            inGame.screen.overlay = [this] {
                hud.draw();
                glBindVertexArray(vao);
            };
            glFinish();  // so that the first frame does not have to wait for all this
            inGame.stalls.open(logPath.substr(0, logPath.rfind('/') + 1) + "stalls.csv");
            return true;
        }
        glGenTextures(1, &texture);
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        return true;
    }

    // The game's picture at time t: straight to the screen, or by way of the texture.
    void drawFrame(float t) const {
        if (mode == kPlain) return draw(t, ANativeWindow_getWidth(window), ANativeWindow_getHeight(window));
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        draw(t, w, h);
        show(texture);
    }

    void draw(float t, int width, int height) const {
        glViewport(0, 0, width, height);
        glUseProgram(world);
        glUniform4f(glGetUniformLocation(world, "uRect"), 0, 0, 1, 1);
        glUniform1f(glGetUniformLocation(world, "uTime"), t);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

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
        frameNumber();
        drawRects();
    }

    // The 3D scene, "t" seconds after the start, and what the HUD over it will show.
    void drawScene(double t) {
        play->step(t);
        if (t < readAt || t - readAt >= 0.5) {  // a number that changes all the time cannot be read
            readAt = t;
            readout.game = inGame.screen.shownPerSecond(false);
            readout.generated = inGame.screen.shownPerSecond(true);
        }
        readout.midframe = midframeOn;
        readout.secondsLeft = secondsLeft;
        readout.stalls = inGame.stalls.count();
        readout.longestStall = inGame.stalls.longestSeconds();
        glViewport(0, 0, w, h);
        scene.draw(*play, w, h);
        hud.update(*play, readout, hudWidth);
        glBindVertexArray(vao);
    }

    void frameNumber() const {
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

    // Swapping can hold this thread until after the next refresh signal. Its callback then
    // comes late and still carries the old time. This gives the last signal that has passed,
    // so a game frame starts a little late instead of one whole refresh late.
    int64_t latestRefresh(int64_t signal) {
        const int64_t step = signal - lastSignal;
        lastSignal = signal;
        // A longer step is a missed callback, unless it stays that way: then the screen got slower.
        if (step < period * 3 / 2) longSteps = 0;
        if (step < period * 3 / 2 || ++longSteps > 10) period = step < 100'000'000 ? step : 0;
        if (!period) return signal;
        timespec t;
        clock_gettime(CLOCK_MONOTONIC, &t);
        const int64_t late = int64_t(t.tv_sec) * 1'000'000'000 + t.tv_nsec - signal;
        return late > 0 ? signal + late / period * period : signal;
    }
    int64_t lastSignal = 0, period = 0;
    int longSteps = 0;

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
        if (mode == kMidFrame) now = latestRefresh(now);
        if (mode != kGate && now - lastNs < 14'000'000) return;  // every second refresh at 120 Hz
        lastNs = now;
        if (!firstNs) firstNs = now;
        if (mode == kMidFrame) {
            inGame.stalls.doing("drawing the game");
            if (const int ms = hangMs.exchange(0)) std::this_thread::sleep_for(std::chrono::milliseconds(ms));
            inGame.begin();
            drawScene(double(now - firstNs) * 1e-9);
            if (!inGame.end(now, period, midframeOn, log)) stop = true;
            if (++frame % 60 == 0) fflush(log);
            inGame.stalls.frameDone();
            inGame.stalls.doing("waiting for the screen's next refresh");
            return;
        }
        drawFrame(float(double(now - firstNs) * 1e-9));
        EGLuint64KHR id = 0;
        if (nextFrameId) nextFrameId(display, surface, &id);
        if (!eglSwapBuffers(display, surface)) {
            stop = true;
            return;
        }
        sent.push_back({frame++, id});
        collect(mode == kGate ? 64 : 6);  // the gate needs to know about every frame
        if (frame % 60 == 0) fflush(log);
    }
    static void vsync(int64_t now, void* self) { static_cast<Game*>(self)->onVsync(now); }

    void run() {
        if (mode == kMidFrame) setpriority(PRIO_PROCESS, 0, -8);  // what Android calls "urgent display"
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        eglInitialize(display, nullptr, nullptr);
        const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
                               EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_NONE};
        EGLint n = 0;
        eglChooseConfig(display, want, &config, 1, &n);
        const EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, mode == kMidFrame ? 1 : 0, EGL_NONE};
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
        // With MidFrame the window's buffers are as small as the game's picture, and the
        // display enlarges them. That saves the GPU half a millisecond per game frame.
        if (mode != kPlain) {
            h = kLines;
            w = (ANativeWindow_getWidth(window) * h / ANativeWindow_getHeight(window) + 1) / 2 * 2;
        }
        const bool small = mode == kMidFrame;
        ANativeWindow_setBuffersGeometry(window, small ? w : 0, small ? h : 0, 0);
        surface = eglCreateWindowSurface(display, config, window, nullptr);
        log = fopen(logPath.c_str(), "a");
        if (n > 0 && log && surface != EGL_NO_SURFACE && eglMakeCurrent(display, surface, surface, context)) {
            if (mode != kMidFrame && strstrExt("EGL_ANDROID_get_frame_timestamps") && eglSurfaceAttrib(display, surface, EGL_TIMESTAMPS_ANDROID, EGL_TRUE)) {
                nextFrameId = reinterpret_cast<PFNEGLGETNEXTFRAMEIDANDROIDPROC>(eglGetProcAddress("eglGetNextFrameIdANDROID"));
                frameTimes = reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>(eglGetProcAddress("eglGetFrameTimestampsANDROID"));
            }
            color = program(kColorFragment, kColorVertex);
            world = program(kWorldFragment);
            glGenVertexArrays(1, &vao);
            glBindVertexArray(vao);
            if (!prepare()) stop = true;
            ALooper_prepare(0);
            choreographer = AChoreographer_getInstance();
            AChoreographer_postFrameCallback64(choreographer, vsync, this);
            while (!stop) ALooper_pollOnce(50, nullptr, nullptr, nullptr);
            collect(0);
            inGame.stalls.close();
            if (mode == kMidFrame) inGame.close(log);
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

JNI(jlong, start)(JNIEnv* env, jobject, jobject surface, jstring path, jint mode, jobject assets) {
    Game* g = new Game;
    g->mode = Mode(mode);
    if (g->mode == kMidFrame) g->play = std::make_unique<Play>();
    g->assets = AAssetManager_fromJava(env, assets);  // the activity keeps it alive
    g->window = ANativeWindow_fromSurface(env, surface);
    g->windowW = ANativeWindow_getWidth(g->window);
    g->windowH = ANativeWindow_getHeight(g->window);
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
// If the game already draws on exactly this surface.
JNI(jboolean, isOn)(JNIEnv* env, jobject, jlong handle, jobject surface, jint w, jint h) {
    const Game* g = reinterpret_cast<Game*>(handle);
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    const bool same = window == g->window && w == g->windowW && h == g->windowH;
    if (window) ANativeWindow_release(window);
    return same;
}
JNI(void, setMidFrame)(JNIEnv*, jobject, jboolean on) { midframeOn = on; }
JNI(void, setSecondsLeft)(JNIEnv*, jobject, jint seconds) { secondsLeft = seconds; }
JNI(void, hang)(JNIEnv*, jobject, jint ms) { hangMs = ms; }
// A finger on the 3D scene, at a place in fractions of the screen. Switches MidFrame if it let go of
// the button. Returns 1 or 0 for the new state then, else -1.
JNI(jint, touch)(JNIEnv*, jobject, jlong handle, jint id, jint what, jfloat x, jfloat y) {
    Game* g = reinterpret_cast<Game*>(handle);
    const float width = kHudHeight * float(g->windowW) / float(g->windowH);
    if (!g->play || !g->play->touch(id, Play::Touch(what), x * width, y * kHudHeight, width)) return -1;
    return (midframeOn = !midframeOn) ? 1 : 0;
}
JNI(void, count)(JNIEnv*, jobject, jint tap, jint swipe, jint two) {
    counts.tap = tap;
    counts.swipe = swipe;
    counts.two = two;
}
