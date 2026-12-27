#include "pico_output_trial.h"
#include "render_target.h"
#include "xr_frame_math.h"
#include <cassert>
#include <cstdio>
#include <stdexcept>

struct View {
    uint32_t recommendedImageRectWidth, recommendedImageRectHeight;
};

int main() {
    const View pair[] = {{2592, 2400}, {2592, 2400}};
    unsigned calls = 0;
    uint32_t width[2]{}, height[2]{};
    auto allocate = [&](int eye, uint32_t w, uint32_t h) {
        ++calls;
        width[eye] = w;
        height[eye] = h;
    };
    auto release = [&](int eye) { width[eye] = height[eye] = 0; };
    assert(ddp::tryLowOutput(pair, allocate, release));
    assert(calls == 2 && width[0] == width[1] && height[0] == height[1]);
    assert(width[0] == 1296 && height[0] == 1200 && width[0] * 2400 == height[0] * 2592);
    assert(width[0] % 16 == 0 && height[0] % 16 == 0);
    const auto low = droiddeck::PicoRenderPreset::Low;
    const auto before = droiddeck::XrRenderTarget(2592, 2400, low);
    const auto after = droiddeck::XrRenderTarget(width[0], height[0], low);
    assert(before.width == after.width && before.height == after.height);
    assert(after.width == 1280 && after.height == 1200);

    DroidDeckXrFrameHeader frame{};
    frame.magic = DROIDDECK_XR_FRAME_MAGIC;
    frame.version = DROIDDECK_XR_FRAME_VERSION;
    frame.color_space = DROIDDECK_XR_COLOR_SRGB_RGBA8;
    frame.frame_id = frame.captured_ns = 1;
    frame.width = 5184;
    frame.height = 2400;
    frame.bytes = frame.width * frame.height * 4;
    for (int eye = 0; eye < 2; ++eye) {
        auto &p = frame.projection[eye];
        p[0][0] = 1.1f;
        p[1][1] = 1.25f;
        p[0][2] = eye ? .1f : -.1f;
        p[3][2] = -1.f;
        auto &m = frame.eye_pose[eye];
        m[0][0] = m[1][1] = m[2][2] = 1.f;
        m[0][3] = eye ? .032f : -.032f;
    }
    assert(xr_frame_valid(frame));
    auto small = frame;
    small.width = width[0] + width[1];
    small.height = height[0];
    small.bytes = small.width * small.height * 4;
    assert(xr_frame_valid(small) && small.bytes * 4 == frame.bytes);
    for (int eye = 0; eye < 2; ++eye) {
        const auto original = xr_frame_view(frame, eye);
        const auto reduced = xr_frame_view(small, eye);
        for (int i = 0; i < 4; ++i) assert(original.fov[i] == reduced.fov[i]);
        for (int i = 0; i < 3; ++i) assert(original.position[i] == reduced.position[i]);
    }

    for (int fail : {0, 1}) {
        calls = 0;
        const bool reduced = ddp::tryLowOutput(pair, [&](int eye, uint32_t w, uint32_t h) {
            allocate(eye, w, h);
            if (eye == fail) throw std::runtime_error("allocation test");
        }, release);
        assert(!reduced && calls == static_cast<unsigned>(fail + 1));
        assert(!width[0] && !width[1] && !height[0] && !height[1]);
    }
    calls = 0;
    for (auto bad : {View{0, 2400}, View{2592, 0}, View{2576, 2400}, View{2592, 2401},
                     View{8192, 8192}, View{8224, 128}, View{128, 8224}}) {
        const View malformed[] = {bad, bad};
        assert(!ddp::tryLowOutput(malformed, allocate, release));
    }
    for (auto other : {View{2560, 2400}, View{2592, 2432}}) {
        const View asymmetric[] = {pair[0], other};
        assert(!ddp::tryLowOutput(asymmetric, allocate, release));
    }
    assert(calls == 0);
    std::puts("PASS: matched stereo size, 1/4 bytes, render hint, FOV, IPD and atomic fallback");
}
