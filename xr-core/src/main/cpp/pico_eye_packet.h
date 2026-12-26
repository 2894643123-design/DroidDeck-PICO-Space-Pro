#pragma once
#include <cmath>
#include <cstdint>
#include <cstring>
#include <cstddef>
#include <ctime>
#ifndef _WIN32
#include <sys/socket.h>
#include <sys/un.h>
#endif

namespace droiddeck::picoeye {

inline constexpr char SocketName[] = "droiddeck-eye-v1.sock";
inline constexpr char MarkerName[] = "droiddeck-eye-v1.enabled";
inline constexpr uint32_t Magic = 0x31455945; // EYE1
inline constexpr uint32_t Active = 1, Valid = 2, Tracked = 4;
inline constexpr int64_t MaxAgeNs = 120000000;

struct Packet {
    uint32_t magic = Magic;
    uint16_t version = 1, size = 32;
    int64_t capturedNs = 0;
    uint32_t flags = 0;
    float direction[3] = {0.f, 0.f, -1.f};
};
static_assert(sizeof(Packet) == 32 && offsetof(Packet, direction) == 20);

#ifndef _WIN32
inline int64_t monotonicNow() {
    timespec ts{};
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    return int64_t(ts.tv_sec) * 1000000000 + ts.tv_nsec;
}

inline socklen_t address(const char *path, sockaddr_un &out) {
    const auto size = std::strlen(path);
    if (size == 0 || size >= sizeof(out.sun_path)) return 0;
    out = {};
    out.sun_family = AF_UNIX;
    std::memcpy(out.sun_path, path, size + 1);
    return static_cast<socklen_t>(offsetof(sockaddr_un, sun_path) + size + 1);
}

#endif

inline bool normalize(float d[3]) {
    auto square = d[0]*d[0] + d[1]*d[1] + d[2]*d[2];
    if (!std::isfinite(square) || square < .5f || square > 1.5f) return false;
    const float length = std::sqrt(square);
    for (int i=0; i<3; ++i) d[i] /= length;
    return true;
}

inline bool check(Packet &p, int64_t now) {
    return p.magic == Magic && p.version == 1 && p.size == sizeof(Packet) &&
           p.capturedNs > 0 && p.capturedNs <= now && now - p.capturedNs <= MaxAgeNs &&
           !(p.flags & ~(Active|Valid|Tracked)) &&
           (!(p.flags & Valid) || (p.flags & Active)) &&
           (!(p.flags & Tracked) || (p.flags & Valid)) &&
           (!(p.flags & Valid) || normalize(p.direction));
}

} // namespace droiddeck::picoeye
