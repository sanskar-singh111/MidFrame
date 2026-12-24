// MidFrame inside the game: two textures for the game to draw into, the engine that reads
// them directly, and the thread that shows both kinds of frames in turn.
#pragma once
#include <android/asset_manager.h>
#include <android/log.h>

#include <string>

#include "../../../../../engine/engine.h"
#include "screen.h"

class InGame {
public:
    bool setup(AAssetManager* assets, int w, int h) {
        midframe::Config cfg;
        cfg.width = w;
        cfg.height = h;
        cfg.copyInput = false;  // the two textures below are used in turn, that is enough
        const auto load = [assets](const std::string& name) {
            std::string text;
            if (AAsset* a = AAssetManager_open(assets, name.c_str(), AASSET_MODE_BUFFER)) {
                text.assign(static_cast<const char*>(AAsset_getBuffer(a)), size_t(AAsset_getLength(a)));
                AAsset_close(a);
            }
            return text;
        };
        if (!engine_.init(load, cfg)) {
            __android_log_print(ANDROID_LOG_ERROR, "TestGame", "engine: %s", engine_.error().c_str());
            return false;
        }
        glGenTextures(2, textures_);
        glGenFramebuffers(2, fbos_);
        for (int i = 0; i < 2; i++) {
            glBindTexture(GL_TEXTURE_2D, textures_[i]);
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glBindFramebuffer(GL_FRAMEBUFFER, fbos_[i]);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures_[i], 0);
        }
        glGenBuffers(kCounts, counts_);
        for (GLuint b : counts_) {
            glBindBuffer(GL_COPY_WRITE_BUFFER, b);
            glBufferData(GL_COPY_WRITE_BUFFER, 8, nullptr, GL_STREAM_READ);
        }
        timer_.init(false);
        return true;
    }
    float cutFraction() const { return engine_.config().cutFraction; }
    // While the context is still there.
    void close() {
        screen.stop();
        engine_.destroy();
    }

    // Before the game draws a frame. Everything in the texture is drawn over.
    bool begin() {
        if (!screen.waitDrawn(usedBy_[slot_])) return false;
        timer_.begin("game");
        glBindFramebuffer(GL_FRAMEBUFFER, fbos_[slot_]);
        glClear(GL_COLOR_BUFFER_BIT);
        return true;
    }
    // After it. With MidFrame on, the frame between this one and the last goes to the screen first.
    bool end(int64_t tickNs, int64_t refreshNs, bool on, FILE* log) {
        timer_.end();
        glFlush();  // the GPU can start now
        if (on) {
            if (!screen.waitDrawn(madeUsedBy_)) return false;
            timer_.begin("midframe");
            engine_.pushFrame(textures_[slot_]);
            const GLuint made = hasPrevious_ && !catchUp(refreshNs) ? engine_.generate(0.5f).texture : 0;
            timer_.end();
            if (made) {
                const GLuint counts = copyCounts();
                madeUsedBy_ = screen.put({made, true, tickNs, counts, fence()});
            }
        }
        usedBy_[slot_] = screen.put({textures_[slot_], false, tickNs, 0, fence()});
        // While MidFrame is off the engine gets nothing new, so the game keeps to one texture
        // and leaves the engine's latest one alone.
        if (on) slot_ ^= 1;
        hasPrevious_ = on;

        timer_.endFrame();
        timer_.collect(false);
        for (const auto& [name, values] : timer_.take())
            for (float ms : values) fprintf(log, "gpu,%s,%.3f\n", name.c_str(), ms);
        return true;
    }

    Screen screen;

private:
    // A picture that is done too late delays all that follow, because each one gets a refresh.
    // Leaving out one generated frame brings them back. Not again until that can be seen.
    bool catchUp(int64_t refreshNs) {
        if (sinceSkip_++ < 8 || screen.delayNs() < int64_t(kMostRefreshes * double(refreshNs))) return false;
        sinceSkip_ = 0;
        return true;
    }
    static constexpr double kMostRefreshes = 5.4;  // normal are just under 5, one more is late
    int sinceSkip_ = 0;

    static GLsync fence() {
        GLsync f = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        glFlush();
        return f;
    }
    // The engine leaves its counts bound here. They are copied for each frame and read once
    // the frame is on the screen, because reading them at once would stop the game and wait.
    GLuint copyCounts() {
        GLint from = 0;
        glGetIntegeri_v(GL_SHADER_STORAGE_BUFFER_BINDING, 0, &from);
        const GLuint to = counts_[nextCounts_++ % kCounts];
        glBindBuffer(GL_COPY_READ_BUFFER, GLuint(from));
        glBindBuffer(GL_COPY_WRITE_BUFFER, to);
        glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, 0, 0, 8);
        return to;
    }

    static constexpr int kCounts = 64;  // more than Screen::kMostWaiting
    midframe::Engine engine_;
    GpuTimer timer_;
    GLuint textures_[2] = {0, 0}, fbos_[2] = {0, 0}, counts_[kCounts] = {};
    uint64_t usedBy_[2] = {0, 0}, madeUsedBy_ = 0;
    unsigned nextCounts_ = 0;
    int slot_ = 0;
    bool hasPrevious_ = false;
};
