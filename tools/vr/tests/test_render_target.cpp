#include "render_target.h"
#include "../../../app/src/main/cpp/questxr/pico_peripheral_extent.h"
#include "../../../app/src/main/cpp/waylandcomp/src/headpose_shm.h"
#include <cstddef>
#include <cstdio>
#include <cstdlib>
#include <limits>

static void check(float aspect, uint32_t selected, uint32_t panel, uint32_t w, uint32_t h) {
    const auto result = droiddeck::RenderTarget(aspect, selected, panel);
    if (result.width != w || result.height != h) {
        std::fprintf(stderr, "FAIL: aspect %g, height %u, panel %u gave %ux%u, expected %ux%u\n",
                     aspect, selected, panel, result.width, result.height, w, h);
        std::abort();
    }
}

int main() {
    using droiddeck::FixedWsiDisplay;
    const auto fixed = FixedWsiDisplay("questwsi", "2592x1200@72");
    if (fixed.width != 2592 || fixed.height != 1200 || fixed.hz != 72) std::abort();
    const auto displayTarget = droiddeck::XrRenderTarget(fixed.width / 2, fixed.height, droiddeck::PicoRenderPreset::Low);
    if (displayTarget.width != 1280 || displayTarget.height != 1200) std::abort();
    if (FixedWsiDisplay("questwsi", "5184x2400@90").hz != 90 ||
        FixedWsiDisplay("questwsi", "3360x1760@120").width != 3360 ||
        FixedWsiDisplay("questframes", "2592x1200@72").width || FixedWsiDisplay(nullptr, "2592x1200@72").width ||
        FixedWsiDisplay("questwsi", nullptr).width) std::abort();
    for (const char *bad : {"", "0x1200@72", "2593x1200@72", "2592x0@72", "2592x1200@0",
                           "8194x512@90", "2048x4097@90", "8192x4096@90", "2592x1200@19",
                           "2592x1200@1001", "4294969888x1200@72", "2592x1200", "2592@1200x72",
                           "2592x1200@72extra", " 2592x1200@72", "2592x1200@+72", "2592x1200@72\n"})
        if (FixedWsiDisplay("questwsi", bad).width) std::abort();
    static_assert(ddp::peripheralExtent(2592, 2) == 1296);
    static_assert(ddp::peripheralExtent(2592, 3) == 864);
    static_assert(ddp::peripheralExtent(2400, 3) == 800);
    static_assert(ddp::peripheralExtent(2592, 4) == 648);
    static_assert(ddp::peripheralExtent(2400, 4) == 600);
    static_assert(ddp::peripheralExtent(1, 4) == 1);
    static_assert(ddp::peripheralExtent(2400, 0) == 1200);
    static_assert(sizeof(droiddeck_headpose) == 128);
    static_assert(offsetof(droiddeck_headpose, render_height) == 84);
    check(1920.0f / 1080, 720, 1080, 1280, 720);
    check(1920.0f / 1080, 900, 1080, 1600, 900);
    check(1920.0f / 1080, 1080, 1080, 1920, 1080);
    check(1920.0f / 1080, 1440, 1080, 1920, 1080);
    check(1920.0f / 1200, 1200, 1200, 1920, 1200);
    check(960.0f / 1080, 720, 1080, 640, 720);
    check(1200.0f / 1080, 720, 1080, 800, 720);
    check(16.0f / 9, 720, 0, 1280, 720);
    check(16.0f / 9, 0, 1080, 1280, 720);
    check(16.0f / 9, 720, 480, 853, 480);
    check(0, 0, 0, 720, 720);
    check(std::numeric_limits<float>::quiet_NaN(), 720, 1080, 720, 720);
    check(std::numeric_limits<float>::infinity(), 720, 1080, 720, 720);
    check(-1, 720, 1080, 720, 720);
    check(1, UINT32_MAX, 0, 8192, 8192);
    check(100, 720, 1080, 8192, 720);
    using droiddeck::PicoRenderPreset;
    using droiddeck::PicoRenderToken;
    const auto reduced = droiddeck::XrRenderTarget(2592, 2400, PicoRenderToken("1920x1800\n"));
    const auto fast = droiddeck::XrRenderTarget(2592, 2400, PicoRenderToken("1600x1500\n"));
    const auto low = droiddeck::XrRenderTarget(2592, 2400, PicoRenderToken("1280x1200\n"));
    const auto small = droiddeck::XrRenderTarget(800, 750, PicoRenderPreset::Low);
    const auto native = droiddeck::XrRenderTarget(2592, 2400, PicoRenderToken("native\n"));
    const auto smaller = droiddeck::XrRenderTarget(1500, 1400, PicoRenderPreset::Performance);
    if (reduced.width != 1920 || reduced.height != 1800 || fast.width != 1600 ||
        fast.height != 1500 || native.width != 2592 || native.height != 2400 ||
        smaller.width != 1500 || smaller.height != 1400 ||
        low.width != 1280 || low.height != 1200 || small.width != 800 || small.height != 750 ||
        PicoRenderToken("1280x1200\nextra") != PicoRenderPreset::Native ||
        PicoRenderToken("light-1280x1200\n") != PicoRenderPreset::Low ||
        PicoRenderToken("light-1280x1200\nx") != PicoRenderPreset::Native ||
        PicoRenderToken("") != PicoRenderPreset::Native ||
        PicoRenderToken("1920x1800\nextra") != PicoRenderPreset::Native ||
        PicoRenderToken("1600x1500") != PicoRenderPreset::Native ||
        PicoRenderToken("1600x1500\nextra") != PicoRenderPreset::Native)
        std::abort();
    std::puts("PASS: render hints preserve native fallback and scope the PICO preset");
}
