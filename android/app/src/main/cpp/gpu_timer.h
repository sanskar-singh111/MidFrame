// Measures GPU time per named section without stalling the GPU.
//
// Uses GL_EXT_disjoint_timer_query when the phone has it. Without it, or when
// fences are forced, every section is wrapped in a full GPU wait, which is less
// exact and slows the run down. Sections cannot be nested.
#pragma once
#include <EGL/egl.h>
#include <GLES3/gl31.h>
#include <GLES2/gl2ext.h>

#include <chrono>
#include <cstring>
#include <deque>
#include <map>
#include <string>
#include <vector>

class GpuTimer {
public:
    void init(bool forceFences) {
        const char* ext = reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS));
        auto getQueryiv = reinterpret_cast<PFNGLGETQUERYIVEXTPROC>(eglGetProcAddress("glGetQueryivEXT"));
        getResult_ = reinterpret_cast<PFNGLGETQUERYOBJECTUI64VEXTPROC>(eglGetProcAddress("glGetQueryObjectui64vEXT"));
        GLint bits = 0;
        supported_ = ext && strstr(ext, "GL_EXT_disjoint_timer_query") && getQueryiv && getResult_;
        if (supported_) getQueryiv(GL_TIME_ELAPSED_EXT, GL_QUERY_COUNTER_BITS_EXT, &bits);
        supported_ = supported_ && bits > 0;
        queries_ = supported_ && !forceFences;
        flagged_ = 0;
        GLint unused;
        if (supported_) glGetIntegerv(GL_GPU_DISJOINT_EXT, &unused);  // reading it clears it
    }
    bool supported() const { return supported_; }
    bool usesQueries() const { return queries_; }
    // Switches between timers and fences. Only when nothing is being timed.
    void useFences(bool fences) {
        collect(true);
        queries_ = supported_ && !fences;
    }
    int flagged() const { return flagged_; }

    void begin(const std::string& name) {
        end();
        open_ = true;
        name_ = name;
        if (queries_) {
            GLuint q;
            if (free_.empty()) {
                glGenQueries(1, &q);
            } else {
                q = free_.back();
                free_.pop_back();
            }
            glBeginQuery(GL_TIME_ELAPSED_EXT, q);
            frame_.push_back({name, q});
        } else {
            wait();
            start_ = std::chrono::steady_clock::now();
        }
    }
    void end() {
        if (!open_) return;
        open_ = false;
        if (queries_) {
            glEndQuery(GL_TIME_ELAPSED_EXT);
        } else {
            wait();
            sums_[name_] += std::chrono::duration<float, std::milli>(std::chrono::steady_clock::now() - start_).count();
        }
    }
    // Sections with the same name inside one frame are added up.
    void endFrame() {
        end();
        if (queries_) {
            if (!frame_.empty()) pending_.push_back(std::move(frame_));
            frame_.clear();
        } else {
            store(sums_);
            sums_.clear();
        }
    }
    // Reads finished results. Does not wait unless asked to.
    void collect(bool all) {
        if (all) glFinish();
        while (!pending_.empty()) {
            GLuint ready = 0;
            glGetQueryObjectuiv(pending_.front().back().query, GL_QUERY_RESULT_AVAILABLE, &ready);
            if (!ready && !all) break;
            std::map<std::string, float> sums;
            for (const Section& s : pending_.front()) {
                GLuint64 ns = 0;
                getResult_(s.query, GL_QUERY_RESULT, &ns);
                sums[s.name] += float(double(ns) * 1e-6);
                free_.push_back(s.query);
            }
            pending_.pop_front();
            // The driver warns that timings may be off, usually because the clock
            // changed. Counted and reported rather than hidden.
            GLint disjoint = 0;
            glGetIntegerv(GL_GPU_DISJOINT_EXT, &disjoint);
            if (disjoint) flagged_++;
            store(sums);
        }
    }
    std::map<std::string, std::vector<float>> take() {
        auto out = std::move(samples_);
        samples_.clear();
        return out;
    }

private:
    struct Section { std::string name; GLuint query; };

    void store(const std::map<std::string, float>& sums) {
        for (const auto& s : sums) samples_[s.first].push_back(s.second);
    }
    static void wait() {
        GLsync f = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        glClientWaitSync(f, GL_SYNC_FLUSH_COMMANDS_BIT, 1000000000ull);
        glDeleteSync(f);
    }

    PFNGLGETQUERYOBJECTUI64VEXTPROC getResult_ = nullptr;
    bool supported_ = false, queries_ = false, open_ = false;
    std::string name_;
    std::chrono::steady_clock::time_point start_;
    std::vector<Section> frame_;
    std::deque<std::vector<Section>> pending_;
    std::vector<GLuint> free_;
    std::map<std::string, float> sums_;
    std::map<std::string, std::vector<float>> samples_;
    int flagged_ = 0;
};
