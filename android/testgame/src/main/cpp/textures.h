// All surfaces of the 3D scene, painted by the code below when the game starts. No picture files.
// The colour of a wall or roof comes from the mesh: it tints the painting where alpha is 1.
#pragma once
#include <cmath>
#include <cstdint>
#include <vector>

#include "mesh.h"

namespace paint {

constexpr int kSize = 256;

struct Dot { float r, g, b, tint; };

inline float random(int x, int y, int seed) {
    uint32_t n = uint32_t(x) * 374761393u + uint32_t(y) * 668265263u + uint32_t(seed) * 2246822519u;
    n = (n ^ (n >> 13)) * 1274126177u;
    return float((n ^ (n >> 16)) & 0xffff) / 65535;
}
// Soft noise that repeats after the whole picture. "cells" is how many bumps fit in it.
inline float noise(float u, float v, int cells, int seed) {
    const float x = u * float(cells), y = v * float(cells);
    const int ix = int(std::floor(x)), iy = int(std::floor(y));
    const float fx = smooth(x - float(ix)), fy = smooth(y - float(iy));
    const auto at = [&](int a, int b) { return random((a % cells + cells) % cells, (b % cells + cells) % cells, seed); };
    const float top = at(ix, iy) + (at(ix + 1, iy) - at(ix, iy)) * fx;
    const float low = at(ix, iy + 1) + (at(ix + 1, iy + 1) - at(ix, iy + 1)) * fx;
    return top + (low - top) * fy;
}
inline float rough(float u, float v, int cells, int seed) {
    return 0.5f * noise(u, v, cells, seed) + 0.3f * noise(u, v, cells * 2, seed + 1) + 0.2f * noise(u, v, cells * 4, seed + 2);
}
inline Dot gray(float v, float tint = 1) { return {v, v, v, tint}; }

inline Dot brick(float u, float v) {
    const float rows = 16, row = std::floor(v * rows);
    const float x = u * 8 + (int(row) % 2 ? 0.5f : 0.0f), fx = x - std::floor(x), fy = v * rows - row;
    if (fx < 0.05f || fy < 0.12f) return gray(0.62f + 0.06f * noise(u, v, 64, 3), 0.25f);
    return gray(0.70f + 0.24f * random(int(std::floor(x)) % 8, int(row), 5) + 0.10f * (noise(u, v, 64, 6) - 0.5f));
}
inline Dot window(float u, float v, Dot wall) {
    const float x = std::fabs(u - 0.5f), y = std::fabs(v - 0.47f);
    if (v > 0.785f && v < 0.83f && x < 0.29f) return gray(0.88f, 0);  // sill
    if (x > 0.24f || y > 0.31f) return wall;
    if (x > 0.205f || y > 0.275f || x < 0.014f || std::fabs(v - 0.36f) < 0.014f) return gray(0.92f, 0);
    const float shine = std::fmod(u * 1.3f + v, 0.42f) < 0.12f ? 0.10f : 0.0f;  // two bright streaks
    const float k = 0.16f + 0.22f * (0.8f - v) + shine;
    return {k * 0.85f, k * 1.05f, k * 1.30f, 0};
}

inline Dot dot(Layer layer, float u, float v) {
    const float grain = noise(u, v, 128, 1) - 0.5f;
    switch (layer) {
        case kGrass: {
            const float k = 0.55f + 0.35f * rough(u, v, 8, 10) + 0.35f * grain;
            return {k * 1.02f, k, k * 0.85f, 1};
        }
        case kAsphalt: return gray(0.80f + 0.12f * (rough(u, v, 6, 20) - 0.5f) + 0.30f * grain);
        case kPaving: {
            const float x = u * 4 - std::floor(u * 4), y = v * 4 - std::floor(v * 4);
            if (x < 0.035f || y < 0.035f) return gray(0.55f);
            return gray(0.80f + 0.12f * random(int(u * 4), int(v * 4), 30) + 0.12f * grain);
        }
        case kBrick: return brick(u, v);
        case kWindow: return window(u, v, gray(0.90f + 0.08f * (rough(u, v, 8, 1) - 0.5f) + 0.05f * grain));
        case kBrickWindow: return window(u, v, brick(u, v));
        case kCrate: {
            const float edge = std::min(std::min(u, 1 - u), std::min(v, 1 - v));
            const float plank = v * 6 - std::floor(v * 6), wood = 0.12f * (noise(u * 0.25f, v, 64, 40) - 0.5f) + 0.06f * grain;
            const bool frame = edge < 0.11f || std::fabs(u - v) < 0.08f;
            if (frame) return gray((std::fabs(edge - 0.11f) < 0.008f ? 0.55f : 0.95f) + wood);
            return gray(plank < 0.07f ? 0.45f : 0.76f + 0.08f * random(0, int(v * 6), 41) + wood);
        }
        case kMetal: {  // few wide ribs and uneven paint: fine even ribs all look alike from one frame to the next
            const float x = u * 5 - std::floor(u * 5), edge = std::min(v, 1 - v);
            const float rib = x < 0.12f ? 0.62f + 2.4f * x : x < 0.5f ? 0.94f : x < 0.62f ? 0.94f - 2.4f * (x - 0.5f) : 0.66f;
            return gray((edge < 0.05f ? 0.80f : rib) + 0.30f * (rough(u, v, 5, 50) - 0.5f) + 0.04f * grain);
        }
        case kTarget: {
            const float d = 2 * std::sqrt((u - 0.5f) * (u - 0.5f) + (v - 0.5f) * (v - 0.5f));
            if (d < 0.20f) return {0.98f, 0.80f, 0.15f, 0};
            return int(d * 5) % 2 ? Dot{0.86f, 0.12f, 0.10f, 0} : Dot{0.96f, 0.95f, 0.92f, 0};
        }
        case kTiles: {
            const float row = std::floor(v * 8), x = u * 8 + (int(row) % 2 ? 0.5f : 0.0f), fy = v * 8 - row;
            const float line = x - std::floor(x) < 0.06f ? 0.18f : 0.0f;
            return gray(0.62f + 0.30f * (1 - fy) + 0.10f * random(int(std::floor(x)) % 8, int(row), 60) - line);
        }
        case kLeaves: return gray(0.52f + 0.50f * rough(u, v, 10, 70) + 0.25f * grain);
        case kDoor: {
            const float x = std::fabs(u - 0.5f), y = std::fabs(std::fmod(v * 2, 1.0f) - 0.5f);
            if (u > 0.84f && u < 0.90f && v > 0.50f && v < 0.56f) return {0.95f, 0.85f, 0.45f, 0};
            if (x > 0.46f || v < 0.03f) return gray(0.92f, 0);
            const bool groove = (std::fabs(x - 0.32f) < 0.015f && y < 0.38f) || (std::fabs(y - 0.38f) < 0.015f && x < 0.32f);
            return gray(groove ? 0.55f : 0.85f + 0.05f * grain);
        }
        case kClouds: return gray(rough(u, v, 4, 80));
        default: return gray(0.90f + 0.08f * (rough(u, v, 8, 1) - 0.5f) + 0.05f * grain);
    }
}

// One layer as RGBA bytes.
inline std::vector<uint8_t> layer(Layer which) {
    std::vector<uint8_t> out;
    out.reserve(kSize * kSize * 4);
    for (int y = 0; y < kSize; y++)
        for (int x = 0; x < kSize; x++) {
            const Dot d = dot(which, (float(x) + 0.5f) / kSize, (float(y) + 0.5f) / kSize);
            for (float c : {d.r, d.g, d.b, d.tint}) out.push_back(uint8_t(std::clamp(c, 0.0f, 1.0f) * 255));
        }
    return out;
}

}  // namespace paint
