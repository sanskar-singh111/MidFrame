// Draws the 3D scene: the town with one sun and its shadows, the targets, the gun and the sky.
#pragma once
#include <GLES3/gl31.h>
#include <GLES2/gl2ext.h>

#include <cstddef>
#include <cstring>

#include "play.h"
#include "textures.h"

class World {
public:
    // "program" builds a shader program from a vertex and a fragment shader.
    template <class Program>
    void setup(const Play& play, Program program) {
        const Mesh& town = play.town.mesh;
        solid_ = program(kSolidVertex, kSolidFragment);
        plain_ = program(kPlainVertex, kPlainFragment);
        sky_ = program(kSkyVertex, kSkyFragment);
        townSize_ = GLsizei(town.vertices.size());
        glGenVertexArrays(2, vaos_);
        glGenBuffers(2, buffers_);
        for (int i = 0; i < 2; i++) layout(i);
        glBindBuffer(GL_ARRAY_BUFFER, buffers_[0]);
        glBufferData(GL_ARRAY_BUFFER, GLsizeiptr(town.vertices.size() * sizeof(Vertex)), town.vertices.data(), GL_STATIC_DRAW);
        paintTextures();
        bakeShadows();
        glUseProgram(solid_);
        glUniform1i(glGetUniformLocation(solid_, "uPaint"), 0);
        glUniform1i(glGetUniformLocation(solid_, "uShadow"), 1);
        glUniformMatrix4fv(glGetUniformLocation(solid_, "uSunView"), 1, GL_FALSE, sunView_.m);
        glUniform3f(glGetUniformLocation(solid_, "uSun"), sun_.x, sun_.y, sun_.z);
        glUseProgram(sky_);
        glUniform1i(glGetUniformLocation(sky_, "uPaint"), 0);
        glUniform3f(glGetUniformLocation(sky_, "uSun"), sun_.x, sun_.y, sun_.z);
    }

    // Into the framebuffer that is bound, w by h. Leaves the plain state that 2D drawing needs.
    void draw(const Play& play, int w, int h) {
        const float aspect = float(w) / float(h);
        const Mat4 view = perspective(aspect) * play.camera.view();
        moving_.vertices.clear();
        targets(play);
        const GLsizei targetsEnd = GLsizei(moving_.vertices.size());
        gun(play);
        const GLsizei gunEnd = GLsizei(moving_.vertices.size());
        glBindBuffer(GL_ARRAY_BUFFER, buffers_[1]);
        glBufferData(GL_ARRAY_BUFFER, GLsizeiptr(moving_.vertices.size() * sizeof(Vertex)), moving_.vertices.data(), GL_STREAM_DRAW);

        glEnable(GL_DEPTH_TEST);
        glEnable(GL_CULL_FACE);
        glDepthFunc(GL_LEQUAL);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, shadows_);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D_ARRAY, paint_);

        // The gun first and always nearest, so nothing behind it has to be drawn.
        glUseProgram(solid_);
        glUniformMatrix4fv(glGetUniformLocation(solid_, "uView"), 1, GL_FALSE, view.m);
        glUniform3f(glGetUniformLocation(solid_, "uEye"), play.camera.at.x, play.camera.at.y, play.camera.at.z);
        glBindVertexArray(vaos_[1]);
        glDepthRangef(0, 0.1f);
        glDrawArrays(GL_TRIANGLES, targetsEnd, gunEnd - targetsEnd);
        glDepthRangef(0.1f, 1);
        glDrawArrays(GL_TRIANGLES, 0, targetsEnd);
        glBindVertexArray(vaos_[0]);
        glDrawArrays(GL_TRIANGLES, 0, townSize_);

        // Shadows of the targets, pressed flat on the ground.
        const Mat4 flat{{1, 0, 0, 0, -sun_.x / sun_.y, 0, -sun_.z / sun_.y, 0, 0, 0, 1, 0, 0, 0.07f, 0, 1}};
        glUseProgram(plain_);
        glUniformMatrix4fv(glGetUniformLocation(plain_, "uView"), 1, GL_FALSE, (view * flat).m);
        glUniform4f(glGetUniformLocation(plain_, "uColor"), 0.02f, 0.03f, 0.08f, 0.38f);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDepthMask(GL_FALSE);
        glBindVertexArray(vaos_[1]);
        glDrawArrays(GL_TRIANGLES, 0, targetsEnd);
        glDisable(GL_BLEND);

        // The sky, only where nothing else is.
        glUseProgram(sky_);
        const Pose& c = play.camera;
        const float up = std::tan(kSight / 2), side = up * aspect;
        glUniform3f(glGetUniformLocation(sky_, "uRight"), c.x.x * side, c.x.y * side, c.x.z * side);
        glUniform3f(glGetUniformLocation(sky_, "uUp"), c.y.x * up, c.y.y * up, c.y.z * up);
        glUniform3f(glGetUniformLocation(sky_, "uForward"), -c.z.x, -c.z.y, -c.z.z);
        glUniform1f(glGetUniformLocation(sky_, "uTime"), float(play.roundTime()));
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glDepthMask(GL_TRUE);
        glDepthRangef(0, 1);
        glDisable(GL_CULL_FACE);
        glDisable(GL_DEPTH_TEST);
    }

private:
    static constexpr float kSight = 50 * kPi / 180;  // how much is seen from top to bottom
    static constexpr int kShadowSize = 4096;

    static Mat4 perspective(float aspect) {
        constexpr float near = 0.08f, far = 400;
        const float f = 1 / std::tan(kSight / 2);
        return {{f / aspect, 0, 0, 0, 0, f, 0, 0, 0, 0, (far + near) / (near - far), -1, 0, 0, 2 * far * near / (near - far), 0}};
    }

    void layout(int i) const {
        glBindVertexArray(vaos_[i]);
        glBindBuffer(GL_ARRAY_BUFFER, buffers_[i]);
        const auto part = [](GLuint at, GLint n, GLenum type, GLboolean unit, size_t from) {
            glEnableVertexAttribArray(at);
            glVertexAttribPointer(at, n, type, unit, sizeof(Vertex), reinterpret_cast<const void*>(from));
        };
        part(0, 3, GL_FLOAT, GL_FALSE, offsetof(Vertex, pos));
        part(1, 2, GL_FLOAT, GL_FALSE, offsetof(Vertex, uv));
        part(2, 3, GL_BYTE, GL_TRUE, offsetof(Vertex, normal));
        part(3, 1, GL_UNSIGNED_BYTE, GL_FALSE, offsetof(Vertex, layer));
        part(4, 4, GL_UNSIGNED_BYTE, GL_TRUE, offsetof(Vertex, color));
    }
    void paintTextures() {
        glGenTextures(1, &paint_);
        glBindTexture(GL_TEXTURE_2D_ARRAY, paint_);
        glTexStorage3D(GL_TEXTURE_2D_ARRAY, 9, GL_SRGB8_ALPHA8, paint::kSize, paint::kSize, kLayers);
        for (int i = 0; i < kLayers; i++)
            glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, i, paint::kSize, paint::kSize, 1, GL_RGBA, GL_UNSIGNED_BYTE, paint::layer(Layer(i)).data());
        glGenerateMipmap(GL_TEXTURE_2D_ARRAY);
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        const char* extensions = reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS));
        if (extensions && strstr(extensions, "GL_EXT_texture_filter_anisotropic")) glTexParameterf(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAX_ANISOTROPY_EXT, 4);
    }
    // The town as the sun sees it, once: only the targets move, and they have simple shadows.
    void bakeShadows() {
        const Vec3 side = normalize(cross({0, 1, 0}, sun_));
        Pose from{side, cross(sun_, side), sun_, sun_ * 100};
        constexpr float half = 74, near = 10, far = 190;
        const Mat4 flat{{1 / half, 0, 0, 0, 0, 1 / half, 0, 0, 0, 0, -2 / (far - near), 0, 0, 0, -(far + near) / (far - near), 1}};
        const Mat4 clip = flat * from.view(), toUnit{{0.5f, 0, 0, 0, 0, 0.5f, 0, 0, 0, 0, 0.5f, 0, 0.5f, 0.5f, 0.5f, 1}};
        sunView_ = toUnit * clip;
        glGenTextures(1, &shadows_);
        glBindTexture(GL_TEXTURE_2D, shadows_);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_DEPTH_COMPONENT16, kShadowSize, kShadowSize);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);
        GLuint fbo = 0;
        glGenFramebuffers(1, &fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadows_, 0);
        const GLenum none = GL_NONE;
        glDrawBuffers(1, &none);
        glViewport(0, 0, kShadowSize, kShadowSize);
        glClear(GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(2.5f, 6);
        glUseProgram(plain_);
        glUniformMatrix4fv(glGetUniformLocation(plain_, "uView"), 1, GL_FALSE, clip.m);
        glBindVertexArray(vaos_[0]);
        glDrawArrays(GL_TRIANGLES, 0, townSize_);
        glDisable(GL_POLYGON_OFFSET_FILL);
        glDisable(GL_DEPTH_TEST);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDeleteFramebuffers(1, &fbo);
    }

    void targets(const Play& play) {
        const Look dark{kPlaster, {58, 60, 68}, 2}, face{kTarget, {255, 255, 255}}, back{kCrate, {186, 142, 92}, 1.2f};
        for (const Target& t : play.targets) {
            const Vec3 at = t.at(play.time), to = play.camera.at - at;
            const float yaw = std::atan2(-to.x, to.z), down = t.down(play.time);
            const Pose here = Pose::facing(at, yaw);  // its z axis points at the player
            if (t.flies) {
                const float spin = float(std::fmod(play.time * 9, 2 * kPi)), drop = down * 1.2f;
                moving_.pose = here * Pose{{1, 0, 0}, {0, std::cos(drop), std::sin(drop)}, {0, -std::sin(drop), std::cos(drop)}, {0, 0, 0}};
                moving_.box({-0.32f, 0.10f, -0.32f}, {0.32f, 0.32f, 0.32f}, {kPlaster, {232, 120, 40}, 2});
                moving_.disc({0, -0.28f, 0.2f}, 0.42f, 0.06f, 16, face, back);
                for (float x : {-0.7f, 0.7f}) {
                    moving_.box({std::min(x, 0.0f), 0.2f, -0.05f}, {std::max(x, 0.0f), 0.28f, 0.05f}, dark);
                    const Pose keep = moving_.pose;
                    moving_.pose = keep * Pose::facing({x, 0.36f, 0}, spin * (x > 0 ? 1.0f : -1.0f));
                    moving_.box({-0.5f, 0, -0.05f}, {0.5f, 0.03f, 0.05f}, dark);
                    moving_.pose = keep;
                }
                continue;
            }
            const float a = down * 1.45f;  // falls over backwards around its foot
            moving_.pose = Pose::facing({at.x, 0.12f, at.z}, yaw);
            moving_.box({-0.45f, -0.08f, -0.3f}, {0.45f, 0.08f, 0.3f}, dark);
            moving_.pose = moving_.pose * Pose{{1, 0, 0}, {0, std::cos(a), -std::sin(a)}, {0, std::sin(a), std::cos(a)}, {0, 0.08f, 0}};
            moving_.box({-0.05f, 0, -0.10f}, {0.05f, at.y - 0.2f, -0.02f}, back);
            moving_.disc({0, at.y - 0.2f, 0.02f}, Target::kRadius, 0.08f, 20, face, back);
        }
        moving_.pose = {};
    }

    void gun(const Play& play) {
        const float since = float(play.time - play.shotAt), kick = std::exp(-since * 14);
        const float load = play.reloading(), dip = load < 0 ? 0 : std::sin(load * kPi);
        const float step = play.walked * kPi / 1.7f;
        const Pose hold{{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {0.17f + 0.006f * std::sin(step), -0.17f - 0.16f * dip + 0.005f * std::cos(step * 2), -0.36f + 0.05f * kick}};
        const float tilt = 0.05f * kick - 0.7f * dip;
        const Pose aim{{0.9988f, 0, -0.049f}, {0, 1, 0}, {0.049f, 0, 0.9988f}, {}};  // a little towards the crosshair
        moving_.pose = play.camera * hold * aim * Pose{{1, 0, 0}, {0, std::cos(tilt), std::sin(tilt)}, {0, -std::sin(tilt), std::cos(tilt)}, {}};
        const Look steel{kPlaster, {74, 78, 88}, 0.5f}, black{kPlaster, {44, 46, 54}, 0.5f}, accent{kPlaster, {236, 122, 36}, 0.5f};
        const Look glove{kPlaster, {58, 66, 60}, 0.3f}, sleeve{kLeaves, {104, 116, 86}, 0.4f};
        moving_.box({-0.026f, -0.035f, -0.24f}, {0.026f, 0.040f, 0.14f}, steel);
        moving_.box({-0.022f, -0.028f, -0.46f}, {0.022f, 0.030f, -0.24f}, black);
        moving_.box({-0.009f, -0.004f, -0.60f}, {0.009f, 0.014f, -0.46f}, steel);
        moving_.box({-0.014f, -0.009f, -0.64f}, {0.014f, 0.019f, -0.60f}, black);
        moving_.box({-0.012f, 0.040f, -0.20f}, {0.012f, 0.048f, 0.08f}, black);
        moving_.box({-0.015f, 0.048f, -0.05f}, {0.015f, 0.078f, 0.05f}, steel);
        moving_.box({-0.0265f, 0.006f, -0.22f}, {0.0265f, 0.016f, 0.02f}, accent);
        moving_.box({-0.016f, -0.15f, 0.05f}, {0.016f, -0.03f, 0.10f}, black);
        const Pose whole = moving_.pose;
        if (load < 0.25f || load > 0.7f) {
            moving_.pose = whole * Pose{{1, 0, 0}, {0, 0.985f, 0.17f}, {0, -0.17f, 0.985f}, {0, -0.03f, -0.10f}};
            moving_.box({-0.015f, -0.15f, -0.035f}, {0.015f, 0, 0.035f}, black);
        }
        moving_.pose = whole;
        moving_.box({-0.038f, -0.058f, -0.41f}, {0.034f, -0.018f, -0.32f}, glove);
        moving_.pose = whole * Pose::facing({-0.03f, -0.07f, -0.34f}, 0.42f, 0.42f);
        moving_.box({-0.036f, -0.036f, 0.02f}, {0.036f, 0.036f, 0.42f}, sleeve);
        moving_.pose = whole;
        moving_.box({-0.030f, -0.13f, 0.045f}, {0.034f, -0.045f, 0.115f}, glove);
        if (since < 0.05f) {  // the flash
            moving_.glow = 255;
            const Vec3 middle{0, 0.005f, -0.66f};
            for (int ray = 0; ray < 14; ray++) {
                const float a = 2 * kPi * float(ray % 7) / 7 + float(play.ammo), l = ray < 7 ? 0.060f + 0.025f * float((ray + play.ammo) % 3) : 0.034f;
                const Vec3 out{std::cos(a), std::sin(a), 0}, wide{-out.y, out.x, 0};
                const float z = ray < 7 ? 0 : 0.004f;
                const Look fire{kPlaster, ray < 7 ? Color{255, 168, 52} : Color{255, 244, 200}, 1};
                const float w = ray < 7 ? 0.016f : 0.017f;
                moving_.triangle({middle + wide * -w + Vec3{0, 0, z}, middle + out * l + Vec3{0, 0, z}, middle + wide * w + Vec3{0, 0, z}}, {{0, 0}, {0, 0}, {0, 0}}, fire);
            }
            moving_.glow = 0;
        }
        moving_.pose = {};
    }

    static constexpr const char* kSolidVertex = R"(#version 310 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUv;
layout(location = 2) in vec3 aNormal;
layout(location = 3) in float aLayer;
layout(location = 4) in vec4 aColor;
uniform mat4 uView, uSunView;
out highp vec3 vAt, vSun;
out highp vec3 vUv;
flat out mediump vec3 vNormal;
flat out mediump vec4 vColor;
void main() {
    vAt = aPos;
    vSun = (uSunView * vec4(aPos, 1.0)).xyz;
    vUv = vec3(aUv, aLayer);
    vNormal = aNormal;
    vColor = vec4(aColor.rgb * aColor.rgb, aColor.a);
    gl_Position = uView * vec4(aPos, 1.0);
}
)";
    static constexpr const char* kSolidFragment = R"(#version 310 es
precision mediump float;
uniform mediump sampler2DArray uPaint;
uniform mediump sampler2DShadow uShadow;
uniform highp vec3 uEye;
uniform vec3 uSun;
in highp vec3 vAt, vSun;
in highp vec3 vUv;
flat in vec3 vNormal;
flat in vec4 vColor;
out vec4 oColor;
void main() {
    vec4 paint = texture(uPaint, vUv);
    vec3 c = paint.rgb * mix(vec3(1.0), vColor.rgb, paint.a);
    float sun = max(dot(vNormal, uSun), 0.0) * textureLod(uShadow, vSun, 0.0);
    float corner = vNormal.y > 0.5 ? 1.0 : 0.72 + 0.28 * clamp(vAt.y * 0.6, 0.0, 1.0);  // darker near the ground
    vec3 sky = mix(vec3(0.20, 0.18, 0.17), vec3(0.42, 0.50, 0.64), vNormal.y * 0.5 + 0.5) * corner;
    vec3 lit = c * (sky + vec3(1.42, 1.28, 1.02) * sun);
    lit = mix(lit, vColor.rgb * 1.6, vColor.a);
    float far = 1.0 - exp(-length(vAt - uEye) * 0.0062);
    lit = mix(lit, vec3(0.56, 0.68, 0.82), far * far);
    oColor = vec4(sqrt(lit), 1.0);
}
)";
    static constexpr const char* kPlainVertex = R"(#version 310 es
layout(location = 0) in vec3 aPos;
uniform mat4 uView;
void main() { gl_Position = uView * vec4(aPos, 1.0); }
)";
    static constexpr const char* kPlainFragment = R"(#version 310 es
precision mediump float;
uniform vec4 uColor;
out vec4 oColor;
void main() { oColor = uColor; }
)";
    static constexpr const char* kSkyVertex = R"(#version 310 es
uniform vec3 uRight, uUp, uForward;
out highp vec3 vLook;
void main() {
    vec2 p = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
    vLook = uForward + uRight * p.x + uUp * p.y;
    gl_Position = vec4(p, 1.0, 1.0);
}
)";
    static constexpr const char* kSkyFragment = R"(#version 310 es
precision highp float;
uniform mediump sampler2DArray uPaint;
uniform vec3 uSun;
uniform float uTime;
in vec3 vLook;
out vec4 oColor;
void main() {
    vec3 d = normalize(vLook);
    float up = max(d.y, 0.0);
    vec3 c = mix(vec3(0.60, 0.72, 0.85), vec3(0.10, 0.28, 0.62), 1.0 - exp(-up * 3.2));
    float toSun = max(dot(d, uSun), 0.0);
    c += vec3(1.0, 0.85, 0.6) * (0.22 * pow(toSun, 24.0) + 3.0 * smoothstep(0.9993, 0.9997, toSun));
    // The clouds drift by one whole picture per round, so every round looks the same.
    vec2 at = d.xz / (up + 0.18) * 0.35 + vec2(uTime / 60.0, 0.0);
    float cloud = texture(uPaint, vec3(at, 13.0)).r * 0.65 + texture(uPaint, vec3(at * 2.0, 13.0)).r * 0.35;
    c = mix(c, vec3(1.0, 0.99, 0.97), smoothstep(0.17, 0.42, cloud) * smoothstep(0.02, 0.22, up) * 0.85);
    oColor = vec4(sqrt(min(c, 1.0)), 1.0);
}
)";

    const Vec3 sun_ = normalize({0.52f, 0.78f, 0.40f});
    Mat4 sunView_{};
    Mesh moving_;
    GLuint solid_ = 0, plain_ = 0, sky_ = 0, paint_ = 0, shadows_ = 0;
    GLuint vaos_[2] = {0, 0}, buffers_[2] = {0, 0};
    GLsizei townSize_ = 0;
};
