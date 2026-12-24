// MidFrame inside the game: two textures for the game to draw into, the engine that reads
// them directly, and both kinds of frames shown in turn.
#pragma once
#include <android/asset_manager.h>
#include <android/log.h>
#include <GLES2/gl2ext.h>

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
        // Smooth edges: each dot is drawn from 4 samples that never leave the GPU's own memory.
        const char* extensions = reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS));
        const bool smooth = extensions && strstr(extensions, "GL_EXT_multisampled_render_to_texture");
        const auto attach = reinterpret_cast<PFNGLFRAMEBUFFERTEXTURE2DMULTISAMPLEEXTPROC>(eglGetProcAddress("glFramebufferTexture2DMultisampleEXT"));
        const auto store = reinterpret_cast<PFNGLRENDERBUFFERSTORAGEMULTISAMPLEEXTPROC>(eglGetProcAddress("glRenderbufferStorageMultisampleEXT"));
        GLuint depth = 0;
        glGenRenderbuffers(1, &depth);
        glBindRenderbuffer(GL_RENDERBUFFER, depth);
        if (smooth) store(GL_RENDERBUFFER, 4, GL_DEPTH_COMPONENT24, w, h);
        else glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, w, h);
        glGenTextures(2, textures_);
        glGenFramebuffers(2, fbos_);
        for (int i = 0; i < 2; i++) {
            glBindTexture(GL_TEXTURE_2D, textures_[i]);
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glBindFramebuffer(GL_FRAMEBUFFER, fbos_[i]);
            if (smooth) attach(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures_[i], 0, 4);
            else glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures_[i], 0);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                __android_log_print(ANDROID_LOG_ERROR, "TestGame", "the game's framebuffer is not complete");
                return false;
            }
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
        swapWaiting();
        collect(log, true);
        engine_.destroy();
    }

    // Before the game draws a frame, without its HUD: that is the screen's overlay. Everything
    // in the texture is drawn over.
    void begin() {
        timer_.begin("game");
        glBindFramebuffer(GL_FRAMEBUFFER, fbos_[slot_]);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    }
    // After it. With MidFrame on, the frame between this one and the last goes to the screen
    // first. The system shows one per refresh. False if the screen is gone.
    //
    // A swap can wait until the GPU is done with the picture before. So with MidFrame on, the
    // game's own frame is drawn now but swapped in the next game frame, once the GPU has new
    // work. Everything is shown one refresh later than it could be, but the wait no longer
    // makes the next game frame late.
    bool end(int64_t tickNs, int64_t refreshNs, bool on, FILE* log) {
        const GLenum depth = GL_DEPTH_ATTACHMENT;
        glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, &depth);  // nobody needs it any more
        stalls.doing("building the frame in between");
        timer_.end();
        glFlush();  // the GPU can start now, otherwise it waits for the first swap
        GLuint made = 0, counts = 0;
        if (on) {
            timer_.begin("midframe");
            engine_.pushFrame(textures_[slot_]);
            glFlush();
            if (hasPrevious_ && !catchUp(refreshNs)) made = engine_.generate(0.5f).texture;
            timer_.end();
            if (made) counts = copyCounts();
            glFlush();
        }
        stalls.doing("giving pictures to the screen");
        if (!swapWaiting()) return false;
        if (made && !(draw({made, true, tickNs, counts}) && swapWaiting())) return false;
        draw({textures_[slot_], false, tickNs, 0});
        glFlush();
        if (!on && !swapWaiting()) return false;
        // While MidFrame is off the engine gets nothing new, so the game keeps to one texture
        // and leaves the engine's latest one alone.
        if (on) slot_ ^= 1;
        hasPrevious_ = on;
        timer_.endFrame();
        stalls.doing("reading times");
        collect(log, false);
        return true;
    }

    Screen screen;
    StallLog stalls;

private:
    // Every picture gets a refresh, so one that comes too late delays all that follow. Leaving
    // out one generated frame brings them back. If they are soon late again the phone is just
    // slower now, and the next try has to wait twice as long.
    bool catchUp(int64_t refreshNs) {
        sinceSkip_++;
        if (screen.delayNs() < int64_t(kMostRefreshes * double(refreshNs))) {
            if (sinceSkip_ > 600) patience_ = 8;
            return false;
        }
        if (sinceSkip_ < patience_) return false;
        patience_ = patience_ < 600 ? patience_ * 2 : 1200;
        sinceSkip_ = 0;
        return true;
    }
    static constexpr double kMostRefreshes = 5.4;  // from the start of a game frame to the screen, normal are just under 5
    int sinceSkip_ = 0, patience_ = 8;             // in game frames, more than it takes to see the effect

    bool draw(const Picture& p) {
        timer_.begin("to screen");
        screen.draw(p);
        timer_.end();
        waiting_ = p;
        isWaiting_ = true;
        return true;
    }
    bool swapWaiting() {
        const bool swap = isWaiting_;
        isWaiting_ = false;
        return !swap || screen.swap(waiting_);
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
    Picture waiting_ = {};  // drawn, not swapped yet
    bool isWaiting_ = false;
    int slot_ = 0;
    bool hasPrevious_ = false;
};
