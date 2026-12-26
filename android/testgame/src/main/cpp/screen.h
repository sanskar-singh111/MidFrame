// Puts pictures on the screen, in order and one per refresh, and logs when each one got there.
// Same thread and same OpenGL context as the game: a second one for swapping was tried, and
// with it the GPU hung once for 7.6 seconds in a 10 minute run.
#pragma once
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>

#include <cstdio>
#include <cstring>
#include <deque>
#include <functional>

#include "stalls.h"

struct Picture {
    GLuint texture;
    bool generated;
    int64_t tickNs;   // when the game began the frame, for a generated one the later of its two
    GLuint counts;    // the engine's block counts of a generated frame, else 0
};

class Screen {
public:
    // The surface must be current. The program draws a texture over the whole window, its
    // uRect is set already.
    void open(EGLDisplay display, EGLSurface surface, int w, int h, GLuint program, StallLog* stalls) {
        stalls_ = stalls;
        display_ = display;
        surface_ = surface;
        w_ = w;
        h_ = h;
        program_ = program;
        const char* extensions = eglQueryString(display_, EGL_EXTENSIONS);
        if (extensions && strstr(extensions, "EGL_ANDROID_get_frame_timestamps") &&
            eglSurfaceAttrib(display_, surface_, EGL_TIMESTAMPS_ANDROID, EGL_TRUE)) {
            nextFrameId_ = reinterpret_cast<PFNEGLGETNEXTFRAMEIDANDROIDPROC>(eglGetProcAddress("eglGetNextFrameIdANDROID"));
            frameTimes_ = reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>(eglGetProcAddress("eglGetFrameTimestampsANDROID"));
        }
    }

    void draw(const Picture& p) const {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, w_, h_);
        glUseProgram(program_);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, p.texture);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        overlay();
    }
    // What belongs on top of every picture, real or generated.
    std::function<void()> overlay = [] {};

    // Waits until the display gives a buffer back. False if the screen is gone.
    bool swap(const Picture& p) {
        EGLuint64KHR id = 0;
        if (nextFrameId_) nextFrameId_(display_, surface_, &id);
        if (!eglSwapBuffers(display_, surface_)) return false;
        sent_.push_back({p, id});
        return true;
    }

    // How long the last game frame we know about took from its beginning to the screen, 0 if
    // none yet. This is known a few frames later.
    int64_t delayNs() const { return delayNs_; }

    // Different pictures that were on the screen in the last second we know about, by the
    // system's own times. A generated frame that only repeats a real one does not count.
    // -1 before the first second is over.
    int shownPerSecond(bool generated) const {
        if (!fullSecond_) return -1;
        int n = 0;
        for (const Shown& s : shown_) n += s.generated == generated;
        return n;
    }

    // One line per picture: "game" or "generated", when the game began the frame, when the
    // picture was given to the system, done on the GPU and on the screen, and 1 if it was a
    // scene cut, which means that the engine showed a real frame again. Times are in ns, -1
    // never happened, -2 not known, -3 forgotten.
    void collect(FILE* log, bool all) {
        const EGLint what[] = {EGL_REQUESTED_PRESENT_TIME_ANDROID, EGL_RENDERING_COMPLETE_TIME_ANDROID, EGL_DISPLAY_PRESENT_TIME_ANDROID};
        while (!sent_.empty()) {
            const Sent s = sent_.front();
            EGLnsecsANDROID t[3] = {-3, -3, -3};
            if (!frameTimes_ || !frameTimes_(display_, surface_, s.id, 3, what, t)) eglGetError();
            if (t[2] == EGL_TIMESTAMP_PENDING_ANDROID && !all && sent_.size() < kMostWaiting) break;
            const bool cut = isCut(s.picture.counts);
            if (t[2] > 0) {
                stalls_->shown(t[2]);
                if (!cut) shown_.push_back({t[2], s.picture.generated});
                for (; !shown_.empty() && shown_.front().atNs <= t[2] - 1'000'000'000; shown_.pop_front()) fullSecond_ = true;
            }
            fprintf(log, "%s,%lld,%lld,%lld,%lld,%d\n", s.picture.generated ? "generated" : "game", static_cast<long long>(s.picture.tickNs),
                    static_cast<long long>(t[0]), static_cast<long long>(t[1]), static_cast<long long>(t[2]), cut);
            if (!s.picture.generated && t[2] > 0) delayNs_ = t[2] - s.picture.tickNs;
            sent_.pop_front();
        }
    }

    static constexpr size_t kMostWaiting = 48;
    static constexpr GLsizeiptr kCountsSize = 16;  // lost blocks, all blocks, moved blocks, the share that makes a cut

private:
    struct Sent { Picture picture; EGLuint64KHR id; };
    struct Shown { int64_t atNs; bool generated; };

    // The same test as in warp.comp. The picture is on the screen already, so nothing waits.
    bool isCut(GLuint counts) const {
        bool cut = false;
        if (!counts) return cut;
        glBindBuffer(GL_COPY_READ_BUFFER, counts);
        if (auto* p = static_cast<const GLuint*>(glMapBufferRange(GL_COPY_READ_BUFFER, 0, kCountsSize, GL_MAP_READ_BIT))) {
            float limit;
            memcpy(&limit, p + 3, sizeof limit);
            cut = float(p[0]) > limit * float(p[1] > 1 ? p[1] : 1);
            glUnmapBuffer(GL_COPY_READ_BUFFER);
        }
        return cut;
    }

    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLSurface surface_ = EGL_NO_SURFACE;
    int w_ = 0, h_ = 0;
    GLuint program_ = 0;
    PFNEGLGETNEXTFRAMEIDANDROIDPROC nextFrameId_ = nullptr;
    PFNEGLGETFRAMETIMESTAMPSANDROIDPROC frameTimes_ = nullptr;
    std::deque<Sent> sent_;
    std::deque<Shown> shown_;
    bool fullSecond_ = false;
    StallLog* stalls_ = nullptr;
    int64_t delayNs_ = 0;
};
