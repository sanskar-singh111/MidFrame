#include "engine.h"

#include <algorithm>

namespace midframe {

// What the shaders count for one pair, and how many points of a frame have which brightness.
struct Counts { GLuint bad, total, moved; float limit, changed; };
constexpr int kShades = 16;
constexpr int kShadesLevel = 3;  // 100x45 points of a frame of 1600x720

Engine::~Engine() { destroy(); }

void Engine::destroy() {
    if (!textures_.empty()) glDeleteTextures(GLsizei(textures_.size()), textures_.data());
    for (GLuint p : programs_) glDeleteProgram(p);
    if (stats_[0]) glDeleteBuffers(2, stats_);
    if (shades_[0]) glDeleteBuffers(2, shades_);
    if (copyFbo_[0]) glDeleteFramebuffers(2, copyFbo_);
    textures_.clear();
    programs_.clear();
    levels_.clear();
    scratch_.clear();
    for (int i = 0; i < 2; i++) {
        pyramid_[i].clear();
        motion_[i].clear();
        copyFbo_[i] = 0;
        stats_[i] = shades_[i] = 0;
    }
    count_ = 0;
    hasPast_ = false;
}

GLuint Engine::compile(const ShaderLoader& load, const std::string& name) {
    const std::string src = load(name);
    if (src.empty()) {
        error_ = name + ": shader file not found";
        return 0;
    }
    const char* text = src.c_str();
    GLuint shader = glCreateShader(GL_COMPUTE_SHADER);
    glShaderSource(shader, 1, &text, nullptr);
    glCompileShader(shader);
    GLint ok = 0;
    char log[2048] = {0};
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        glGetShaderInfoLog(shader, sizeof log, nullptr, log);
        error_ = name + ": " + log;
        glDeleteShader(shader);
        return 0;
    }
    GLuint program = glCreateProgram();
    glAttachShader(program, shader);
    glLinkProgram(program);
    glDeleteShader(shader);
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    if (!ok) {
        glGetProgramInfoLog(program, sizeof log, nullptr, log);
        error_ = name + ": " + log;
        glDeleteProgram(program);
        return 0;
    }
    programs_.push_back(program);
    return program;
}

GLuint Engine::makeTexture(int w, int h, GLenum fmt, GLenum filter) {
    GLuint t = 0;
    glGenTextures(1, &t);
    glBindTexture(GL_TEXTURE_2D, t);
    glTexStorage2D(GL_TEXTURE_2D, 1, fmt, w, h);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GLint(filter));
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GLint(filter));
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    // A new texture has undefined contents; clear it through a framebuffer.
    glBindFramebuffer(GL_FRAMEBUFFER, copyFbo_[1]);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t, 0);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
        const float zero[4] = {0, 0, 0, 0};
        glClearBufferfv(GL_COLOR, 0, zero);
    }
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    textures_.push_back(t);
    return t;
}

void Engine::dispatch(int w, int h) {
    glDispatchCompute(GLuint(w + 7) / 8, GLuint(h + 7) / 8, 1);
}

void Engine::bindTexture(int unit, GLuint tex) {
    glActiveTexture(GLenum(GL_TEXTURE0 + unit));
    glBindTexture(GL_TEXTURE_2D, tex);
}

void Engine::barrier() {
    glMemoryBarrier(GL_TEXTURE_FETCH_BARRIER_BIT | GL_SHADER_IMAGE_ACCESS_BARRIER_BIT |
                    GL_SHADER_STORAGE_BARRIER_BIT | GL_BUFFER_UPDATE_BARRIER_BIT |
                    GL_FRAMEBUFFER_BARRIER_BIT);
}

bool Engine::init(const ShaderLoader& load, const Config& cfg) {
    destroy();
    error_.clear();
    cfg_ = cfg;
    if (cfg.width < 64 || cfg.height < 64) {
        error_ = "frame must be at least 64x64";
        return false;
    }
    if (!(pHud_ = compile(load, "hud.comp")) || !(pDown_ = compile(load, "down.comp")) ||
        !(pSearch_ = compile(load, "search.comp")) || !(pMedian_ = compile(load, "median.comp")) ||
        !(pWarp_ = compile(load, "warp.comp"))) {
        destroy();
        return false;
    }

    glGenFramebuffers(2, copyFbo_);
    int w = cfg.width, h = cfg.height;
    for (int l = 0; l < std::max(1, cfg.levels); l++) {
        w = (w + 1) / 2;
        h = (h + 1) / 2;
        if (l > 0 && std::min(w, h) < 8) break;
        levels_.push_back({w, h});
    }
    for (int i = 0; i < 2; i++) {
        copies_[i] = color_[i] = cfg.copyInput ? makeTexture(cfg.width, cfg.height, GL_RGBA8, GL_LINEAR) : 0;
        hud_[i] = makeTexture(cfg.width, cfg.height, GL_RGBA8, GL_LINEAR);
        for (const Level& l : levels_) {
            pyramid_[i].push_back(makeTexture(l.w, l.h, GL_RGBA8_SNORM, GL_LINEAR));
            motion_[i].push_back(makeTexture((l.w + 3) / 4, (l.h + 3) / 4, GL_RGBA16F, GL_LINEAR));
        }
    }
    for (const Level& l : levels_)
        scratch_.push_back(makeTexture((l.w + 3) / 4, (l.h + 3) / 4, GL_RGBA16F, GL_LINEAR));
    out_ = makeTexture(cfg.width, cfg.height, GL_RGBA8, GL_LINEAR);

    const Counts none = {};
    const GLuint empty[kShades] = {};
    glGenBuffers(2, stats_);
    glGenBuffers(2, shades_);
    for (int i = 0; i < 2; i++) {
        glBindBuffer(GL_SHADER_STORAGE_BUFFER, stats_[i]);
        glBufferData(GL_SHADER_STORAGE_BUFFER, sizeof none, &none, GL_DYNAMIC_COPY);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER, shades_[i]);
        glBufferData(GL_SHADER_STORAGE_BUFFER, sizeof empty, empty, GL_DYNAMIC_COPY);
    }

    if (GLenum e = glGetError()) {
        error_ = "OpenGL error " + std::to_string(e) + " while creating textures";
        destroy();
        return false;
    }
    return true;
}

void Engine::buildPyramid() {
    const GLuint empty[kShades] = {};
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, shades_[newest_]);
    glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, sizeof empty, empty);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, shades_[newest_]);
    glUseProgram(pDown_);
    bindTexture(1, hud_[newest_]);
    for (size_t l = 0; l < levels_.size(); l++) {
        bindTexture(0, l == 0 ? color_[newest_] : pyramid_[newest_][l - 1]);
        glUniform1i(0, l > 0 ? 0 : cfg_.hudLock ? 1 : 2);
        glUniform1i(1, l == std::min(size_t(kShadesLevel), levels_.size() - 1));
        glBindImageTexture(0, pyramid_[newest_][l], 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA8_SNORM);
        dispatch(levels_[l].w, levels_[l].h);
        barrier();
    }
}

void Engine::pushFrame(GLuint texture) {
    const int prev = newest_;
    newest_ ^= 1;
    count_ = std::min(count_ + 1, 2);

    if (cfg_.copyInput) {
        mark("copy");
        glBindFramebuffer(GL_READ_FRAMEBUFFER, copyFbo_[0]);
        glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, copyFbo_[1]);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, copies_[newest_], 0);
        glBlitFramebuffer(0, 0, cfg_.width, cfg_.height, 0, 0, cfg_.width, cfg_.height,
                          GL_COLOR_BUFFER_BIT, GL_NEAREST);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
    } else {
        color_[newest_] = texture;
        // The shaders count on smooth, clamped reads.
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }

    mark("hud");
    glUseProgram(pHud_);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, stats_[motionNow_]);  // did the last pair move?
    bindTexture(0, color_[count_ == 2 ? prev : newest_]);
    bindTexture(1, color_[newest_]);
    bindTexture(2, hud_[prev]);
    glBindImageTexture(0, hud_[newest_], 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA8);
    dispatch(cfg_.width, cfg_.height);
    barrier();

    mark("down");
    buildPyramid();
    mark(nullptr);

    // The motion found for the last pair becomes a hint for the next one, and its counts too.
    if (searched_) {
        motionNow_ ^= 1;
        hasPast_ = true;
    }
    searched_ = false;
}

Result Engine::generate(float t) {
    if (count_ < 2) return {color_[newest_]};
    t = std::min(std::max(t, 0.0f), 1.0f);
    const int a = newest_ ^ 1, b = newest_;
    std::vector<GLuint>& motion = motion_[motionNow_];
    const std::vector<GLuint>& past = motion_[motionNow_ ^ 1];

    const Counts zero = {};
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, stats_[motionNow_]);
    glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, sizeof zero, &zero);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, shades_[a]);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, shades_[b]);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, stats_[motionNow_ ^ 1]);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, stats_[motionNow_]);

    for (int l = int(levels_.size()) - 1; l >= 0; l--) {
        const bool coarsest = l == int(levels_.size()) - 1;
        const int gw = (levels_[l].w + 3) / 4, gh = (levels_[l].h + 3) / 4;
        mark("search", l);
        glUseProgram(pSearch_);
        bindTexture(0, pyramid_[a][l]);
        bindTexture(1, pyramid_[b][l]);
        bindTexture(2, coarsest ? past[l] : motion[l + 1]);
        bindTexture(3, past[l]);
        glUniform1f(0, t);
        glUniform1i(1, coarsest);
        glUniform1i(2, cfg_.coarseRadius);
        glUniform1i(3, l == 0);
        glUniform1f(4, cfg_.smoothness);
        glUniform1f(5, cfg_.zeroBias);
        glUniform1i(6, hasPast_);
        glBindImageTexture(0, scratch_[l], 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
        dispatch(gw, gh);
        barrier();

        mark("median", l);
        glUseProgram(pMedian_);
        bindTexture(0, scratch_[l]);
        glUniform1i(0, l == 0);
        glUniform4f(1, cfg_.cutFraction, cfg_.cutFractionChanged, cfg_.cutChange, cfg_.cutChangeFull);
        glUniform2f(2, cfg_.cutFractionCalm, cfg_.cutCalm);
        glBindImageTexture(0, motion[l], 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA16F);
        dispatch(gw, gh);
        barrier();
    }
    searched_ = true;

    mark("warp");
    glUseProgram(pWarp_);
    bindTexture(0, color_[a]);
    bindTexture(1, color_[b]);
    bindTexture(2, motion[0]);
    bindTexture(3, hud_[b]);
    glUniform1f(0, t);
    glUniform1i(1, cfg_.hudLock);
    glBindImageTexture(0, out_, 0, GL_FALSE, 0, GL_WRITE_ONLY, GL_RGBA8);
    dispatch((cfg_.width + 1) / 2, (cfg_.height + 1) / 2);  // one step per 2x2 pixels
    barrier();
    mark(nullptr);
    return {out_};
}

Stats Engine::readStats() const {
    Stats s;
    glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, stats_[motionNow_]);
    if (auto* p = static_cast<const Counts*>(
            glMapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, sizeof(Counts), GL_MAP_READ_BIT))) {
        s.badBlocks = p->bad;
        s.totalBlocks = p->total;
        s.changed = p->changed;
        s.sceneCut = float(p->bad) > p->limit * float(std::max(p->total, 1u));
        glUnmapBuffer(GL_SHADER_STORAGE_BUFFER);
    }
    return s;
}

}  // namespace midframe
