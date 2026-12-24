// The place of the 3D scene: a small training town of 100 by 100 metres, 16 blocks between
// streets, a wall around it and hills behind. Everything that stands still is in here.
#pragma once
#include <vector>

#include "mesh.h"

struct Solid { Vec3 a, b; };  // nobody walks or shoots through it

class Town {
public:
    Mesh mesh;
    std::vector<Solid> solids;   // everything solid
    std::vector<Solid> houses;   // the big ones, for the map

    static constexpr float kHalf = 51;  // the wall

    Town() {
        ground();
        hills();
        wall();
        // From west to east in each row, the rows from north to south.
        cottage(-43, -42, -30, -33, {196, 120, 92});
        cottage(-42, -29.5f, -31, -28.5f + 0.5f, {0, 0, 0}, false);
        house(-22, -44, -8, -28, 4, kWindow, {226, 218, 200});
        house(8, -44, 22, -28, 3, kBrickWindow, {178, 96, 76});
        park();
        house(-44, -22, -28, -8, 4, kWindow, {222, 150, 104});
        square();
        house(8, -22, 22, -8, 5, kWindow, {150, 176, 196});
        house(28, -22, 44, -8, 6, kBrickWindow, {150, 84, 72});
        range();
        house(-22, 8, -8, 22, 3, kWindow, {232, 200, 120});
        house(8, 8, 22, 22, 4, kBrickWindow, {190, 112, 82});
        yard();
        cottage(-43, 30, -31, 40, {120, 146, 170});
        house(-22, 28, -8, 44, 3, kBrickWindow, {168, 104, 88});
        house(8, 28, 22, 44, 4, kWindow, {204, 196, 214});
        house(28, 28, 44, 44, 3, kWindow, {164, 196, 156});
        street();
    }

private:
    static constexpr Look kGray{kPlaster, {150, 150, 152}, 3};
    static constexpr Look kDark{kPlaster, {52, 54, 60}, 2};
    static constexpr Look kWood{kCrate, {196, 150, 96}, 1.2f, true};

    void solid(Vec3 a, Vec3 b, Look side, Look top) {
        mesh.box(a, b, side, top);
        solids.push_back({a, b});
    }
    void solid(Vec3 a, Vec3 b, Look look) { solid(a, b, look, look); }
    // Flat on the ground, higher ones over lower ones.
    void patch(float x0, float z0, float x1, float z1, float y, Look look) {
        mesh.quad({x0, y, z1}, {x1 - x0, 0, 0}, {0, 0, z0 - z1}, look);
    }

    void ground() {
        patch(-150, -150, 150, 150, -0.12f, {kGrass, {112, 146, 70}, 6});
        patch(-kHalf, -kHalf, kHalf, kHalf, 0, {kPaving, {176, 170, 160}, 3});
        const Look road{kAsphalt, {96, 98, 104}, 4}, white{kPlaster, {236, 234, 226}, 2};
        patch(-4, -kHalf, 4, kHalf, 0.02f, road);
        patch(-kHalf, -4, kHalf, 4, 0.03f, road);
        for (float s : {-25.0f, 25.0f}) {
            patch(s - 2, -kHalf, s + 2, kHalf, 0.02f, road);
            patch(-kHalf, s - 2, kHalf, s + 2, 0.03f, road);
        }
        for (float d = 7; d < 48; d += 4)  // the line in the middle, not where roads meet
            for (float s : {-1.0f, 1.0f}) {
                if (std::fabs(d - 25) < 4) continue;
                patch(-0.08f, s * d - 1, 0.08f, s * d + 1, 0.05f, white);
                patch(s * d - 1, -0.08f, s * d + 1, 0.08f, 0.05f, white);
            }
        for (int i = 0; i < 7; i++)  // crossings
            for (float s : {-1.0f, 1.0f}) {
                const float at = -3.3f + 1.1f * float(i);
                patch(at - 0.25f, s * 5.6f - 1, at + 0.25f, s * 5.6f + 1, 0.05f, white);
                patch(s * 5.6f - 1, at - 0.25f, s * 5.6f + 1, at + 0.25f, 0.05f, white);
            }
    }
    void wall() {
        const Look brick{kBrick, {204, 178, 150}, 2}, cap{kPlaster, {222, 216, 204}, 3}, band{kPlaster, {64, 124, 158}, 3};
        for (float s : {-1.0f, 1.0f}) {
            const float at = s * kHalf;
            solid({-kHalf - 0.4f, 0, at - 0.2f}, {kHalf + 0.4f, 2.5f, at + 0.2f}, brick, cap);
            solid({at - 0.2f, 0, -kHalf}, {at + 0.2f, 2.5f, kHalf}, brick, cap);
            mesh.box({-kHalf, 1.55f, at - 0.22f}, {kHalf, 1.85f, at + 0.22f}, band);
            mesh.box({at - 0.22f, 1.55f, -kHalf}, {at + 0.22f, 1.85f, kHalf}, band);
            for (float d = -48; d <= 48; d += 8) {  // pillars
                mesh.box({d - 0.35f, 0, at - 0.38f}, {d + 0.35f, 2.8f, at + 0.38f}, cap);
                mesh.box({at - 0.38f, 0, d - 0.35f}, {at + 0.38f, 2.8f, d + 0.35f}, cap);
            }
        }
    }
    void hills() {
        constexpr int n = 40;
        const auto at = [](int i, int ring) {
            const float a = 2 * kPi * float(i % n) / n, r = ring == 0 ? 84.0f : ring == 1 ? 118.0f : 165.0f;
            const float h = ring == 0 ? -1.0f : ring == 1 ? 7 + 5 * std::sin(a * 3) + 3 * std::sin(a * 7 + 1) : 24 + 11 * std::sin(a * 4 + 2) + 6 * std::sin(a * 9);
            return Vec3{r * std::cos(a), h, -r * std::sin(a)};
        };
        for (int ring = 0; ring < 2; ring++)
            for (int i = 0; i < n; i++) {
                const Look look = ring ? Look{kGrass, {92, 118, 84}, 12} : Look{kGrass, {104, 138, 72}, 12};
                const Vec3 a = at(i, ring), b = at(i + 1, ring), c = at(i + 1, ring + 1), d = at(i, ring + 1);
                mesh.triangle({b, a, d}, {{0, 0}, {1, 0}, {1, 3}}, look);
                mesh.triangle({b, d, c}, {{0, 0}, {1, 3}, {0, 3}}, look);
            }
    }

    // Flat roof, windows on every floor, a band between them, a door to each street.
    void house(float x0, float z0, float x1, float z1, int floors, Layer walls, Color color) {
        const float h = 3.0f * float(floors);
        const Look roof{kPaving, {128, 126, 124}, 6}, trim{kPlaster, {224, 220, 212}, 3};
        const Color dark{uint8_t(color.r * 0.72f), uint8_t(color.g * 0.72f), uint8_t(color.b * 0.74f)};
        solid({x0, 0, z0}, {x1, h, z1}, {walls, color, 3, true}, roof);
        houses.push_back({{x0, 0, z0}, {x1, h, z1}});
        mesh.box({x0 - 0.12f, 0, z0 - 0.12f}, {x1 + 0.12f, 0.55f, z1 + 0.12f}, {kPlaster, dark, 3});
        mesh.box({x0 - 0.15f, 2.92f, z0 - 0.15f}, {x1 + 0.15f, 3.10f, z1 + 0.15f}, trim);
        for (float s : {0.0f, 1.0f}) {  // the edge of the roof
            const float x = x0 + s * (x1 - x0), z = z0 + s * (z1 - z0);
            mesh.box({x - 0.18f, h, z0 - 0.18f}, {x + 0.18f, h + 0.7f, z1 + 0.18f}, trim);
            mesh.box({x0 - 0.18f, h, z - 0.18f}, {x1 + 0.18f, h + 0.7f, z + 0.18f}, trim);
        }
        mesh.box({x0 + 3, h, z0 + 3}, {x0 + 5.5f, h + 1.6f, z0 + 5}, {kMetal, {170, 172, 176}, 2}, kGray);
        mesh.box({x1 - 5, h, z1 - 6}, {x1 - 2.5f, h + 2.4f, z1 - 3}, {kPlaster, dark, 3}, roof);
        const float mx = (x0 + x1) / 2, mz = (z0 + z1) / 2;
        const Look door{kDoor, {84, 62, 50}, 2.4f, true}, awning{kMetal, {color.g, uint8_t(color.r / 2), 60}, 1};
        for (float s : {-1.0f, 1.0f}) {
            const float x = s < 0 ? x0 : x1, z = s < 0 ? z0 : z1;
            mesh.box({mx - 0.75f, 0, z - 0.14f}, {mx + 0.75f, 2.4f, z + 0.14f}, door);
            mesh.box({x - 0.14f, 0, mz - 0.75f}, {x + 0.14f, 2.4f, mz + 0.75f}, door);
            mesh.box({mx - 1.6f, 2.5f, std::min(z, z + s * 1.3f)}, {mx + 1.6f, 2.62f, std::max(z, z + s * 1.3f)}, awning);
            mesh.box({std::min(x, x + s * 1.3f), 2.5f, mz - 1.6f}, {std::max(x, x + s * 1.3f), 2.62f, mz + 1.6f}, awning);
        }
    }
    // One floor and a tiled roof with the ridge from west to east.
    void cottage(float x0, float z0, float x1, float z1, Color roof, bool full = true) {
        if (!full) {  // a hedge
            solid({x0, 0, z0}, {x1, 1.1f, z1}, {kLeaves, {70, 112, 52}, 1.5f});
            return;
        }
        solid({x0, 0, z0}, {x1, 3, z1}, {kWindow, {240, 232, 214}, 3, true});
        houses.push_back({{x0, 0, z0}, {x1, 5, z1}});
        mesh.gable({x0, 0, z0}, {x1, 3, z1}, 2.8f, {kTiles, roof, 2}, {kPlaster, {240, 232, 214}, 3});
        mesh.box({x0 + 2, 3.5f, z0 + 2}, {x0 + 2.9f, 6.4f, z0 + 2.9f}, {kBrick, {170, 92, 74}, 2});
        const float mx = (x0 + x1) / 2;
        for (float z : {z0, z1}) mesh.box({mx - 0.6f, 0, z - 0.1f}, {mx + 0.6f, 2.2f, z + 0.1f}, {kDoor, {96, 120, 96}, 2.2f, true});
    }

    void tree(float x, float z, float size) {
        mesh.column({x, 0, z}, 0.16f * size, 0.10f * size, 2.0f * size, 6, {kCrate, {112, 82, 58}, 2});
        solids.push_back({{x - 0.2f, 0, z - 0.2f}, {x + 0.2f, 2.5f, z + 0.2f}});
        const Look leaves{kLeaves, {92, 142, 62}, 2.5f}, light{kLeaves, {116, 164, 70}, 2.5f};
        mesh.ball({x, 2.7f * size, z}, 1.35f * size, leaves);
        mesh.ball({x + 0.7f * size, 3.3f * size, z + 0.3f * size}, 0.95f * size, light);
        mesh.ball({x - 0.6f * size, 3.4f * size, z - 0.4f * size}, 0.85f * size, light);
    }
    void lamp(float x, float z, float armX, float armZ) {
        mesh.column({x, 0, z}, 0.09f, 0.06f, 4.6f, 6, kDark);
        const float ax = x + armX, az = z + armZ;
        mesh.box({std::min(x, ax) - 0.05f, 4.5f, std::min(z, az) - 0.05f}, {std::max(x, ax) + 0.05f, 4.6f, std::max(z, az) + 0.05f}, kDark);
        mesh.box({ax - 0.22f, 4.38f, az - 0.22f}, {ax + 0.22f, 4.5f, az + 0.22f}, {kPlaster, {250, 240, 200}, 2});
        solids.push_back({{x - 0.1f, 0, z - 0.1f}, {x + 0.1f, 4.5f, z + 0.1f}});
    }
    void crate(float x, float y, float z, float s) {
        solid({x - s / 2, y, z - s / 2}, {x + s / 2, y + s, z + s / 2}, {kCrate, {196, 150, 96}, s, true});
    }
    void container(float x0, float y, float z0, float x1, float z1, Color color) {
        solid({x0, y, z0}, {x1, y + 2.6f, z1}, {kMetal, color, 2.6f}, {kMetal, {uint8_t(color.r * 0.8f), uint8_t(color.g * 0.8f), uint8_t(color.b * 0.8f)}, 2.6f});
    }
    void car(float x, float z, bool alongX, Color color) {
        const Look paint{kPlaster, color, 6}, glass{kPlaster, {58, 74, 92}, 6}, tire{kPlaster, {34, 34, 38}, 2}, rim{kPlaster, {170, 172, 178}, 2};
        mesh.pose = Pose::facing({x, 0, z}, alongX ? 0 : kPi / 2);  // its front is at x > 0 in here
        mesh.box({-2.1f, 0.34f, -0.86f}, {2.1f, 0.62f, 0.86f}, paint);
        mesh.tapered({-2.1f, 0.62f, -0.86f}, {2.1f, 0.94f, 0.86f}, {0.12f, 0, 0.08f}, paint);
        mesh.tapered({-1.55f, 0.94f, -0.76f}, {1.05f, 1.42f, 0.76f}, {0.45f, 0, 0.12f}, glass);
        mesh.box({-1.12f, 1.41f, -0.65f}, {0.62f, 1.47f, 0.65f}, paint);
        for (float side : {-1.0f, 1.0f}) {
            for (float l : {-1.3f, 1.3f}) {
                mesh.disc({l, 0.34f, side * 0.80f}, 0.34f, 0.24f, 12, tire, tire);
                mesh.disc({l, 0.34f, side * 0.80f}, 0.17f, 0.27f, 8, rim, rim);
            }
            mesh.box({2.05f, 0.60f, side * 0.62f - 0.16f}, {2.13f, 0.76f, side * 0.62f + 0.16f}, {kPlaster, {252, 246, 214}, 2});
            mesh.box({-2.13f, 0.60f, side * 0.64f - 0.14f}, {-2.05f, 0.76f, side * 0.64f + 0.14f}, {kPlaster, {206, 36, 32}, 2});
        }
        mesh.pose = {};
        if (alongX) solids.push_back({{x - 2.1f, 0, z - 0.9f}, {x + 2.1f, 1.4f, z + 0.9f}});
        else solids.push_back({{x - 0.9f, 0, z - 2.1f}, {x + 0.9f, 1.4f, z + 2.1f}});
    }
    void barrier(float x, float z, bool alongX) {
        const float l = 1.1f, w = 0.2f;
        const Vec3 a = alongX ? Vec3{x - l, 0, z - w} : Vec3{x - w, 0, z - l}, b = alongX ? Vec3{x + l, 0.95f, z + w} : Vec3{x + w, 0.95f, z + l};
        solid(a, b, {kPlaster, {206, 200, 188}, 2});
        mesh.box({a.x - 0.01f, 0.55f, a.z - 0.01f}, {b.x + 0.01f, 0.75f, b.z + 0.01f}, {kPlaster, {220, 92, 40}, 2});
    }

    void park() {  // north east
        patch(28, -44, 44, -28, 0.06f, {kGrass, {120, 158, 74}, 4});
        for (float x : {29.5f, 33.0f, 38.5f, 42.5f}) tree(x, -42, 1.1f + 0.05f * x / 10);
        tree(42.6f, -36, 1.2f);
        tree(29.4f, -36.5f, 1.0f);
        crate(41, 0.06f, -30.2f, 1.1f);
        crate(30.0f, 0.06f, -31.0f, 0.9f);
    }
    void square() {  // north west of the centre
        patch(-22, -22, -8, -8, 0.05f, {kPaving, {206, 188, 160}, 5});
        solid({-16.6f, 0, -16.6f}, {-13.4f, 0.9f, -13.4f}, {kPlaster, {190, 186, 178}, 3});
        mesh.box({-15.7f, 0.9f, -15.7f}, {-14.3f, 1.5f, -14.3f}, {kPlaster, {212, 208, 200}, 3});
        mesh.column({-15, 1.5f, -15}, 0.55f, 0.18f, 5.2f, 4, {kPlaster, {222, 214, 196}, 3});
        for (float x : {-20.5f, -9.5f})
            for (float z : {-20.5f, -9.5f}) tree(x, z, 1.05f);
        for (float z : {-18.5f, -11.5f}) solid({-16.2f, 0, z - 0.25f}, {-13.8f, 0.5f, z + 0.25f}, {kCrate, {170, 122, 80}, 2.4f});
    }
    void range() {  // west, where targets slide in front of a wall of sandbags
        patch(-44, 8, -28, 22, 0.05f, {kGrass, {186, 164, 104}, 4});
        solid({-29.0f, 0, 8.4f}, {-28.3f, 2.2f, 21.6f}, {kCrate, {180, 140, 92}, 2.2f, true});
        for (float x : {-41.5f, -36.5f, -31.5f}) solid({x - 1, 0, 19.8f}, {x + 1, 0.9f, 20.4f}, {kPaving, {198, 180, 132}, 1.8f});
        crate(-43, 0, 14, 1.2f);
        crate(-29.9f, 0, 17, 1.2f);
        crate(-29.9f, 1.2f, 17, 0.8f);
    }
    void yard() {  // east, containers
        patch(28, 8, 44, 22, 0.05f, {kAsphalt, {134, 130, 124}, 4});
        container(37.5f, 0, 9, 43.5f, 11.4f, {58, 110, 160});
        container(37.0f, 2.6f, 9.1f, 43.0f, 11.5f, {196, 84, 52});
        container(41, 0, 14, 43.4f, 20, {74, 140, 96});
        container(29, 0, 9, 35, 11.4f, {206, 160, 60});
        crate(29.6f, 0, 20.8f, 1.3f);
        crate(31.1f, 0, 21.0f, 1.1f);
        crate(29.8f, 1.3f, 20.8f, 0.9f);
        crate(38.4f, 0, 20.9f, 1.3f);
    }
    void street() {
        for (float d : {12.0f, 20.0f, 33.0f, 43.0f}) {
            lamp(-5, d, 1.6f, 0);
            lamp(5, -d, -1.6f, 0);
            lamp(-d, -5, 0, 1.6f);
            lamp(d, 5, 0, -1.6f);
        }
        for (float d : {15.5f, 37.0f}) {
            tree(6.4f, d, 0.9f);
            tree(-6.4f, -d, 0.95f);
            tree(d, -6.4f, 0.9f);
            tree(-d, 6.4f, 0.95f);
        }
        car(2.9f, 13, false, {188, 44, 40});
        car(-2.9f, 9.5f, false, {226, 226, 222});
        car(-2.9f, -14, false, {52, 92, 156});
        car(2.9f, -33, false, {232, 176, 48});
        car(13, -2.9f, true, {60, 128, 108});
        car(44, 2.9f, true, {214, 214, 210});
        car(-13, 2.9f, true, {64, 66, 74});
        car(-37, -2.9f, true, {190, 90, 48});
        barrier(-2.4f, -10.5f, true);
        barrier(2.4f, -10.5f, true);
        barrier(39.5f, -2.0f, false);
        for (float z : {-3.0f, 11.0f}) crate(50, 0, z, 1.2f);
        crate(-50, 0, 9, 1.2f);
        crate(-50, 1.2f, 9, 0.8f);
        crate(-49.8f, 0, 16.5f, 1.3f);
    }
};
