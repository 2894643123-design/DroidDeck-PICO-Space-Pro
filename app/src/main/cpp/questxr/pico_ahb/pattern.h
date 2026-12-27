#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace ddp::bridge {

struct Layout {
    uint32_t width, height, pitch, start;
    uint64_t size() const { return uint64_t(start) + uint64_t(pitch) * height * 4; }
    uint64_t row(uint32_t y) const { return uint64_t(start) + uint64_t(pitch) * y * 4; }
    bool valid(uint64_t bytes) const {
        return width >= 2 && !(width & 1u) && width <= 8192 && height && height <= 4096 &&
               pitch >= width && pitch <= 16384 && !(start & 3u) && size() <= bytes &&
               size() <= 64u * 1024u * 1024u;
    }
};

struct Color {
    uint8_t r, g, b, a;
};
static_assert(sizeof(Color) == 4);

inline Color pattern(uint32_t x, uint32_t y, uint32_t phase) {
    return {uint8_t(3 + 41 * x + 7 * y + 53 * phase),
            uint8_t(5 + 11 * x + 23 * y + 79 * phase),
            uint8_t(251 - 17 * x - 29 * y - 107 * phase),
            uint8_t(37 + 19 * x + 3 * y + 157 * phase)};
}

inline Color swizzle(Color c) { return {c.b, c.g, c.r, c.a}; }

inline uint32_t edge(uint32_t i, uint32_t w) {
    const uint32_t x[4] = {0, w/2 - 1, w/2, w - 1};
    return x[i % 4];
}

inline const auto &srgbTable() {
    static const auto lut = [] {
        std::array<uint8_t, 256> values{};
        for (size_t i = 0; i < values.size(); ++i) {
            const double u = double(i) / 255.;
            const double linear = u <= 0.04045 ? u / 12.92 : std::pow((u + 0.055) / 1.055, 2.4);
            values[i] = uint8_t(std::lround(255. * linear));
        }
        return values;
    }();
    return lut;
}

inline Color decode(Color c) {
    const auto &lut = srgbTable();
    return {lut[c.r], lut[c.g], lut[c.b], c.a};
}

inline bool write(uint8_t *destination, uint64_t bytes, Layout l, uint32_t phase, bool bgra, bool sparse = false) {
    if (!destination || !l.valid(bytes)) return false;
    std::memset(destination, int(0x5a ^ (phase & 0xff)), l.size());
    for (uint32_t y = 0; y < l.height; ++y) {
        auto *row = destination + l.row(y);
        for (uint32_t i = 0; i < (sparse ? 4u : l.width); ++i) {
            uint32_t x = sparse ? edge(i,l.width) : i;
            const auto rgba = pattern(x, y, phase);
            const auto pixel = bgra ? swizzle(rgba) : rgba;
            std::memcpy(row + x * 4, &pixel, sizeof(pixel));
        }
    }
    return true;
}

struct Diff {
    uint64_t pixels = 0, bad = 0;
    int worst = 0;
    bool ok() const { return pixels > 0 && !bad; }
};

inline Diff compare(const uint8_t *pixels, uint64_t bytes, Layout gl, uint32_t phase, bool srgb) {
    if (!pixels || !gl.valid(bytes)) return {};
    Diff diff;
    for (uint32_t y = 0; y < gl.height; ++y) {
        const auto *row = pixels + gl.row(y);
        for (uint32_t x = 0; x < gl.width; ++x) {
            auto expected = pattern(x, gl.height - 1 - y, phase);
            if (srgb) expected = decode(expected);
            Color actual;
            std::memcpy(&actual, row + x * 4, sizeof(actual));
            const auto rgb = std::max({std::abs(expected.r - actual.r), std::abs(expected.g - actual.g),
                                       std::abs(expected.b - actual.b)});
            const auto alpha = std::abs(expected.a - actual.a);
            diff.worst = std::max({diff.worst, rgb, alpha});
            diff.bad += (rgb > (srgb ? 2 : 0) || alpha > 0);
            ++diff.pixels;
        }
    }
    return diff;
}

}
