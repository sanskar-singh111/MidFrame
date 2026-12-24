// Puts pictures on the screen, in order and one per refresh, on a thread of its own.
//
// A swap waits until the display gives a buffer back. With 120 pictures per second that
// takes most of a frame, and on the game's own thread it made the next game frame late.
// The textures are shared between the two threads, fences keep them in order on the GPU.
#pragma once
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#include <android/native_window.h>
#include <sys/resource.h>

#include <atomic>
#include <condition_variable>
#include <cstdio>
#include <deque>
#include <mutex>
#include <string>
#include <thread>

#include "../../../../app/src/main/cpp/gpu_timer.h"

// What Android calls "urgent display", for both threads that draw.
constexpr int kDrawingPriority = -8;

struct Picture {
    GLuint texture;
    bool generated;
    int64_t tickNs;   // when the game began the frame, for a generated one the later of its two
    GLuint counts;    // the engine's block counts of a generated frame, else 0
    GLsync ready;     // made by the game's thread, after the last command that draws the texture
};

class Screen {
public:
    // The program draws a texture over the whole window. Its uRect is set already.
    void start(EGLDisplay display, EGLConfig config, EGLContext share, ANativeWindow* window, GLuint program, float cutFraction, FILE* log) {
        display_ = display;
        config_ = config;
        share_ = share;
        window_ = window;
        program_ = program;
        cutFraction_ = cutFraction;
        log_ = log;
        thread_ = std::thread([this] { run(); });
    }
    void stop() {
        if (!thread_.joinable()) return;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            stopped_ = true;
        }
        changed_.notify_all();
        thread_.join();
    }

    // Returns the number of the picture, for waitDrawn.
    uint64_t put(const Picture& p) {
        std::lock_guard<std::mutex> lock(mutex_);
        queue_.push_back(p);
        changed_.notify_all();
        return ++put_;
    }
    // Call before drawing into a texture that was given to put(). Makes the GPU finish reading
    // it first. False if the screen is gone.
    bool waitDrawn(uint64_t number) {
        std::unique_lock<std::mutex> lock(mutex_);
        changed_.wait(lock, [&] { return drawn_ >= number || stopped_; });
        if (drawnFence_) glWaitSync(drawnFence_, 0, GL_TIMEOUT_IGNORED);
        return !stopped_;
    }

    // How long the last game frame we know about took from its beginning to the screen, 0 if
    // none yet. This is known a few frames later.
    int64_t delayNs() const { return delayNs_; }

private:
    struct Sent { Picture picture; EGLuint64KHR id; };

    void run() {
        setpriority(PRIO_PROCESS, 0, kDrawingPriority);
        const EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 1, EGL_NONE};
        EGLContext context = eglCreateContext(display_, config_, share_, version);
        surface_ = eglCreateWindowSurface(display_, config_, window_, nullptr);
        if (surface_ != EGL_NO_SURFACE && eglMakeCurrent(display_, surface_, surface_, context)) {
            const char* extensions = eglQueryString(display_, EGL_EXTENSIONS);
            if (extensions && strstr(extensions, "EGL_ANDROID_get_frame_timestamps") &&
                eglSurfaceAttrib(display_, surface_, EGL_TIMESTAMPS_ANDROID, EGL_TRUE)) {
                nextFrameId_ = reinterpret_cast<PFNEGLGETNEXTFRAMEIDANDROIDPROC>(eglGetProcAddress("eglGetNextFrameIdANDROID"));
                frameTimes_ = reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>(eglGetProcAddress("eglGetFrameTimestampsANDROID"));
            }
            timer_.init(false);
            GLuint vao;
            glGenVertexArrays(1, &vao);
            glBindVertexArray(vao);
            glUseProgram(program_);
            Picture p;
            while (next(p) && show(p)) collect(false);
            collect(true);
        }
        {
            std::lock_guard<std::mutex> lock(mutex_);
            stopped_ = true;
        }
        changed_.notify_all();
        eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (surface_ != EGL_NO_SURFACE) eglDestroySurface(display_, surface_);
        eglDestroyContext(display_, context);
    }

    bool next(Picture& p) {
        std::unique_lock<std::mutex> lock(mutex_);
        changed_.wait(lock, [&] { return !queue_.empty() || stopped_; });
        if (stopped_) return false;
        p = queue_.front();
        queue_.pop_front();
        return true;
    }

    bool show(const Picture& p) {
        glWaitSync(p.ready, 0, GL_TIMEOUT_IGNORED);
        glDeleteSync(p.ready);
        timer_.begin("to screen");
        glViewport(0, 0, ANativeWindow_getWidth(window_), ANativeWindow_getHeight(window_));
        glBindTexture(GL_TEXTURE_2D, p.texture);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        timer_.endFrame();
        GLsync drawn = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        glFlush();
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (drawnFence_) glDeleteSync(drawnFence_);
            drawnFence_ = drawn;
            drawn_++;
        }
        changed_.notify_all();
        EGLuint64KHR id = 0;
        if (nextFrameId_) nextFrameId_(display_, surface_, &id);
        if (!eglSwapBuffers(display_, surface_)) return false;
        sent_.push_back({p, id});
        return true;
    }

    // One line per picture: "game" or "generated", when the game began the frame, when the
    // picture was given to the system, done on the GPU and on the screen, and 1 if it was a
    // scene cut, which means that the engine showed a real frame again. Times are in ns, -1
    // never happened, -2 not known, -3 forgotten.
    void collect(bool all) {
        const EGLint what[] = {EGL_REQUESTED_PRESENT_TIME_ANDROID, EGL_RENDERING_COMPLETE_TIME_ANDROID, EGL_DISPLAY_PRESENT_TIME_ANDROID};
        while (!sent_.empty()) {
            const Sent s = sent_.front();
            EGLnsecsANDROID t[3] = {-3, -3, -3};
            if (!frameTimes_ || !frameTimes_(display_, surface_, s.id, 3, what, t)) eglGetError();
            if (t[2] == EGL_TIMESTAMP_PENDING_ANDROID && !all && sent_.size() < kMostWaiting) break;
            fprintf(log_, "%s,%lld,%lld,%lld,%lld,%d\n", s.picture.generated ? "generated" : "game", static_cast<long long>(s.picture.tickNs),
                    static_cast<long long>(t[0]), static_cast<long long>(t[1]), static_cast<long long>(t[2]), isCut(s.picture.counts));
            if (!s.picture.generated && t[2] > 0) delayNs_ = t[2] - s.picture.tickNs;
            sent_.pop_front();
        }
        timer_.collect(all);
        for (const auto& [name, values] : timer_.take())
            for (float ms : values) fprintf(log_, "gpu,%s,%.3f\n", name.c_str(), ms);
        if (++rounds_ % 120 == 0) fflush(log_);
    }
    // The same test as in warp.comp. The picture is on the screen already, so nothing waits.
    bool isCut(GLuint counts) const {
        bool cut = false;
        if (!counts) return cut;
        glBindBuffer(GL_COPY_READ_BUFFER, counts);
        if (auto* p = static_cast<const GLuint*>(glMapBufferRange(GL_COPY_READ_BUFFER, 0, 8, GL_MAP_READ_BIT))) {
            cut = float(p[0]) > cutFraction_ * float(p[1] > 1 ? p[1] : 1);
            glUnmapBuffer(GL_COPY_READ_BUFFER);
        }
        return cut;
    }

public:
    static constexpr size_t kMostWaiting = 48;

private:
    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLConfig config_ = nullptr;
    EGLContext share_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;
    ANativeWindow* window_ = nullptr;
    GLuint program_ = 0;
    float cutFraction_ = 0;
    FILE* log_ = nullptr;
    PFNEGLGETNEXTFRAMEIDANDROIDPROC nextFrameId_ = nullptr;
    PFNEGLGETFRAMETIMESTAMPSANDROIDPROC frameTimes_ = nullptr;
    GpuTimer timer_;
    std::deque<Sent> sent_;
    std::atomic<int64_t> delayNs_{0};
    int rounds_ = 0;

    std::thread thread_;
    std::mutex mutex_;
    std::condition_variable changed_;
    std::deque<Picture> queue_;
    uint64_t put_ = 0, drawn_ = 0;
    GLsync drawnFence_ = nullptr;
    bool stopped_ = false;
};
