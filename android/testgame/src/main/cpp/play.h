// The game in the 3D scene: who stands where, what the targets do and what a finger does.
// Nobody touches it: the camera follows a fixed route of exactly 60 seconds, round and round,
// and shoots at fixed moments. So every measured minute shows the same things.
#pragma once
#include <array>
#include <mutex>
#include <vector>

#include "town.h"

// The picture as the HUD sees it: 720 high, from the top left, as wide as the screen is.
constexpr float kHudHeight = 720;
struct Area {
    float x, y, w, h;
    bool holds(float px, float py) const { return px >= x && px <= x + w && py >= y && py <= y + h; }
};
inline Area buttonArea(float width) { return {width - 500, 28, 460, 100}; }
struct Circle {
    float x, y, r;
    bool holds(float px, float py) const { return std::hypot(px - x, py - y) <= r; }
};
constexpr Circle kStick{190, 555, 95};
inline Circle fireArea(float width) { return {width - 150, 480, 64}; }

struct Target {
    Vec3 a, b;           // slides from here to there and back
    float period;        // seconds, a fraction of 60 so that every round is the same
    float phase = 0;
    bool flies = false;  // a drone, it circles around a at the distance of b.x and the height of a
    double hitAt = -100;

    static constexpr float kRadius = 0.62f, kDownFor = 4;
    Vec3 at(double t) const {
        const float turn = 2 * kPi * float(std::fmod(t / period, 1.0)) + phase;
        if (flies) return a + Vec3{b.x * std::cos(turn), 0.5f * std::sin(turn * 2), b.x * std::sin(turn)};
        return mix(a, b, 0.5f + 0.5f * std::sin(turn));
    }
    // 0 stands, 1 lies on its back.
    float down(double t) const {
        const float since = float(t - hitAt);
        return smooth(since / 0.25f) * (1 - smooth((since - kDownFor + 0.6f) / 0.6f));
    }
    bool stands(double t) const { return t - hitAt > kDownFor || t < hitAt; }
};

class Play {
public:
    static constexpr double kRound = 60;
    static constexpr int kMagazine = 30;
    static constexpr float kEyes = 1.65f, kReload = 1.5f;

    const Town town;
    std::vector<Target> targets = {
        {{-3, 1.5f, -9.2f}, {3, 1.5f, -9.2f}, 5},                 // 0 main street, behind the crossing
        {{35.5f, 1.5f, -3}, {35.5f, 1.5f, 3}, 4},                 // 1 east end of the cross street
        {{30, 1.5f, 15.5f}, {37, 1.5f, 15.5f}, 6},                // 2 between the containers
        {{49.3f, 1.5f, 22}, {49.3f, 1.5f, 28}, 5},                // 3 at the east wall
        {{45, 1.5f, -29}, {49, 1.5f, -29}, 4},                    // 4 north end of the east path
        {{38, 7.5f, 1}, {4.5f, 0, 0}, 10, 0, true},               // 5 a drone over the cross street
        {{32, 1.6f, -36}, {40, 1.6f, -36}, 6},                    // 6 in the park
        {{-33, 1.5f, -27}, {-33, 1.5f, -23}, 4},                  // 7 west end of the north lane
        {{-18, 1.5f, -11}, {-12, 1.5f, -11}, 6},                  // 8 on the square
        {{-49.4f, 1.5f, -3}, {-49.4f, 1.5f, 3}, 5},               // 9 at the west wall
        {{-41, 1.5f, 11}, {-31, 1.5f, 11}, 7.5f},                 // 10 the range
        {{-31, 1.5f, 14}, {-41, 1.5f, 14}, 10},                   // 11 the range, second row
        {{9.5f, 1.5f, 23}, {9.5f, 1.5f, 27}, 4},                  // 12 east of the start
        {{-15, 8.5f, -15}, {6, 0, 0}, 12, 1, true},               // 13 a drone over the square
    };

    // What the picture shows.
    Pose camera;
    float pitch = 0, yaw = 0;
    double time = 0;            // since the start
    float walked = 0;           // metres, for the steps
    int ammo = kMagazine, hits = 0;
    double shotAt = -100, hitAt = -100, reloadAt = -100;
    bool manual = false;
    float stickX = 0, stickY = 0;
    bool stickHeld = false, fireHeld = false;

    Play() {
        plan();
        camera = onRoute(0);
    }

    // From the thread that gets the touches. True if the finger let go of the MidFrame button.
    enum Touch { kDown, kMove, kUp, kCancel };
    bool touch(int id, Touch what, float x, float y, float width) {
        std::lock_guard<std::mutex> hold(mutex_);
        if (id < 0 || id >= int(fingers_.size())) return false;
        Finger& f = fingers_[size_t(id)];
        if (what == kDown) {
            f = {};
            f.downX = f.x = x;
            f.downY = f.y = y;
            f.does = buttonArea(width).holds(x, y) ? kButton : fireArea(width).holds(x, y) ? kFire : x < width * 0.4f ? kWalk : kLook;
            f.fires = f.does == kFire;
            f.downAt = -1;  // the game's next step fills it in
            return false;
        }
        if (f.does == kNothing) return false;
        if (f.does == kLook || f.does == kFire) {
            lookX_ += x - f.x;
            lookY_ += y - f.y;
        }
        f.x = x;
        f.y = y;
        f.moved = f.moved || std::hypot(x - f.downX, y - f.downY) > 14;
        if (what == kMove) return false;
        const bool pressed = what == kUp && f.does == kButton && buttonArea(width).holds(x, y);
        if (what == kUp && f.does == kLook && !f.moved) taps_++;  // a tap shoots
        f.does = kNothing;
        return pressed;
    }

    // One frame further. "now" is in seconds since the start.
    void step(double now) {
        const float dt = float(std::clamp(now - time, 0.0, 0.1));
        const double before = time;
        time = now;
        const Hand hand = readFingers();
        if (hand.plays) {
            manual = true;
            lastTouch_ = now;
        } else if (manual && now - lastTouch_ > kBackAfter) {
            manual = false;
        }
        if (reloading() > 1) {  // done
            ammo = kMagazine;
            reloadAt = -100;
        }
        if (!manual) {
            camera = onRoute(now);
            walked = float(std::fmod(now, kRound)) * speed_;
            for (const Aim& a : aims_)
                for (int i = 0; i < a.shots; i++) {
                    const double at = a.from + kAimTime + 0.15 + 0.16 * i;
                    if (std::fmod(before, kRound) < at && at <= std::fmod(now, kRound)) shoot();
                }
            return;
        }
        yaw += hand.lookX * kLookSpeed;
        pitch = std::clamp(pitch - hand.lookY * kLookSpeed, -1.2f, 1.2f);
        walk(hand, dt);
        camera = Pose::facing({camera.at.x, kEyes + bob(), camera.at.z}, yaw, pitch);
        for (int i = 0; i < hand.taps; i++) shoot();
        if (hand.fires && now - shotAt > 0.12) shoot();
    }

    // 0 to 1 while a new magazine goes in, below 0 if not.
    float reloading() const { return reloadAt < 0 ? -1.0f : float((time - reloadAt) / kReload); }
    double roundTime() const { return std::fmod(time, kRound); }
    // The free way from a point, up to "most" metres.
    float reach(Vec3 from, Vec3 dir, float most) const {
        for (const Solid& s : town.solids) {
            float near = 0, far = most;
            for (auto [o, d, a, b] : {std::array<float, 4>{from.x, dir.x, s.a.x, s.b.x}, {from.y, dir.y, s.a.y, s.b.y}, {from.z, dir.z, s.a.z, s.b.z}}) {
                if (std::fabs(d) < 1e-6f) {
                    if (o < a || o > b) near = most + 1;
                    continue;
                }
                const float p = (a - o) / d, q = (b - o) / d;
                near = std::max(near, std::min(p, q));
                far = std::min(far, std::max(p, q));
            }
            if (near < far) most = std::min(most, near);
        }
        return most;
    }

private:
    enum Does { kNothing, kButton, kFire, kWalk, kLook };
    struct Finger {
        Does does = kNothing;
        float downX = 0, downY = 0, x = 0, y = 0;
        double downAt = 0;
        bool moved = false, fires = false;
    };
    struct Hand { bool plays = false, fires = false; float walkX = 0, walkY = 0, lookX = 0, lookY = 0; int taps = 0; };
    struct Aim { double from, to; int target, shots; };

    static constexpr double kAimTime = 0.9, kBackAfter = 5;
    static constexpr float kLookSpeed = 0.0042f, kWalkSpeed = 5.5f, kBody = 0.45f;

    // Once around, 30 shots, so every round also starts with a full magazine.
    const std::vector<Aim> aims_ = {
        {0.8, 3.4, 0, 3},   {5.4, 8.0, 1, 3},     {9.6, 12.3, 2, 3},  {13.9, 16.3, 3, 2}, {17.9, 20.3, 5, 2}, {21.0, 23.6, 4, 3},
        {27.2, 29.6, 6, 3}, {35.4, 37.9, 7, 2},   {38.9, 41.3, 8, 3}, {44.3, 46.6, 9, 2}, {47.6, 50.2, 10, 2}, {56.0, 58.4, 12, 2},
    };

    // The route: straight lines between these corners, each corner cut off by a curve.
    void plan() {
        const Vec3 corners[] = {{0, 0, 25}, {0, 0, 0}, {25, 0, 0}, {25, 0, 25}, {47, 0, 25}, {47, 0, -25},
                                {-25, 0, -25}, {-25, 0, 0}, {-47, 0, 0}, {-47, 0, 25}};
        constexpr int n = sizeof corners / sizeof *corners, kSteps = 24;
        constexpr float kCut = 5.5f;
        std::vector<Vec3> line;
        for (int i = 0; i < n; i++) {
            const Vec3 before = corners[(i + n - 1) % n], at = corners[i], after = corners[(i + 1) % n];
            const Vec3 from = at + normalize(before - at) * kCut, to = at + normalize(after - at) * kCut;
            for (int k = 0; k <= kSteps; k++) {
                const float t = float(k) / kSteps;
                line.push_back(mix(mix(from, at, t), mix(at, to, t), t));
            }
        }
        // Points at equal distances, starting south of the centre on the way north.
        std::vector<float> way = {0};
        for (size_t i = 0; i < line.size(); i++) way.push_back(way.back() + length(line[(i + 1) % line.size()] - line[i]));
        speed_ = way.back() / float(kRound);
        size_t k = 0;
        for (int i = 0; i < kPoints; i++) {
            const float at = way.back() * float(i) / kPoints;
            while (way[k + 1] < at) k++;
            route_.push_back(mix(line[k], line[(k + 1) % line.size()], (at - way[k]) / std::max(way[k + 1] - way[k], 1e-6f)));
        }
    }
    Vec3 routeAt(double t) const {
        const double at = std::fmod(t, kRound) / kRound * kPoints;
        const int i = int(at);
        return mix(route_[size_t(i % kPoints)], route_[size_t((i + 1) % kPoints)], float(at - i));
    }
    Pose onRoute(double t) {
        const Vec3 at = routeAt(t), ahead = routeAt(t + 0.9) - at;
        yaw = std::atan2(ahead.x, -ahead.z);
        pitch = 0;
        const double round = std::fmod(t, kRound);
        for (const Aim& a : aims_) {
            if (round < a.from || round > a.to) continue;
            const Vec3 to = targets[size_t(a.target)].at(t) - Vec3{at.x, kEyes, at.z};
            const float weight = smooth(float((round - a.from) / kAimTime)) * smooth(float((a.to - round) / kAimTime));
            yaw += weight * std::remainder(std::atan2(to.x, -to.z) - yaw, 2 * kPi);
            pitch += weight * (std::atan2(to.y, std::hypot(to.x, to.z)) - pitch);
        }
        walked = float(round) * speed_;
        return Pose::facing({at.x, kEyes + bob(), at.z}, yaw, pitch);
    }
    float bob() const { return 0.03f * std::sin(walked * 2 * kPi / 1.7f); }

    Hand readFingers() {
        std::lock_guard<std::mutex> hold(mutex_);
        Hand h;
        h.lookX = lookX_;
        h.lookY = lookY_;
        h.taps = taps_;
        lookX_ = lookY_ = 0;
        taps_ = 0;
        stickX = stickY = 0;
        stickHeld = false;
        for (const Finger& f : fingers_) {
            if (f.does == kNothing || f.does == kButton) continue;  // the button does not end the route
            h.plays = true;
            h.fires = h.fires || f.fires;
            if (f.does != kWalk) continue;
            const float dx = (f.x - f.downX) / kStick.r, dy = (f.y - f.downY) / kStick.r, l = std::max(1.0f, std::hypot(dx, dy));
            h.walkX = stickX = dx / l;
            h.walkY = stickY = dy / l;
            stickHeld = true;
        }
        h.plays = h.plays || h.taps;
        fireHeld = h.fires;
        return h;
    }
    void walk(const Hand& h, float dt) {
        const float s = std::sin(yaw), c = std::cos(yaw), v = kWalkSpeed * dt;
        Vec3 at = camera.at + Vec3{c * h.walkX - s * h.walkY, 0, s * h.walkX + c * h.walkY} * v;
        for (const Solid& b : town.solids) {
            if (b.a.y > 1.6f) continue;
            const float l = at.x - (b.a.x - kBody), r = b.b.x + kBody - at.x, n = at.z - (b.a.z - kBody), f = b.b.z + kBody - at.z;
            if (l <= 0 || r <= 0 || n <= 0 || f <= 0) continue;
            const float least = std::min(std::min(l, r), std::min(n, f));  // out on the nearest side
            if (least == l) at.x -= l;
            else if (least == r) at.x += r;
            else if (least == n) at.z -= n;
            else at.z += f;
        }
        walked += std::hypot(at.x - camera.at.x, at.z - camera.at.z);
        camera.at = at;
    }
    void shoot() {
        if (ammo == 0 || reloading() >= 0) return;
        shotAt = time;
        if (--ammo == 0) reloadAt = time;
        const Vec3 dir = camera.z * -1;
        const float wall = reach(camera.at, dir, 120);
        for (Target& t : targets) {
            const Vec3 to = t.at(time) - camera.at;
            const float along = dot(to, dir);
            if (!t.stands(time) || along < 0 || along > wall || length(to - dir * along) > Target::kRadius) continue;
            t.hitAt = hitAt = time;
            hits++;
            return;
        }
    }

    static constexpr int kPoints = 3000;
    std::vector<Vec3> route_;
    float speed_ = 0;
    std::mutex mutex_;
    std::array<Finger, 10> fingers_;
    float lookX_ = 0, lookY_ = 0;
    int taps_ = 0;
    double lastTouch_ = 0;
};
