// The 2D layer over the 3D scene. Everything is a box with round corners, a ring or a thick
// line, all in one call. Positions are in HUD units, 720 from top to bottom.
//
// It is drawn over every picture just before the screen gets it, and MidFrame never sees it.
// It stands still while the scene moves behind it, so a picture made from both would show
// torn edges and doubled things behind the panels.
#pragma once
#include <GLES3/gl31.h>

#include <cstdio>
#include <vector>

#include "play.h"

struct Readout {
    bool midframe = true;
    int game = -1, generated = -1;  // different pictures on the screen in the last second, -1 not known yet
    int secondsLeft = -1;         // of the 10 minute run: -1 no such run, -2 waiting for the cable to be pulled
    int stalls = 0;
    float longestStall = 0;       // seconds
};

struct Ink { float r, g, b, a = 1; };

class Hud {
public:
    template <class Program>
    void setup(Program program) {
        program_ = program(kVertex, kFragment);
        glGenVertexArrays(1, &vao_);
        glGenBuffers(1, &buffer_);
        glBindVertexArray(vao_);
        glBindBuffer(GL_ARRAY_BUFFER, buffer_);
        for (GLuint i : {0u, 1u, 2u}) {
            glEnableVertexAttribArray(i);
            glVertexAttribPointer(i, 4, GL_FLOAT, GL_FALSE, sizeof(Shape), reinterpret_cast<const void*>(i * 4 * sizeof(float)));
            glVertexAttribDivisor(i, 1);
        }
    }

    // Once per game frame, what the HUD shows now.
    void update(const Play& play, const Readout& r, float width) {
        width_ = width;
        shapes_.clear();
        map(play);
        button(r.midframe);
        speed(r);
        crosshair(play);
        controls(play);
        ammo(play);
        notes(play, r);
        glBindBuffer(GL_ARRAY_BUFFER, buffer_);
        glBufferData(GL_ARRAY_BUFFER, GLsizeiptr(shapes_.size() * sizeof(Shape)), shapes_.data(), GL_STREAM_DRAW);
    }
    // Over the picture that is bound, as often as there are pictures.
    void draw() const {
        glUseProgram(program_);
        glUniform2f(glGetUniformLocation(program_, "uSize"), width_, kHudHeight);
        glBindVertexArray(vao_);
        glEnable(GL_BLEND);
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);  // the window stays opaque
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, GLsizei(shapes_.size()));
        glDisable(GL_BLEND);
    }

private:
    // Center, half size, colour, corner radius, width of the ring or 0 for full, angle.
    struct Shape { float x, y, w, h; Ink ink; float corner, ring, angle, unused; };
    static constexpr Ink kWhite{1, 1, 1}, kPanel{0.05f, 0.07f, 0.10f, 0.72f}, kGreen{0.10f, 0.62f, 0.30f, 0.95f}, kOrange{1.0f, 0.62f, 0.16f}, kRed{0.92f, 0.20f, 0.16f};

    void box(float x, float y, float w, float h, float corner, Ink ink, float ring = 0) {
        shapes_.push_back({x + w / 2, y + h / 2, w / 2, h / 2, ink, corner, ring, 0, 0});
    }
    void circle(float x, float y, float r, Ink ink, float ring = 0) { shapes_.push_back({x, y, r, r, ink, r, ring, 0, 0}); }
    void line(float x0, float y0, float x1, float y1, float thick, Ink ink) {
        const float l = std::hypot(x1 - x0, y1 - y0);
        shapes_.push_back({(x0 + x1) / 2, (y0 + y1) / 2, (l + thick) / 2, thick / 2, ink, thick / 2, 0, std::atan2(y1 - y0, x1 - x0), 0});
    }

    // Letters are lines between points on a grid of 5 by 7: "0006" goes from 0,0 to 0,6.
    static const char* strokes(char c) {
        switch (c) {
            case '0': return "103041453616050110";
            case '1': return "112026 1636";
            case '2': return "01103041420646";
            case '3': return "0110304142331333444536 361605";
            case '4': return "36300444";
            case '5': return "40000312324345361605";
            case '6': return "413010010516364544331304";
            case '7': return "004016";
            case '8': return "103041423313020110 3344453616050413";
            case '9': return "051636454130100102133342";
            case 'A': return "0602204246 0444";
            case 'B': return "003041423303 334445360600";
            case 'C': return "4130100105163645";
            case 'D': return "00204244260600";
            case 'E': return "40000646 0333";
            case 'F': return "400006 0333";
            case 'G': return "41301001051636454323";
            case 'H': return "0006 4046 0343";
            case 'I': return "1030 2026 1636";
            case 'K': return "0006 400346";
            case 'L': return "000646";
            case 'M': return "0600234046";
            case 'N': return "06004640";
            case 'O': return "103041453616050110";
            case 'P': return "06003041423303";
            case 'R': return "06003041423303 2346";
            case 'S': return "413010010213334445361605";
            case 'T': return "0040 2026";
            case 'U': return "000516364540";
            case 'V': return "002640";
            case 'W': return "0016233640";
            case 'Y': return "002340 2326";
            case '-': return "1333";
            case '/': return "4006";
            case '.': return "2626";
            default: return "";
        }
    }
    static constexpr float kStep = 5.9f / 6;  // from one letter to the next, times the height
    static float textWidth(const char* s, float h) { return (float(std::char_traits<char>::length(s)) * kStep - (kStep - 4.0f / 6)) * h; }
    void text(const char* s, float x, float y, float h, Ink ink, float weight = 0.15f) {
        const float unit = h / 6;
        for (; *s; s++, x += kStep * h) {
            const char* p = strokes(*s);
            while (p[0] && p[1] && p[2]) {
                if (p[2] == ' ') {  // the pen goes up
                    p += 3;
                    continue;
                }
                line(x + float(p[0] - '0') * unit, y + float(p[1] - '0') * unit, x + float(p[2] - '0') * unit, y + float(p[3] - '0') * unit, h * weight, ink);
                p += 2;
            }
        }
    }
    void centered(const char* s, float x, float y, float h, Ink ink, float weight = 0.15f) { text(s, x - textWidth(s, h) / 2, y, h, ink, weight); }

    void map(const Play& play) {
        constexpr float left = 44, top = 28, size = 196, scale = size / (2 * Town::kHalf);
        const auto x = [&](float v) { return left + size / 2 + v * scale; };
        const auto y = [&](float v) { return top + size / 2 + v * scale; };
        box(left - 6, top - 6, size + 12, size + 12, 14, kPanel);
        for (float s : {-25.0f, 0.0f, 25.0f}) {
            const float w = (s == 0 ? 8.0f : 4.5f) * scale;
            box(x(s) - w / 2, top, w, size, 0, {0.42f, 0.46f, 0.52f, 0.55f});
            box(left, y(s) - w / 2, size, w, 0, {0.42f, 0.46f, 0.52f, 0.55f});
        }
        for (const Solid& h : play.town.houses) box(x(h.a.x), y(h.a.z), (h.b.x - h.a.x) * scale, (h.b.z - h.a.z) * scale, 2, {0.72f, 0.76f, 0.80f, 0.85f});
        for (const Target& t : play.targets) {
            const Vec3 at = t.at(play.time);
            circle(x(at.x), y(at.z), 4, t.stands(play.time) ? kRed : Ink{0.5f, 0.5f, 0.5f, 0.8f});
        }
        const float px = x(play.camera.at.x), py = y(play.camera.at.z), s = std::sin(play.yaw), c = std::cos(play.yaw);
        for (float side : {-1.0f, 1.0f}) line(px + s * 9, py - c * 9, px - s * 6 + side * c * 6, py + c * 6 + side * s * 6, 4.5f, kOrange);
    }

    void button(bool on) {
        const Area b = buttonArea(width_);
        box(b.x, b.y, b.w, b.h, 24, on ? kGreen : Ink{0.27f, 0.29f, 0.33f, 0.92f});
        box(b.x, b.y, b.w, b.h, 24, {1, 1, 1, 0.75f}, 3);
        const float mid = b.y + b.h / 2;
        box(b.x + 20, mid - 21, 76, 42, 21, on ? Ink{1, 1, 1, 0.95f} : Ink{0.12f, 0.13f, 0.15f, 0.95f});
        circle(b.x + (on ? 75 : 41), mid, 15, on ? Ink{0.10f, 0.62f, 0.30f} : Ink{0.62f, 0.64f, 0.68f});
        text(on ? "MIDFRAME ON" : "MIDFRAME OFF", b.x + 114, mid - 14, 28, kWhite, 0.17f);
    }

    void speed(const Readout& r) {
        const Area b = buttonArea(width_);
        const float y = b.y + b.h + 12;
        char line[32];
        box(b.x, y, b.w, 104, 24, kPanel);
        const bool known = r.game >= 0;
        snprintf(line, sizeof line, known ? "%d" : "--", r.game + r.generated);
        text(line, b.x + 200 - textWidth(line, 60), y + 22, 60, r.midframe ? Ink{0.45f, 0.95f, 0.60f} : kWhite, 0.14f);
        text("FPS ON SCREEN", b.x + 226, y + 20, 16, kWhite);
        snprintf(line, sizeof line, known ? "%d GAME" : "-- GAME", r.game);
        text(line, b.x + 226, y + 45, 16, {0.80f, 0.84f, 0.90f});
        snprintf(line, sizeof line, known ? "%d MIDFRAME" : "-- MIDFRAME", r.generated);
        text(line, b.x + 226, y + 70, 16, r.midframe ? Ink{0.45f, 0.95f, 0.60f} : Ink{0.62f, 0.66f, 0.72f});
    }

    void crosshair(const Play& play) {
        const float x = width_ / 2, y = kHudHeight / 2, open = 9 + 12 * std::exp(-float(play.time - play.shotAt) * 9);
        for (auto [dx, dy] : {std::pair{1.0f, 0.0f}, {-1.0f, 0.0f}, {0.0f, 1.0f}, {0.0f, -1.0f}}) {
            line(x + dx * open, y + dy * open, x + dx * (open + 12), y + dy * (open + 12), 5, {0, 0, 0, 0.45f});
            line(x + dx * open, y + dy * open, x + dx * (open + 12), y + dy * (open + 12), 2.5f, kWhite);
        }
        circle(x, y, 2.2f, kWhite);
        const float hit = float(play.time - play.hitAt);
        if (hit < 0.35f)
            for (float s : {-1.0f, 1.0f})
                for (float t : {-1.0f, 1.0f}) line(x + s * 13, y + t * 13, x + s * 24, y + t * 24, 4, {1, 0.35f, 0.25f, 1 - hit / 0.35f});
    }

    void controls(const Play& play) {
        const float bright = play.stickHeld ? 0.75f : 0.42f;
        circle(kStick.x, kStick.y, kStick.r, {0, 0, 0, 0.22f});
        circle(kStick.x, kStick.y, kStick.r, {1, 1, 1, bright}, 4);
        circle(kStick.x + play.stickX * 58, kStick.y + play.stickY * 58, 40, {1, 1, 1, bright});
        const Circle f = fireArea(width_);
        circle(f.x, f.y, f.r, play.fireHeld ? Ink{1, 0.55f, 0.15f, 0.75f} : Ink{0, 0, 0, 0.30f});
        circle(f.x, f.y, f.r, {1, 1, 1, 0.65f}, 4);
        circle(f.x, f.y, 20, {1, 1, 1, 0.8f}, 4);
        for (auto [dx, dy] : {std::pair{1.0f, 0.0f}, {-1.0f, 0.0f}, {0.0f, 1.0f}, {0.0f, -1.0f}}) line(f.x + dx * 14, f.y + dy * 14, f.x + dx * 30, f.y + dy * 30, 4, {1, 1, 1, 0.8f});
        if (play.manual) centered("DRAG TO LOOK", width_ * 0.70f, 330, 14, {1, 1, 1, 0.40f});
    }

    void ammo(const Play& play) {
        const float x = width_ - 330, y = 590;
        char line[24];
        box(x, y, 290, 96, 20, kPanel);
        const float load = play.reloading();
        if (load >= 0) {
            text("RELOAD", x + 24, y + 22, 26, kOrange);
            box(x + 24, y + 64, 242, 10, 5, {1, 1, 1, 0.25f});
            box(x + 24, y + 64, 242 * std::max(load, 0.05f), 10, 5, kOrange);
            return;
        }
        snprintf(line, sizeof line, "%d", play.ammo);
        text(line, x + 24, y + 22, 44, play.ammo > 5 ? kWhite : kRed, 0.14f);
        snprintf(line, sizeof line, "/%d", Play::kMagazine);
        text(line, x + 114, y + 42, 24, {0.75f, 0.80f, 0.86f});
        text("HITS", x + 200, y + 20, 14, {0.75f, 0.80f, 0.86f});
        snprintf(line, sizeof line, "%d", play.hits % 1000);
        text(line, x + 200, y + 46, 24, kOrange);
    }

    void notes(const Play& play, const Readout& r) {
        char line[48];
        const float x = width_ / 2;
        if (r.secondsLeft != -1) {
            const char* what = line;
            if (r.secondsLeft == -2) what = "UNPLUG CABLE";
            else if (r.secondsLeft == 0) what = "DONE PLUG IN";
            else snprintf(line, sizeof line, "%d S LEFT", r.secondsLeft);
            box(x - 250, 28, 500, 76, 20, kPanel);
            centered(what, x, 50, 32, kWhite);
        }
        if (!play.manual) centered("AUTO ROUTE  TOUCH TO PLAY", x, 676, 15, {1, 1, 1, 0.55f});
        if (r.stalls) {
            const Area b = buttonArea(width_);
            snprintf(line, sizeof line, "%d STALL%s UP TO %.1f S", r.stalls, r.stalls == 1 ? "" : "S", double(r.longestStall));
            box(b.x, 256, b.w, 46, 16, {0.70f, 0.08f, 0.06f, 0.90f});
            centered(line, b.x + b.w / 2, 271, 16, kWhite);
        }
    }

    static constexpr const char* kVertex = R"(#version 310 es
layout(location = 0) in vec4 aPlace;
layout(location = 1) in vec4 aInk;
layout(location = 2) in vec4 aForm;  // corner, ring, angle
uniform vec2 uSize;
out highp vec2 vAt;
flat out highp vec4 vForm;
flat out mediump vec4 vInk;
void main() {
    vec2 at = (vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0) * (aPlace.zw + 1.0);
    float c = cos(aForm.z), s = sin(aForm.z);
    vec2 p = aPlace.xy + vec2(c * at.x - s * at.y, s * at.x + c * at.y);
    vAt = at;
    vForm = vec4(aPlace.zw, aForm.xy);
    vInk = aInk;
    gl_Position = vec4(p.x / uSize.x * 2.0 - 1.0, 1.0 - p.y / uSize.y * 2.0, 0.0, 1.0);
}
)";
    static constexpr const char* kFragment = R"(#version 310 es
precision highp float;
in vec2 vAt;
flat in vec4 vForm;
flat in mediump vec4 vInk;
out vec4 oColor;
void main() {
    vec2 q = abs(vAt) - vForm.xy + vForm.z;
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - vForm.z;
    if (vForm.w > 0.0) d = abs(d + vForm.w * 0.5) - vForm.w * 0.5;
    oColor = vec4(vInk.rgb, vInk.a * clamp(0.5 - d, 0.0, 1.0));
}
)";

    std::vector<Shape> shapes_;
    float width_ = 1600;
    GLuint program_ = 0, vao_ = 0, buffer_ = 0;
};
