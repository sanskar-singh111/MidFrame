// Vectors, matrices and the few shapes the 3D scene is made of. No OpenGL in here.
// x points east, y up, z south. All lengths are metres.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

constexpr float kPi = 3.14159265f;

struct Vec3 { float x = 0, y = 0, z = 0; };
inline Vec3 operator+(Vec3 a, Vec3 b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
inline Vec3 operator-(Vec3 a, Vec3 b) { return {a.x - b.x, a.y - b.y, a.z - b.z}; }
inline Vec3 operator*(Vec3 a, float s) { return {a.x * s, a.y * s, a.z * s}; }
inline float dot(Vec3 a, Vec3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
inline Vec3 cross(Vec3 a, Vec3 b) { return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x}; }
inline float length(Vec3 a) { return std::sqrt(dot(a, a)); }
inline Vec3 normalize(Vec3 a) { return a * (1 / std::max(length(a), 1e-6f)); }
inline Vec3 mix(Vec3 a, Vec3 b, float t) { return a + (b - a) * t; }
inline float smooth(float t) {
    t = std::clamp(t, 0.0f, 1.0f);
    return t * t * (3 - 2 * t);
}

struct Mat4 { float m[16]; };  // column by column, as OpenGL wants it
inline Mat4 operator*(const Mat4& a, const Mat4& b) {
    Mat4 r{};
    for (int c = 0; c < 4; c++)
        for (int i = 0; i < 4; i++)
            for (int k = 0; k < 4; k++) r.m[c * 4 + i] += a.m[k * 4 + i] * b.m[c * 4 + k];
    return r;
}

// Where something is and how it is turned: three axes of length 1 and an origin.
struct Pose {
    Vec3 x{1, 0, 0}, y{0, 1, 0}, z{0, 0, 1}, at{};
    Vec3 turn(Vec3 v) const { return x * v.x + y * v.y + z * v.z; }
    Vec3 operator()(Vec3 v) const { return turn(v) + at; }
    Pose operator*(const Pose& p) const { return {turn(p.x), turn(p.y), turn(p.z), (*this)(p.at)}; }
    // Yaw 0 looks north, more turns right. Pitch above 0 looks up.
    static Pose facing(Vec3 at, float yaw, float pitch = 0) {
        const float sy = std::sin(yaw), cy = std::cos(yaw), sp = std::sin(pitch), cp = std::cos(pitch);
        const Vec3 right{cy, 0, sy}, forward{sy * cp, sp, -cy * cp};
        return {right, cross(right, forward), forward * -1, at};
    }
    Mat4 view() const {
        return {{x.x, y.x, z.x, 0, x.y, y.y, z.y, 0, x.z, y.z, z.z, 0, -dot(x, at), -dot(y, at), -dot(z, at), 1}};
    }
};

// What the painted layers of textures.h show.
enum Layer : uint8_t { kPlaster, kGrass, kAsphalt, kPaving, kBrick, kWindow, kBrickWindow, kCrate, kMetal, kTarget, kTiles, kLeaves, kDoor, kClouds, kLayers };

struct Color { uint8_t r, g, b; };
struct Look {
    Layer layer;
    Color color;
    float tile = 2;      // metres until the picture repeats
    bool whole = false;  // only whole pictures, for windows
};

struct Vertex {
    float pos[3], uv[2];
    int8_t normal[3];
    uint8_t layer;
    uint8_t color[3], glow;
};

class Mesh {
public:
    std::vector<Vertex> vertices;
    Pose pose;
    uint8_t glow = 0;

    void triangle(const Vec3 (&p)[3], const float (&uv)[3][2], Look look) {
        const Vec3 n = pose.turn(normalize(cross(p[1] - p[0], p[2] - p[0]))) * 127;
        for (int i = 0; i < 3; i++) {
            const Vec3 at = pose(p[i]);
            vertices.push_back({{at.x, at.y, at.z}, {uv[i][0], uv[i][1]}, {int8_t(n.x), int8_t(n.y), int8_t(n.z)},
                                look.layer, {look.color.r, look.color.g, look.color.b}, glow});
        }
    }
    // A corner and its two edges, right and up as seen from the front.
    void quad(Vec3 p, Vec3 right, Vec3 up, Look look) {
        float u = length(right) / look.tile, v = length(up) / look.tile;
        if (look.whole) u = std::max(1.0f, std::round(u)), v = std::max(1.0f, std::round(v));
        triangle({p, p + right, p + right + up}, {{0, v}, {u, v}, {u, 0}}, look);
        triangle({p, p + right + up, p + up}, {{0, v}, {u, 0}, {0, 0}}, look);
    }
    void box(Vec3 a, Vec3 b, Look side, Look top) {
        const float w = b.x - a.x, h = b.y - a.y, d = b.z - a.z;
        quad({a.x, a.y, b.z}, {w, 0, 0}, {0, h, 0}, side);
        quad({b.x, a.y, a.z}, {-w, 0, 0}, {0, h, 0}, side);
        quad({b.x, a.y, b.z}, {0, 0, -d}, {0, h, 0}, side);
        quad({a.x, a.y, a.z}, {0, 0, d}, {0, h, 0}, side);
        quad({a.x, b.y, b.z}, {w, 0, 0}, {0, 0, -d}, top);
        if (a.y > 0.02f || glow) quad({a.x, a.y, a.z}, {w, 0, 0}, {0, 0, d}, top);
    }
    void box(Vec3 a, Vec3 b, Look look) { box(a, b, look, look); }
    // A box whose top is smaller by "in" on every side.
    void tapered(Vec3 a, Vec3 b, Vec3 in, Look look) {
        const Vec3 low[4] = {{a.x, a.y, b.z}, {b.x, a.y, b.z}, {b.x, a.y, a.z}, {a.x, a.y, a.z}};
        const Vec3 top[4] = {{a.x + in.x, b.y, b.z - in.z}, {b.x - in.x, b.y, b.z - in.z}, {b.x - in.x, b.y, a.z + in.z}, {a.x + in.x, b.y, a.z + in.z}};
        for (int i = 0; i < 4; i++) {
            const int k = (i + 1) % 4;
            triangle({low[i], low[k], top[k]}, {{0, 1}, {1, 1}, {1, 0}}, look);
            triangle({low[i], top[k], top[i]}, {{0, 1}, {1, 0}, {0, 0}}, look);
        }
        quad(top[0], top[1] - top[0], top[3] - top[0], look);
    }
    // Around the y axis, thinner at the top if wanted.
    void column(Vec3 foot, float radius, float topRadius, float height, int sides, Look look) {
        for (int i = 0; i < sides; i++) {
            const float a = 2 * kPi * float(i) / float(sides), b = 2 * kPi * float(i + 1) / float(sides);
            const Vec3 pa{std::cos(a), 0, -std::sin(a)}, pb{std::cos(b), 0, -std::sin(b)}, up{0, height, 0};
            const float u0 = float(i) / float(sides), u1 = float(i + 1) / float(sides), v = height / look.tile;
            triangle({foot + pa * radius, foot + pb * radius, foot + up + pb * topRadius}, {{u0, v}, {u1, v}, {u1, 0}}, look);
            triangle({foot + pa * radius, foot + up + pb * topRadius, foot + up + pa * topRadius}, {{u0, v}, {u1, 0}, {u0, 0}}, look);
            triangle({foot + up, foot + up + pa * topRadius, foot + up + pb * topRadius}, {{0, 0}, {pa.x, pa.z}, {pb.x, pb.z}}, look);
        }
    }
    // Round and flat, facing along z, with one picture across its front.
    void disc(Vec3 center, float radius, float depth, int sides, Look front, Look rest) {
        const Vec3 f = center + Vec3{0, 0, depth / 2}, k = center - Vec3{0, 0, depth / 2};
        for (int i = 0; i < sides; i++) {
            const float a = 2 * kPi * float(i) / float(sides), b = 2 * kPi * float(i + 1) / float(sides);
            const Vec3 pa = Vec3{std::cos(a), std::sin(a), 0}, pb = Vec3{std::cos(b), std::sin(b), 0};
            triangle({f, f + pa * radius, f + pb * radius},
                     {{0.5f, 0.5f}, {0.5f + pa.x / 2, 0.5f - pa.y / 2}, {0.5f + pb.x / 2, 0.5f - pb.y / 2}}, front);
            triangle({k, k + pb * radius, k + pa * radius}, {{0, 0}, {pb.x, pb.y}, {pa.x, pa.y}}, rest);
            quad(k + pa * radius, (pb - pa) * radius, {0, 0, depth}, rest);
        }
    }
    // A rough ball of 20 flat sides, for trees.
    void ball(Vec3 center, float radius, Look look) {
        const float g = 1.618f;
        static const Vec3 p[12] = {{-1, g, 0}, {1, g, 0}, {-1, -g, 0}, {1, -g, 0}, {0, -1, g}, {0, 1, g},
                                   {0, -1, -g}, {0, 1, -g}, {g, 0, -1}, {g, 0, 1}, {-g, 0, -1}, {-g, 0, 1}};
        static const int sides[20][3] = {{0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10}, {0, 10, 11}, {1, 5, 9}, {5, 11, 4},
                                         {11, 10, 2}, {10, 7, 6}, {7, 1, 8}, {3, 9, 4}, {3, 4, 2}, {3, 2, 6}, {3, 6, 8},
                                         {3, 8, 9}, {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}};
        const float s = radius / std::sqrt(1 + g * g), t = radius / look.tile;
        for (const auto& f : sides) triangle({center + p[f[0]] * s, center + p[f[1]] * s, center + p[f[2]] * s}, {{0, t}, {t, t}, {t / 2, 0}}, look);
    }
    // A roof with its ridge along x, over the box's top.
    void gable(Vec3 a, Vec3 b, float height, Look roof, Look wall) {
        const float mid = (a.z + b.z) / 2, over = 0.4f, drop = over * height / ((b.z - a.z) / 2);
        const float w = b.x - a.x + 2 * over, h = height + drop, d = (b.z - a.z) / 2 + over;
        quad({a.x - over, b.y - drop, b.z + over}, {w, 0, 0}, {0, h, -d}, roof);
        quad({b.x + over, b.y - drop, a.z - over}, {-w, 0, 0}, {0, h, d}, roof);
        const float u = (b.z - a.z) / wall.tile, v = height / wall.tile;
        triangle({{b.x, b.y, b.z}, {b.x, b.y, a.z}, {b.x, b.y + height, mid}}, {{0, v}, {u, v}, {u / 2, 0}}, wall);
        triangle({{a.x, b.y, a.z}, {a.x, b.y, b.z}, {a.x, b.y + height, mid}}, {{0, v}, {u, v}, {u / 2, 0}}, wall);
    }
};
