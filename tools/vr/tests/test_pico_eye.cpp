#include "../../../xr-core/src/main/cpp/pico_eye_packet.h"
#include "pico_math.h"
#include <cstdlib>
#include <cstdio>
#include <limits>
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAILED line %d\n", __LINE__); std::abort(); } } while (0)

int main() {
    using namespace droiddeck::picoeye;
    constexpr int64_t now = 3000000000;
    Packet p{};
    p.capturedNs = now - 10000;
    p.flags = Active | Valid | Tracked;
    CHECK(check(p, now) && p.direction[2] == -1.f);
    p.flags = 0;
    CHECK(check(p, now)); // explicit invalidation
    p.flags = Active | Valid;
    CHECK(check(p, now)); // valid but not tracked
    p.flags = Valid;
    CHECK(!check(p, now));
    p.flags = Active | Tracked;
    CHECK(!check(p, now));
    p.flags = Active | Valid;
    p.direction[0] = std::numeric_limits<float>::quiet_NaN();
    CHECK(!check(p, now));
    p.direction[0] = 0; p.direction[2] = 0;
    CHECK(!check(p, now));
    p.direction[2] = -1.f;
    p.capturedNs = now - MaxAgeNs;
    CHECK(check(p, now));
    --p.capturedNs;
    CHECK(!check(p, now));
    p.capturedNs = now + 1;
    CHECK(!check(p, now));
    p.capturedNs = now;
    p.version = 2;
    CHECK(!check(p, now));
    p.version = 1;
    p.size = 31;
    CHECK(!check(p, now));

    XrQuaternionf yaw{0, .70710678f, 0, .70710678f};
    const XrVector3f center = ddp::rotate(ddp::inverse(yaw), ddp::forward(yaw));
    CHECK(std::fabs(center.x) < 1e-5f && center.z < -.9999f);
    const auto right = ddp::rotate(ddp::inverse(yaw), ddp::forward({0, 0, 0, 1}));
    CHECK(right.x > .9999f && std::fabs(right.z) < 1e-5f);
    std::puts("PASS: eye packet validation, freshness, invalidation, and HMD-local coordinate transform");
}
