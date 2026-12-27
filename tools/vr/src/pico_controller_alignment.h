#pragma once

#include "xr_tracking.h"
#include <algorithm>
#include <cmath>

namespace droiddeck::pico {

struct ControllerAlignment {
    int local[6]{};
};

struct AlignmentQuat { float x, y, z, w; };

inline AlignmentQuat multiply(AlignmentQuat a, AlignmentQuat b) {
    return {a.w*b.x + a.x*b.w + a.y*b.z - a.z*b.y,
        a.w*b.y - a.x*b.z + a.y*b.w + a.z*b.x,
        a.w*b.z + a.x*b.y - a.y*b.x + a.z*b.w,
        a.w*b.w - a.x*b.x - a.y*b.y - a.z*b.z};
}

// The first three entries are controller-local mm; the last three are XYZ Euler
// degrees about the controller's local axes (qZ*qY*qX). Positive Z points back.
inline DroidDeckXrPose applyControllerAlignment(DroidDeckXrPose grip, const ControllerAlignment &offset) {
    if ((grip.flags & 15u) != 15u) return grip;
    if (std::all_of(offset.local, offset.local + 6, [](int v) { return v == 0; })) return grip;
    AlignmentQuat q{grip.orientation[0], grip.orientation[1], grip.orientation[2], grip.orientation[3]};
    const float length = std::sqrt(q.x*q.x + q.y*q.y + q.z*q.z + q.w*q.w);
    if (!std::isfinite(length) || length < 0.99f || length > 1.01f) return grip;
    q = {q.x/length, q.y/length, q.z/length, q.w/length};
    const AlignmentQuat translation{std::clamp(offset.local[0], -120, 120) * .001f,
        std::clamp(offset.local[1], -120, 120) * .001f, std::clamp(offset.local[2], -120, 120) * .001f, 0};
    const auto moved = multiply(multiply(q, translation), {-q.x, -q.y, -q.z, q.w});
    grip.position[0] += moved.x; grip.position[1] += moved.y; grip.position[2] += moved.z;
    if (offset.local[3] || offset.local[4] || offset.local[5]) {
        constexpr float halfDegree = 0.008726646259971648f;
        const float x = std::clamp(offset.local[3], -60, 60) * halfDegree;
        const float y = std::clamp(offset.local[4], -60, 60) * halfDegree;
        const float z = std::clamp(offset.local[5], -60, 60) * halfDegree;
        const auto delta = multiply(multiply({0, 0, std::sin(z), std::cos(z)}, {0, std::sin(y), 0, std::cos(y)}),
            {std::sin(x), 0, 0, std::cos(x)});
        const auto result = multiply(q, delta);
        grip.orientation[0] = result.x; grip.orientation[1] = result.y;
        grip.orientation[2] = result.z; grip.orientation[3] = result.w;
    }
    return grip;
}

// OpenVR expects the model origin. Quest Plus places its grip at (0,3,97) mm and +5.037 degrees X.
inline DroidDeckXrPose questOriginFromGrip(DroidDeckXrPose grip) {
    if ((grip.flags & 15u) != 15u) return grip;
    const AlignmentQuat in{grip.orientation[0], grip.orientation[1], grip.orientation[2], grip.orientation[3]};
    const float norm = std::sqrt(in.x*in.x + in.y*in.y + in.z*in.z + in.w*in.w);
    if (!std::isfinite(norm) || norm < .99f || norm > 1.01f) return grip;
    constexpr float half = 5.037f * 0.008726646259971648f;
    const auto q = multiply({in.x/norm, in.y/norm, in.z/norm, in.w/norm}, {-std::sin(half), 0, 0, std::cos(half)});
    const auto move = multiply(multiply(q, {0, -.003f, -.097f, 0}), {-q.x, -q.y, -q.z, q.w});
    grip.position[0] += move.x; grip.position[1] += move.y; grip.position[2] += move.z;
    grip.orientation[0] = q.x; grip.orientation[1] = q.y; grip.orientation[2] = q.z; grip.orientation[3] = q.w;
    return grip;
}

// PICO Ultra aim relative to its OpenXR grip.
inline DroidDeckXrPose controllerAimFromGrip(DroidDeckXrPose grip) {
    if ((grip.flags & 15u) != 15u) return grip;
    const AlignmentQuat q{grip.orientation[0], grip.orientation[1], grip.orientation[2], grip.orientation[3]};
    const AlignmentQuat t{-.0016f, -.0392f, -.0328f, 0.f};
    const auto moved = multiply(multiply(q, t), {-q.x,-q.y,-q.z,q.w});
    grip.position[0] += moved.x; grip.position[1] += moved.y; grip.position[2] += moved.z;
    const float norm = std::hypot(-.2924f,.9563f);
    const auto aim = multiply(q, {-.2924f/norm,0.f,0.f,.9563f/norm});
    grip.orientation[0] = aim.x; grip.orientation[1] = aim.y; grip.orientation[2] = aim.z; grip.orientation[3] = aim.w;
    return grip;
}
} // namespace droiddeck::pico
