// MidFrame inside the game: two textures for the game to draw into, the engine that reads
// them directly, and both kinds of frames shown in turn.
#pragma once
#include <android/asset_manager.h>
#include <android/log.h>

#include <string>

#include "../../../../../engine/engine.h"
#include "frame_timer.h"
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
        timer_.init();
        return true;
    }
    float cutFraction() const { return engine_.config().cutFraction; }
    // While the context is still there. Writes down what is still open.
    void close(FILE* log) {
        collect(log, true);
        engine_.destroy();
    }

    // Before the game draws a frame. Everything in the texture is drawn over.
    void begin() {
        timer_.begin("game");
        glBindFramebuffer(GL_FRAMEBUFFER, fbos_[slot_]);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    // After it. With MidFrame on, the frame between this one and the last goes to the screen
    // first. The system shows one per refresh. False if the screen is gone.
    bool end(int64_t tickNs, bool on, FILE* log) {
        timer_.end();
        glFlush();  // the GPU can start now, otherwise it waits for the first swap
        if (on) {
            timer_.begin("midframe");
            engine_.pushFrame(textures_[slot_]);
            glFlush();
            const GLuint made = hasPrevious_ ? engine_.generate(0.5f).texture : 0;
            timer_.end();
            glFlush();
            if (made) {
                const Picture between = {made, true, tickNs, copyCounts()};
                draw(between);
                if (!screen.swap(between)) return false;
            }
        }
        const Picture frame = {textures_[slot_], false, tickNs, 0};
        draw(frame);
        timer_.endFrame();
        glFlush();
        // While MidFrame is off the engine gets nothing new, so the game keeps to one texture
        // and leaves the engine's latest one alone.
        if (on) slot_ ^= 1;
        hasPrevious_ = on;
        // The next swap waits for the display anyway, and once it is back the next game frame
        // has to start at once. So this is the time for the log.
        collect(log, false);
        return screen.swap(frame);
    }

    Screen screen;

private:
    void draw(const Picture& p) {
        timer_.begin("to screen");
        screen.draw(p);
        timer_.end();
    }
    void collect(FILE* log, bool all) {
        screen.collect(log, all);
        timer_.collect(log, all);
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
    FrameTimer timer_;
    GLuint textures_[2] = {0, 0}, fbos_[2] = {0, 0}, counts_[kCounts] = {};
    unsigned nextCounts_ = 0;
    int slot_ = 0;
    bool hasPrevious_ = false;
};
