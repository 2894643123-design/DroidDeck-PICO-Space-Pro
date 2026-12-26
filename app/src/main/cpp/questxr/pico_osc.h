#pragma once
#include "pico_math.h"
#include <array>
#include <cstdint>
#include <cstdio>
#include <cstring>

namespace ddp {
inline bool finite(XrVector3f p) {
    return std::isfinite(p.x) && std::isfinite(p.y) && std::isfinite(p.z);
}

inline bool unitQuaternion(XrQuaternionf q) {
    float n = q.x*q.x + q.y*q.y + q.z*q.z + q.w*q.w;
    return n > .98f && n < 1.02f;
}

// Reflect the OpenXR Z axis, then decompose Ry * Rx * Rz for Unity.
inline XrVector3f unityAngles(XrQuaternionf q) {
    float x = -q.x, y = -q.y, z = q.z, w = q.w;
    float sine = std::clamp(2 * (w*x-y*z), -1.f, 1.f);
    const float pitch = std::asin(sine);
    float yaw, roll;
    if (std::abs(sine) < .99999f) {
        yaw = std::atan2(2*(x*z+y*w), 1-2*(x*x+y*y));
        roll = std::atan2(2*(x*y+z*w), 1-2*(x*x+z*z));
    } else {
        yaw = std::atan2(2*(y*w-x*z), 1-2*(y*y+z*z));
        roll = 0;
    }
    return {pitch*degrees, yaw*degrees, roll*degrees};
}

using Expressions = std::array<uint8_t,102>;

// Index order is VRChat's /tracking/face/v1 blob, not the PICO joint array order.
inline Expressions faceWeights(const float *face, bool upper, bool lower, bool includeGaze) {
    Expressions values{};
    auto set = [&](int out, int in) {
        const float value = face[in];
        if (std::isfinite(value)) values[out] = uint8_t(std::round(std::clamp(value,0.f,1.f)*255.f));
    };
    if (upper) {
        if (includeGaze) {
            set(0,15); set(1,14); set(2,16); set(3,13);
            set(4,8); set(5,7); set(6,9); set(7,6);
        }
        set(8,12); set(9,5); set(14,17); set(15,10); set(16,18); set(17,11);
        set(20,1); set(21,0); set(22,2); set(23,2); set(24,4); set(25,3);
    }
    if (lower) {
        set(30,23); set(31,22); set(32,21); set(33,21);
        set(36,50); set(37,49); set(38,48); set(39,47); set(43,24);
        set(44,38); set(45,38); set(46,37); set(47,37);
        for (int i=50; i<=53; ++i) set(i,25);
        for (int i=54; i<=57; ++i) set(i,26);
        set(58,46); set(59,45); set(62,20); set(63,19); set(64,44); set(65,43);
        set(66,28); set(67,27); set(68,28); set(69,27); set(70,30); set(71,29);
        set(74,32); set(75,31); set(76,36); set(77,35); set(78,34); set(79,33);
        set(80,40); set(81,39); set(82,42); set(83,41); set(86,51);
    }
    return values;
}

struct Osc {
    std::array<uint8_t,160> data{};
    size_t size = 0;

    void word(uint32_t x) {
        for (int b = 24; b>=0; b-=8) data[size++] = uint8_t(x >> b);
    }
    void number(float f) {
        uint32_t bits;
        std::memcpy(&bits, &f, sizeof f);
        word(bits);
    }
    void string(const char *s) {
        size_t len = std::strlen(s);
        std::memcpy(data.data()+size, s, len);
        size += (len + 4) & ~size_t(3);
    }
    static Osc tracker(int id, bool rotation, XrVector3f xyz) {
        char address[64];
        std::snprintf(address, sizeof address, "/tracking/trackers/%d/%s", id, rotation ? "rotation" : "position");
        Osc packet;
        packet.string(address); packet.string(",fff");
        packet.number(xyz.x); packet.number(xyz.y); packet.number(xyz.z);
        return packet;
    }
    static Osc boolean(const char *address, bool value) {
        Osc packet;
        if (std::strlen(address)>140) return packet;
        packet.string(address); packet.string(value ? ",T" : ",F");
        return packet;
    }
    static Osc scalar(const char *address, float value) {
        Osc packet;
        if (std::strlen(address)>140) return packet;
        packet.string(address); packet.string(",f"); packet.number(value);
        return packet;
    }
    static Osc eyes(XrVector3f look) {
        Osc packet;
        packet.string("/tracking/eye/CenterPitchYaw");
        packet.string(",ff");
        packet.number(-std::asin(std::clamp(look.y,-1.f,1.f))*degrees);
        packet.number(std::atan2(look.x, -look.z)*degrees);
        return packet;
    }
    static Osc face(const Expressions &values) {
        Osc packet;
        packet.string("/tracking/face/v1"); packet.string(",b");
        packet.word(uint32_t(values.size()));
        std::memcpy(packet.data.data()+packet.size, values.data(), values.size());
        packet.size += (values.size()+3) & ~size_t(3);
        return packet;
    }
};
}
