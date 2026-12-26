// MidFrame engine: builds an in-between frame from two captured frames.
//
// Runs on OpenGL ES 3.1 compute only (no extensions), so the same code and the
// same shaders run on the Linux test bench and inside an Android app.
//
// Usage:
//   Engine e;
//   e.init(shaderDir or loader, {width, height});
//   e.pushFrame(tex0);            // any RGB(A) texture of width x height;
//   e.pushFrame(tex1);            // copied, so it can be reused straight away
//   Result r = e.generate(0.5f);  // frame halfway between tex0 and tex1
//
// The caller owns the context and must keep it current on the calling thread.
#pragma once
#include <GLES3/gl31.h>

#include <functional>
#include <string>
#include <vector>

namespace midframe {

struct Config {
    int width = 0;
    int height = 0;
    // Motion is searched on a pyramid. Level 0 is half the frame size.
    // Reach in full-resolution pixels is about 2 * coarseRadius * 2^(levels-1).
    int levels = 5;
    int coarseRadius = 4;
    // Cost added per level-0 pixel of difference from the neighbourhood motion.
    // Higher = smoother motion, lower = follows small objects better.
    float smoothness = 0.0008f;
    // Extra cost for moving at all. Keeps HUD, menus and flat areas still.
    float zeroBias = 0.0015f;
    // Fraction of blocks that must disagree with their neighbours before the pair
    // is treated as a scene cut and no frame is generated. Very fast turns come close to it.
    float cutFraction = 0.295f;
    // The limit falls to this one while the change of the brightness goes from the first to
    // the second value. 0 is the same brightness everywhere, 2 is nothing in common.
    float cutFractionChanged = 0.15f;
    float cutChange = 0.35f, cutChangeFull = 0.6f;
    // The limit is at most this if the pair before had almost no such blocks: at most 0.007
    // in 55 camera jumps of a racing game, at least 0.011 in turns that come near the limit.
    // The highest normal pair after a calm one has 0.187 to 0.203. The same pair can differ
    // by 0.022 from one computer to another and with the start of the run.
    float cutFractionCalm = 0.23f, cutCalm = 0.008f;
    bool hudLock = true;
    // Copy every pushed frame. Turn off to save a pass, but then a pushed texture
    // must stay unchanged until the next frame has been pushed and the frame
    // between the two has been generated. Two textures used in turn are enough.
    bool copyInput = true;
};

struct Result {
    GLuint texture = 0;  // GL_RGBA8, owned by the engine, valid until the next call
};

struct Stats {
    unsigned badBlocks = 0;
    unsigned totalBlocks = 0;
    float changed = 0;      // how differently the brightness is spread, 0 to 2
    bool sceneCut = false;  // the engine showed a real frame instead of a guess
};

class Engine {
public:
    // Returns the text of a shader file, e.g. "warp.comp".
    using ShaderLoader = std::function<std::string(const std::string&)>;

    ~Engine();
    bool init(const ShaderLoader& load, const Config& cfg);
    void pushFrame(GLuint texture);
    Result generate(float t);
    // Waits for the GPU. Use it for tests and debugging, not in the live path.
    Stats readStats() const;
    void destroy();

    // Optional, for profiling: called before each GPU pass, and with a null name
    // after the last pass of pushFrame and generate. Level is the pyramid level.
    std::function<void(const char* pass, int level)> onPass;

    const Config& config() const { return cfg_; }
    const std::string& error() const { return error_; }

private:
    struct Level { int w, h; };

    GLuint compile(const ShaderLoader& load, const std::string& name);
    GLuint makeTexture(int w, int h, GLenum fmt, GLenum filter);
    void buildPyramid();
    void mark(const char* pass, int level = 0) const { if (onPass) onPass(pass, level); }
    static void dispatch(int w, int h);
    static void bindTexture(int unit, GLuint tex);
    static void barrier();

    Config cfg_;
    std::string error_;
    std::vector<Level> levels_;
    int newest_ = 0;  // index of the latest frame in the pairs below
    int count_ = 0;   // frames received so far, saturates at 2
    bool searched_ = false;

    GLuint color_[2] = {0, 0};    // the two latest frames
    GLuint copies_[2] = {0, 0};   // our copies of them, if copyInput is on
    GLuint hud_[2] = {0, 0};
    std::vector<GLuint> pyramid_[2];
    // One vector per 4x4 block of each level, in that level's pixels.
    std::vector<GLuint> motion_[2], scratch_;
    int motionNow_ = 0;  // which of the two belongs to this pair, also for stats_
    bool hasPast_ = false;

    GLuint out_ = 0, stats_[2] = {0, 0}, shades_[2] = {0, 0}, copyFbo_[2] = {0, 0};
    GLuint pHud_ = 0, pDown_ = 0, pSearch_ = 0, pMedian_ = 0, pWarp_ = 0;
    std::vector<GLuint> textures_, programs_;
};

}  // namespace midframe
