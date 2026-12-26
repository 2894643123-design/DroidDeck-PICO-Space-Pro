#pragma once
#include <algorithm>
#include <cmath>
#include <openxr/openxr.h>

namespace ddp {
constexpr float degrees = 57.29577951f;

inline bool valid(XrSpaceLocationFlags flags) {
    const auto both = XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_VALID_BIT;
    return (flags & both) == both;
}

inline XrVector3f minus(XrVector3f a, XrVector3f b) {
    return {a.x - b.x, a.y - b.y, a.z - b.z};
}

inline XrQuaternionf inverse(XrQuaternionf q) { return {-q.x, -q.y, -q.z, q.w}; }

inline XrVector3f rotate(XrQuaternionf q, XrVector3f a) {
    const float x = 2 * (q.y * a.z - q.z * a.y);
    const float y = 2 * (q.z * a.x - q.x * a.z);
    const float z = 2 * (q.x * a.y - q.y * a.x);
    return {a.x + q.w * x + q.y * z - q.z * y,
            a.y + q.w * y + q.z * x - q.x * z,
            a.z + q.w * z + q.x * y - q.y * x};
}

inline XrVector3f forward(XrQuaternionf q) { return rotate(q, {0, 0, -1}); }

struct Panel {
    XrPosef pose{{0,0,0,1},{0,1.6f,-2}};
    XrExtent2Df size{2,1};

    void center(XrPosef head) {
        auto look = forward(head.orientation);
        float yaw = std::atan2(-look.x, -look.z);
        if (look.x * look.x + look.z * look.z < 0.0001f) yaw = 0;
        pose.orientation = {0, std::sin(yaw * .5f), 0, std::cos(yaw * .5f)};
        pose.position = {head.position.x - 2 * std::sin(yaw), head.position.y + .10f,
                         head.position.z - 2 * std::cos(yaw)};
    }

    XrVector2f hit(XrPosef ray) const {
        auto q = inverse(pose.orientation);
        auto orig = rotate(q, minus(ray.position, pose.position));
        auto dir = rotate(q, forward(ray.orientation));
        if (dir.z >= -.0001f || orig.z <= 0) return {-1, -1};
        const float t = -orig.z / dir.z;
        const float u = .5f + (orig.x + t * dir.x) / size.width;
        const float v = .5f - (orig.y + t * dir.y) / size.height;
        return u >= 0 && v >= 0 && u < 1 && v < 1 ? XrVector2f{u,v} : XrVector2f{-1,-1};
    }
};
}
