// GPU time of the parts of a frame, read a few frames later so that nothing waits for it.
//
// The app's GpuTimer also asks after every frame if the GPU changed its clock in between
// (GL_GPU_DISJOINT_EXT). On a Mali-G610 that question alone waits until the GPU is idle, 5 to
// 10 ms, which a game cannot spare. Here it is asked once, at the end.
#pragma once
#include <EGL/egl.h>
#include <GLES3/gl31.h>
#include <GLES2/gl2ext.h>

#include <cstdio>
#include <cstring>
#include <deque>
#include <vector>

class FrameTimer {
public:
    void init() {
        const char* extensions = reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS));
        if (!extensions || !strstr(extensions, "GL_EXT_disjoint_timer_query")) return;  // no times then
        result_ = reinterpret_cast<PFNGLGETQUERYOBJECTUI64VEXTPROC>(eglGetProcAddress("glGetQueryObjectui64vEXT"));
        GLint unused = 0;
        glGetIntegerv(GL_GPU_DISJOINT_EXT, &unused);  // asking clears it
    }
    // Parts cannot be nested. The name must be a literal.
    void begin(const char* part) {
        if (!result_) return;
        GLuint q = 0;
        if (free_.empty()) {
            glGenQueries(1, &q);
        } else {
            q = free_.back();
            free_.pop_back();
        }
        glBeginQuery(GL_TIME_ELAPSED_EXT, q);
        open_.push_back({part, q});
    }
    void end() const {
        if (result_) glEndQuery(GL_TIME_ELAPSED_EXT);
    }
    void endFrame() {
        if (!open_.empty()) frames_.push_back(std::move(open_));
        open_.clear();
    }
    // Writes "gpu,<part>,<ms>" for frames that are done. Two of the same part are added up.
    void collect(FILE* log, bool all) {
        while (frames_.size() > (all ? 0 : kWait)) {
            const std::vector<Part>& f = frames_.front();
            GLuint ready = 0;
            glGetQueryObjectuiv(f.back().query, GL_QUERY_RESULT_AVAILABLE, &ready);
            if (!ready && !all) break;
            for (size_t i = 0; i < f.size(); i++) {
                double ms = 0;
                bool first = true;
                for (size_t k = 0; k < f.size(); k++) {
                    if (strcmp(f[k].name, f[i].name) != 0) continue;
                    first = first && k >= i;
                    GLuint64 ns = 0;
                    if (first) result_(f[k].query, GL_QUERY_RESULT, &ns);
                    ms += double(ns) * 1e-6;
                }
                if (first) fprintf(log, "gpu,%s,%.3f\n", f[i].name, ms);
                free_.push_back(f[i].query);
            }
            frames_.pop_front();
        }
        if (!all || !result_) return;
        GLint changed = 0;
        glGetIntegerv(GL_GPU_DISJOINT_EXT, &changed);
        fprintf(log, "disjoint,%d\n", changed);
    }

private:
    struct Part { const char* name; GLuint query; };
    static constexpr size_t kWait = 4;  // frames

    PFNGLGETQUERYOBJECTUI64VEXTPROC result_ = nullptr;
    std::vector<Part> open_;
    std::deque<std::vector<Part>> frames_;
    std::vector<GLuint> free_;
};
