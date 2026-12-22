// Native side of the app: owns the OpenGL context, feeds video frames to the
// engine, times it and puts frames on the screen. Every function here must be
// called on the one thread that called create().
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <android/asset_manager_jni.h>
#include <android/native_window_jni.h>
#include <jni.h>

#include <cmath>

#include "../../../../../engine/engine.h"
#include "gpu_timer.h"

namespace {

const char* kVertex = R"(#version 310 es
layout(location = 0) uniform mat4 uMatrix;
out highp vec2 vUv;
void main() {
    vec2 p = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    vUv = (uMatrix * vec4(p, 0.0, 1.0)).xy;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
)";
const char* kVideoFragment = R"(#version 310 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
layout(binding = 0) uniform samplerExternalOES uTex;
in highp vec2 vUv;
out vec4 oColor;
void main() { oColor = vec4(texture(uTex, vUv).rgb, 1.0); }
)";
const char* kScreenFragment = R"(#version 310 es
precision highp float;
layout(binding = 0) uniform sampler2D uTex;
in highp vec2 vUv;
out vec4 oColor;
void main() { oColor = vec4(texture(uTex, vUv).rgb, 1.0); }
)";

// Always the same arithmetic and almost no memory use, so the time it takes only
// depends on how fast the GPU is running right now. Apps cannot read its clock.
const char* kProbe = R"(#version 310 es
precision highp float;
layout(local_size_x = 64) in;
layout(std430, binding = 3) writeonly buffer Out { float sink[64]; };
layout(location = 0) uniform float uSeed;
void main() {
    vec4 v = vec4(gl_GlobalInvocationID.xxyy) * 0.001 + uSeed;
    for (int i = 0; i < 400; i++) v = v * vec4(0.999, 0.998, 0.997, 0.996) + v.yzwx * 0.001;
    if (v.x == 0.123) sink[gl_LocalInvocationID.x] = v.y;
}
)";

struct App {
    AAssetManager* assets = nullptr;
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLConfig config = nullptr;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface offscreen = EGL_NO_SURFACE, window = EGL_NO_SURFACE;
    ANativeWindow* nativeWindow = nullptr;
    bool canTimeFrames = false;
    std::string error;

    midframe::Engine engine;
    GpuTimer timer;
    int w = 0, h = 0;
    std::vector<GLuint> frames;  // our RGBA8 copies of video frames
    GLuint generated = 0, external = 0, fbo = 0, vao = 0;
    GLuint videoProgram = 0, screenProgram = 0, probeProgram = 0, probeBuffer = 0;
    std::deque<GLsync> inFlight;

    std::string readAsset(const std::string& name) const {
        std::string text;
        if (AAsset* a = AAssetManager_open(assets, name.c_str(), AASSET_MODE_BUFFER)) {
            text.assign(static_cast<const char*>(AAsset_getBuffer(a)), size_t(AAsset_getLength(a)));
            AAsset_close(a);
        }
        return text;
    }

    GLuint link(std::initializer_list<std::pair<GLenum, const char*>> shaders) {
        GLuint program = glCreateProgram();
        char log[2048] = {0};
        for (const auto& s : shaders) {
            GLuint id = glCreateShader(s.first);
            glShaderSource(id, 1, &s.second, nullptr);
            glCompileShader(id);
            GLint ok = 0;
            glGetShaderiv(id, GL_COMPILE_STATUS, &ok);
            if (!ok) {
                glGetShaderInfoLog(id, sizeof log, nullptr, log);
                error = log;
            }
            glAttachShader(program, id);
            glDeleteShader(id);
        }
        glLinkProgram(program);
        GLint ok = 0;
        glGetProgramiv(program, GL_LINK_STATUS, &ok);
        if (ok) return program;
        glGetProgramInfoLog(program, sizeof log, nullptr, log);
        if (error.empty()) error = log;
        glDeleteProgram(program);
        return 0;
    }

    static GLuint newTexture(int w, int h) {
        GLuint t;
        glGenTextures(1, &t);
        glBindTexture(GL_TEXTURE_2D, t);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        return t;
    }

    bool open() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (!eglInitialize(display, nullptr, nullptr)) return fail("no EGL display");
        const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                               EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
        EGLint n = 0;
        if (!eglChooseConfig(display, want, &config, 1, &n) || n < 1) return fail("no RGBA8 EGL config");
        const EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 1, EGL_NONE};
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
        const EGLint tiny[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        offscreen = eglCreatePbufferSurface(display, config, tiny);
        if (context == EGL_NO_CONTEXT || !eglMakeCurrent(display, offscreen, offscreen, context))
            return fail("OpenGL ES 3.1 is not available");
        glGenFramebuffers(1, &fbo);
        glGenVertexArrays(1, &vao);
        glBindVertexArray(vao);
        videoProgram = link({{GL_VERTEX_SHADER, kVertex}, {GL_FRAGMENT_SHADER, kVideoFragment}});
        screenProgram = link({{GL_VERTEX_SHADER, kVertex}, {GL_FRAGMENT_SHADER, kScreenFragment}});
        probeProgram = link({{GL_COMPUTE_SHADER, kProbe}});
        glGenBuffers(1, &probeBuffer);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER, probeBuffer);
        glBufferData(GL_SHADER_STORAGE_BUFFER, 256, nullptr, GL_DYNAMIC_COPY);
        glGenTextures(1, &external);
        return videoProgram && screenProgram && probeProgram;
    }

    bool fail(const char* why) {
        error = why;
        return false;
    }

    void close() {
        setWindow(nullptr);
        if (context != EGL_NO_CONTEXT) {
            glFinish();
            engine.destroy();
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            eglDestroySurface(display, offscreen);
            eglDestroyContext(display, context);
        }
    }

    bool setup(int width, int height, int frameCount, bool forceFences, bool copyInput) {
        w = width;
        h = height;
        generated = 0;
        glFinish();
        if (!frames.empty()) glDeleteTextures(GLsizei(frames.size()), frames.data());
        frames.clear();
        midframe::Config cfg;
        cfg.width = w;
        cfg.height = h;
        cfg.copyInput = copyInput;
        if (!engine.init([this](const std::string& n) { return readAsset(n); }, cfg)) {
            error = engine.error();
            return false;
        }
        for (int i = 0; i < frameCount; i++) frames.push_back(newTexture(w, h));
        timer.init(forceFences);
        if (GLenum e = glGetError()) {
            error = "OpenGL error " + std::to_string(e) + " during setup";
            return false;
        }
        return true;
    }

    void drawTo(GLuint target, int x, int y, int width, int height) {
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        glViewport(x, y, width, height);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void copyVideo(int slot, const float* matrix) {
        timer.begin("video copy");
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, frames[size_t(slot)], 0);
        glUseProgram(videoProgram);
        glUniformMatrix4fv(0, 1, GL_FALSE, matrix);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, external);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        drawTo(fbo, 0, 0, w, h);
        timer.end();
    }

    // One engine step. Times the whole step, or each pass when perPass is set.
    void process(int slot, bool generate, bool perPass) {
        engine.onPass = nullptr;
        if (perPass) {
            engine.onPass = [this](const char* pass, int level) {
                if (!pass) return timer.end();
                const std::string name = pass;
                timer.begin(name == "search" || name == "median" ? name + (level == 0 ? " fine" : " coarse") : name);
            };
        } else if (generate) {
            timer.begin("engine");
        }
        engine.pushFrame(frames[size_t(slot)]);
        if (generate) generated = engine.generate(0.5f).texture;
        timer.end();
    }

    // Keeps at most two frames of work queued, so timings do not overlap much
    // and the GPU still never runs dry.
    void throttle() {
        timer.begin("speed probe");
        glUseProgram(probeProgram);
        glUniform1f(0, 0.5f);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, probeBuffer);
        glDispatchCompute(256, 1, 1);
        timer.endFrame();
        inFlight.push_back(glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0));
        glFlush();
        while (inFlight.size() > 2) {
            glClientWaitSync(inFlight.front(), GL_SYNC_FLUSH_COMMANDS_BIT, 1000000000ull);
            glDeleteSync(inFlight.front());
            inFlight.pop_front();
        }
        timer.collect(false);
    }

    bool setWindow(ANativeWindow* win) {
        eglMakeCurrent(display, offscreen, offscreen, context);
        if (window != EGL_NO_SURFACE) eglDestroySurface(display, window);
        if (nativeWindow) ANativeWindow_release(nativeWindow);
        window = EGL_NO_SURFACE;
        nativeWindow = win;
        if (!win) return true;
        window = eglCreateWindowSurface(display, config, win, nullptr);
        if (window == EGL_NO_SURFACE || !eglMakeCurrent(display, window, window, context))
            return fail("cannot draw to the screen");
        eglSwapInterval(display, 1);
        const char* ext = eglQueryString(display, EGL_EXTENSIONS);
        nextFrameId = reinterpret_cast<PFNEGLGETNEXTFRAMEIDANDROIDPROC>(eglGetProcAddress("eglGetNextFrameIdANDROID"));
        frameTimes = reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>(eglGetProcAddress("eglGetFrameTimestampsANDROID"));
        setTime = reinterpret_cast<PFNEGLPRESENTATIONTIMEANDROIDPROC>(eglGetProcAddress("eglPresentationTimeANDROID"));
        canTimeFrames = strstr(ext, "EGL_ANDROID_get_frame_timestamps") && nextFrameId && frameTimes &&
                        eglSurfaceAttrib(display, window, EGL_TIMESTAMPS_ANDROID, EGL_TRUE);
        return true;
    }
    PFNEGLGETNEXTFRAMEIDANDROIDPROC nextFrameId = nullptr;
    PFNEGLGETFRAMETIMESTAMPSANDROIDPROC frameTimes = nullptr;
    PFNEGLPRESENTATIONTIMEANDROIDPROC setTime = nullptr;

    // Shows our copy in the given slot, or the generated frame for slot -1.
    jlong present(int slot, jlong timeNs) {
        EGLint sw = 0, sh = 0;
        eglQuerySurface(display, window, EGL_WIDTH, &sw);
        eglQuerySurface(display, window, EGL_HEIGHT, &sh);
        const float scale = std::min(float(sw) / float(w), float(sh) / float(h));
        const int vw = int(std::lround(float(w) * scale)), vh = int(std::lround(float(h) * scale));
        timer.begin("screen draw");
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        const float identity[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        glUseProgram(screenProgram);
        glUniformMatrix4fv(0, 1, GL_FALSE, identity);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, slot < 0 ? generated : frames[size_t(slot)]);
        drawTo(0, (sw - vw) / 2, (sh - vh) / 2, vw, vh);
        timer.end();
        EGLuint64KHR id = 0;
        if (canTimeFrames) nextFrameId(display, window, &id);
        if (setTime) setTime(display, window, timeNs);
        if (!eglSwapBuffers(display, window)) return -1;
        return jlong(id);
    }

    // When the frame really reached the screen: a time in ns, -1 if it never
    // did, -2 if not known yet, -3 if the system has forgotten the frame.
    jlong presentTime(jlong id) const {
        const EGLint what = EGL_DISPLAY_PRESENT_TIME_ANDROID;
        EGLnsecsANDROID t = 0;
        if (!canTimeFrames || !frameTimes(display, window, EGLuint64KHR(id), 1, &what, &t)) {
            eglGetError();
            return -3;
        }
        return jlong(t);
    }

    // Draws a bench scene at 120 fps, hides every second frame, rebuilds it and
    // returns the PSNR of each rebuilt frame. Same steps as bench/evaluate.py.
    std::vector<float> selfTest(int scene, int count) {
        std::vector<float> result;
        const std::string src = readAsset("scene.comp");
        GLuint program = src.empty() ? 0 : link({{GL_COMPUTE_SHADER, src.c_str()}});
        if (!program) {
            if (error.empty()) error = "scene.comp not found";
            return result;
        }
        std::vector<unsigned char> truth(size_t(w) * size_t(h) * 4), made(truth.size());
        auto read = [&](GLuint tex, std::vector<unsigned char>& to) {
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
            glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, to.data());
        };
        for (int i = 0; i < count; i++) {
            glUseProgram(program);
            glUniform1f(0, float(i / 120.0));
            glUniform1i(1, scene);
            glUniform1i(2, 1);
            glBindImageTexture(0, frames[0], 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA8);
            glDispatchCompute(GLuint(w + 7) / 8, GLuint(h + 7) / 8, 1);
            glMemoryBarrier(GL_FRAMEBUFFER_BARRIER_BIT | GL_TEXTURE_FETCH_BARRIER_BIT);
            if (i % 2) {
                read(frames[0], truth);
                continue;
            }
            engine.onPass = nullptr;
            engine.pushFrame(frames[0]);
            if (i == 0) continue;
            read(engine.generate(0.5f).texture, made);
            double sum = 0;
            for (size_t k = 0; k < made.size(); k++) {
                if (k % 4 == 3) continue;
                const int d = int(made[k]) - int(truth[k]);
                sum += d * d;
            }
            const double mse = sum / (double(w) * h * 3);
            result.push_back(mse < 1e-6 ? 99.0f : float(10 * std::log10(255.0 * 255.0 / mse)));
        }
        glDeleteProgram(program);
        if (GLenum e = glGetError()) {
            error = "OpenGL error " + std::to_string(e) + " in the self-test";
            result.clear();
        }
        return result;
    }
};

App* app(jlong p) { return reinterpret_cast<App*>(p); }
jstring str(JNIEnv* env, const std::string& s) { return env->NewStringUTF(s.c_str()); }
jfloatArray floats(JNIEnv* env, const std::vector<float>& v) {
    jfloatArray a = env->NewFloatArray(jsize(v.size()));
    env->SetFloatArrayRegion(a, 0, jsize(v.size()), v.data());
    return a;
}

}  // namespace

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_midframe_app_Native_##name

JNI(jlong, create)(JNIEnv* env, jobject, jobject assets) {
    App* a = new App;
    // The Kotlin side keeps the asset manager alive for as long as the app.
    a->assets = AAssetManager_fromJava(env, assets);
    a->open();
    return reinterpret_cast<jlong>(a);
}
JNI(void, destroy)(JNIEnv*, jobject, jlong p) {
    app(p)->close();
    delete app(p);
}
JNI(jstring, error)(JNIEnv* env, jobject, jlong p) { return str(env, app(p)->error); }
JNI(jstring, gpuName)(JNIEnv* env, jobject, jlong) {
    const char* r = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    const char* v = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    return str(env, std::string(r ? r : "?") + ", " + (v ? v : "?"));
}
JNI(jboolean, setup)(JNIEnv*, jobject, jlong p, jint w, jint h, jint frames, jboolean forceFences, jboolean copyInput) {
    return app(p)->setup(w, h, frames, forceFences, copyInput);
}
JNI(jint, timerState)(JNIEnv*, jobject, jlong p) {
    return (app(p)->timer.supported() ? 1 : 0) | (app(p)->timer.usesQueries() ? 2 : 0);
}
JNI(jint, flaggedTimings)(JNIEnv*, jobject, jlong p) { return app(p)->timer.flagged(); }
JNI(void, useFences)(JNIEnv*, jobject, jlong p, jboolean fences) { app(p)->timer.useFences(fences); }
JNI(jint, videoTexture)(JNIEnv*, jobject, jlong p) { return jint(app(p)->external); }
JNI(void, copyVideo)(JNIEnv* env, jobject, jlong p, jint slot, jfloatArray matrix) {
    float m[16];
    env->GetFloatArrayRegion(matrix, 0, 16, m);
    app(p)->copyVideo(slot, m);
}
JNI(void, process)(JNIEnv*, jobject, jlong p, jint slot, jboolean generate, jboolean perPass) {
    app(p)->process(slot, generate, perPass);
}
JNI(void, throttle)(JNIEnv*, jobject, jlong p) { app(p)->throttle(); }
JNI(void, finishTimings)(JNIEnv*, jobject, jlong p) { app(p)->timer.collect(true); }
JNI(jobjectArray, takeTimings)(JNIEnv* env, jobject, jlong p) {
    const auto samples = app(p)->timer.take();
    jobjectArray out = env->NewObjectArray(jsize(samples.size() * 2), env->FindClass("java/lang/Object"), nullptr);
    jsize i = 0;
    for (const auto& s : samples) {
        jstring name = str(env, s.first);
        jfloatArray values = floats(env, s.second);
        env->SetObjectArrayElement(out, i++, name);
        env->SetObjectArrayElement(out, i++, values);
        env->DeleteLocalRef(name);
        env->DeleteLocalRef(values);
    }
    return out;
}
JNI(jboolean, setWindow)(JNIEnv* env, jobject, jlong p, jobject surface) {
    return app(p)->setWindow(surface ? ANativeWindow_fromSurface(env, surface) : nullptr);
}
JNI(jboolean, canTimeFrames)(JNIEnv*, jobject, jlong p) { return app(p)->canTimeFrames; }
JNI(jlong, present)(JNIEnv*, jobject, jlong p, jint slot, jlong timeNs) { return app(p)->present(slot, timeNs); }
JNI(jlong, presentTime)(JNIEnv*, jobject, jlong p, jlong id) { return app(p)->presentTime(id); }
JNI(jfloatArray, selfTest)(JNIEnv* env, jobject, jlong p, jint scene, jint frames) {
    return floats(env, app(p)->selfTest(scene, frames));
}
