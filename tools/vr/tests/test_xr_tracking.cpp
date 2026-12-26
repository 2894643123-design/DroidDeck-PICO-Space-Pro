#include "../src/xr_tracking_file.h"
#include "../src/pico_controller_alignment.h"
#include <cstring>
#include "../src/xr_display_mode.h"
#include <cassert>
#include <cstdio>
#include <limits>

static void testPicoControllerAlignment() {
    using namespace droiddeck::pico;
    const auto near = [](float a, float b) { assert(std::abs(a-b) < .0001f); };
    const DroidDeckXrPose grip{{0,0,0,1}, {1,2,3}, 15};
    auto adjusted = applyControllerAlignment(grip, {});
    assert(std::memcmp(&adjusted, &grip, sizeof(grip)) == 0);
    adjusted = applyControllerAlignment(grip, {{20,-10,30,0,0,0}});
    near(adjusted.position[0], 1.02f);
    near(adjusted.position[1], 1.99f);
    near(adjusted.position[2], 3.03f);
    near(adjusted.orientation[3], 1);
    constexpr float s = .70710678118f;
    const DroidDeckXrPose yaw{{0,s,0,s}, {1,2,3}, 15};
    adjusted = applyControllerAlignment(yaw, {{40,0,0,30,0,0}});
    near(adjusted.position[0], 1);
    near(adjusted.position[1], 2);
    near(adjusted.position[2], 2.96f); // Local +X rotates to global -Z.
    near(adjusted.orientation[0], s * std::sin(.2617993878f));
    near(adjusted.orientation[1], s * std::cos(.2617993878f));
    near(adjusted.orientation[2], -s * std::sin(.2617993878f));
    near(adjusted.orientation[3], s * std::cos(.2617993878f));
    const auto bounded = applyControllerAlignment(grip, {{5000,0,0,0,0,5000}});
    near(bounded.position[0], 1.06f);
    near(bounded.orientation[2], std::sin(.3054326191f));
    auto untracked = grip;
    untracked.flags = 7;
    adjusted = applyControllerAlignment(untracked, {{20,0,0,10,0,0}});
    assert(std::memcmp(&adjusted, &untracked, sizeof(untracked)) == 0);
}

static void testPicoControllerAim() {
    DroidDeckXrPose grip{};
    grip.flags = 15;
    grip.orientation[3] = 1.f;
    const auto aim = droiddeck::pico::controllerAimFromGrip(grip);
    assert(std::abs(aim.position[0] + .0016f) < 1e-5f);
    assert(std::abs(aim.position[1] + .0392f) < 1e-5f);
    assert(std::abs(aim.position[2] + .0328f) < 1e-5f);
    assert(std::abs(aim.orientation[0] + .2924f) < 1e-5f);
    assert(std::abs(aim.orientation[3] - .9563f) < 1e-5f);
    auto yaw = grip;
    yaw.orientation[1] = yaw.orientation[3] = std::sqrt(.5f);
    const auto rotated = droiddeck::pico::controllerAimFromGrip(yaw);
    assert(std::abs(rotated.position[0] + .0328f) < 1e-5f);
    assert(std::abs(rotated.position[1] + .0392f) < 1e-5f);
    assert(std::abs(rotated.position[2] - .0016f) < 1e-5f);
    auto invalid = grip;
    invalid.flags = 0;
    const auto unchanged = droiddeck::pico::controllerAimFromGrip(invalid);
    assert(std::memcmp(&unchanged, &invalid, sizeof(invalid)) == 0);
}
static void testQuestModelAlignmentForPico() {
    using namespace droiddeck::pico;
    for(int hand=0;hand<2;hand++) {
        for(float yaw : {0.f,.7f}) {
            DroidDeckXrPose grip{{0,std::sin(yaw*.5f),0,std::cos(yaw*.5f)},{.1f,1.2f,-.4f},15};
            const auto target=controllerAimFromGrip(grip);
            const auto model=questModelGripFromPico(grip,hand);
            const AlignmentQuat q{model.orientation[0],model.orientation[1],model.orientation[2],model.orientation[3]};
            const AlignmentQuat questP{hand==0?.016694f:-.016694f,-.02522f,.024687f,0.f};
            const auto moved=multiply(multiply(q,questP),{-q.x,-q.y,-q.z,q.w});
            assert(std::abs(model.position[0]+moved.x-target.position[0])<1e-5f);
            assert(std::abs(model.position[1]+moved.y-target.position[1])<1e-5f);
            assert(std::abs(model.position[2]+moved.z-target.position[2])<1e-5f);
            const float n=std::hypot(-.320613f,.947210f);
            const auto aim=multiply(q,{-.320613f/n,0.f,0.f,.947210f/n});
            assert(std::abs(aim.x-target.orientation[0])<1e-5f);
            assert(std::abs(aim.y-target.orientation[1])<1e-5f);
            assert(std::abs(aim.z-target.orientation[2])<1e-5f);
            assert(std::abs(aim.w-target.orientation[3])<1e-5f);
        }
    }
}
int main(int argc, char **argv) {
    testPicoControllerAlignment();
    testPicoControllerAim();
    testQuestModelAlignmentForPico();
    assert(XrTrackingFile::PoseTimeOffset(1010000000LL, 1000000000LL) == 0.01);
    assert(XrTrackingFile::PoseTimeOffset(990000000LL, 1000000000LL) == -0.01);
    assert(XrTrackingFile::PoseTimeOffset(0, 1000000000LL) == 0);
    assert(XrTrackingFile::PoseTimeOffset(-1, 1000000000LL) == 0);
    char filename[256];
    std::snprintf(filename, sizeof(filename), "%s/droiddeck-xr-test-XXXXXX", argc > 1 ? argv[1] : "/tmp");
    int descriptor = mkstemp(filename);
    assert(descriptor >= 0);
    assert(ftruncate(descriptor, sizeof(DroidDeckXrTracking)) == 0);
    auto *writer = static_cast<DroidDeckXrTracking *>(mmap(nullptr, sizeof(DroidDeckXrTracking),
        PROT_READ | PROT_WRITE, MAP_SHARED, descriptor, 0));
    assert(writer != MAP_FAILED);
    {
        XrTrackingFile reader(filename);
        DroidDeckXrTracking packet{};
        assert(!reader.Read(&packet));
        writer->magic = DROIDDECK_XR_MAGIC; writer->version = DROIDDECK_XR_VERSION;
        writer->active = 1; writer->sampled_ns = XrTrackingFile::Now(); writer->period_ns = 13888889;
        writer->eyes[0].width = 1680; writer->eyes[0].height = 1760;
        writer->head.orientation[3] = 1; writer->head.position[1] = 1.6f; writer->head.flags = 15;
        assert(reader.Read(&packet)); assert(XrTrackingFile::Fresh(packet));
        assert(!xrIsPicoController(packet)); // legacy Quest active=1
        auto picoPacket = packet;
        picoPacket.active = DROIDDECK_XR_PICO_CONTROLLER_ACTIVE;
        assert(xrIsPicoController(picoPacket));
        assert(XrTrackingFile::Fresh(picoPacket));
        assert(XrDisplayMode(picoPacket) == XrDisplayMode(packet));
        picoPacket.active = 3; // Android XR hand-input sidecars
        assert(!xrIsPicoController(picoPacket));
        picoPacket.active = 0;
        assert(!xrIsPicoController(picoPacket));
        assert(packet.head.position[1] == 1.6f);
        assert(XrTrackingFile::Tracked(packet.head));
        assert(XrDisplayMode(packet) == "3360x1760@72");
        auto displayTracking = packet;
        displayTracking.period_ns = 11111111;
        assert(XrDisplayMode(displayTracking) == "3360x1760@90");
        displayTracking.period_ns = 8333547;
        assert(XrDisplayMode(displayTracking) == "3360x1760@120");
        displayTracking.active = 0;
        assert(XrDisplayMode(displayTracking).empty());
        displayTracking = packet; displayTracking.sampled_ns -= 1000000000LL;
        assert(XrDisplayMode(displayTracking).empty());
        displayTracking = packet; displayTracking.period_ns = 0;
        assert(XrDisplayMode(displayTracking).empty());
        auto invalidPose = packet.head; invalidPose.flags = 7;
        assert(!XrTrackingFile::Tracked(invalidPose));
        invalidPose = packet.head; invalidPose.orientation[3] = 0;
        assert(!XrTrackingFile::Tracked(invalidPose));
        invalidPose = packet.head; invalidPose.position[0] = std::numeric_limits<float>::quiet_NaN();
        assert(!XrTrackingFile::Tracked(invalidPose));
        __atomic_store_n(&writer->seq, 1u, __ATOMIC_RELEASE);
        assert(!reader.Read(&packet));
        __atomic_store_n(&writer->seq, 2u, __ATOMIC_RELEASE);
        writer->version++;
        assert(!reader.Read(&packet));
        writer->version = DROIDDECK_XR_VERSION;
        writer->sampled_ns = XrTrackingFile::Now() - 1000000000LL;
        assert(reader.Read(&packet)); assert(!XrTrackingFile::Fresh(packet));
        writer->sampled_ns = XrTrackingFile::Now() + 1000000000LL;
        assert(reader.Read(&packet)); assert(!XrTrackingFile::Fresh(packet));
        writer->sampled_ns = XrTrackingFile::Now(); writer->active = 0;
        assert(reader.Read(&packet)); assert(!XrTrackingFile::Fresh(packet));
        writer->active = 1; writer->eyes[0].width = 9000;
        assert(reader.Read(&packet)); assert(!XrTrackingFile::Fresh(packet));
    }
    munmap(writer, sizeof(DroidDeckXrTracking));
    assert(ftruncate(descriptor, 16) == 0);
    {
        XrTrackingFile reader(filename);
        DroidDeckXrTracking packet{};
        assert(!reader.Read(&packet));
    }
    close(descriptor); unlink(filename);
    std::puts("XR IPC validation passed: valid, seqlock, version, stale, future, inactive, dimensions, truncated");
}
