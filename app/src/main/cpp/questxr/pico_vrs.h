#pragma once
#include <algorithm>
#include <array>
#include <charconv>
#include <cmath>
#include <cstdint>
#include <string_view>

namespace ddp::vrs {
inline bool sceneFresh(uint64_t timestamp, uint64_t now) {
    return timestamp && now >= timestamp && now - timestamp < 500000000ULL;
}

inline bool sceneActive(std::string_view input, uint64_t now, uint64_t *acceptedNs = nullptr) {
    const auto token = [&](std::string_view text) {
        if (input.substr(0, text.size()) != text) return false;
        input.remove_prefix(text.size());
        return true;
    };
    const auto number = [&](uint64_t &n) {
        const auto r = std::from_chars(input.data(), input.data() + input.size(), n);
        if (r.ec != std::errc{}) return false;
        input.remove_prefix(r.ptr - input.data());
        return n > 0;
    };
    uint64_t frames, timestamp;
    const bool valid = token(R"({"valid":true,"frames":)") && number(frames) &&
        token(R"(,"monotonicNs":)") && number(timestamp) && token("}") &&
        (input.empty() || input == "\n") && sceneFresh(timestamp, now);
    if (acceptedNs) *acceptedNs = valid ? timestamp : 0;
    return valid;
}

struct Region {
    int x, y, width, height;
    bool usable() const { return width > 0 && height > 0; }

    static Region fromUv(int w, int h, float x, float y, float width, float height) {
        if (w < 16 || h < 16 || w > 65536 || h > 65536 ||
            !(width > 0 && height > 0 && width < 1 && height < 1 && x >= 0 && y >= 0 &&
              x + width <= 1.00001f && y + height <= 1.00001f)) return {};
        const int l = int(std::floor(w * x)) & ~1;
        const int b = int(std::floor(h * y)) & ~1;
        const int r = std::min(w, (int(std::ceil(w * (x + width))) + 1) & ~1);
        const int t = std::min(h, (int(std::ceil(h * (y + height))) + 1) & ~1);
        return {l, b, r-l, t-b};
    }
};

constexpr int side = 32;
using Tile = std::array<uint8_t, side * side * 4>;
struct Proof {
    int fineEdges = 0, coarseEdges = 0, kept = 0, changed = 0, restored = 0;
    bool verified() const {
        return fineEdges >= 1900 && coarseEdges >= 850 && coarseEdges <= 1100 &&
            kept == 256 && changed >= 480 && restored == side * side;
    }
};
inline Proof compare(const Tile &fine, const Tile &coarse, const Tile &mixed, const Tile &restore) {
    const auto diff = [](const Tile &a, int x, const Tile &b, int y) {
        return std::max(std::abs(int(a[4*x]) - int(b[4*y])), std::abs(int(a[4*x+1]) - int(b[4*y+1])));
    };
    Proof proof{};
    for (int y = 0; y < side; ++y) for (int x = 0; x < side; ++x) {
        const int p = y * side + x;
        const auto edge = [&](int q) {
            proof.fineEdges += diff(fine, p, fine, q) > 1;
            proof.coarseEdges += diff(coarse, p, coarse, q) > 1;
        };
        if (x) edge(p-1);
        if (y) edge(p-side);
        if (x >= 8 && x < 24 && y >= 8 && y < 24)
            proof.kept += diff(fine, p, mixed, p) <= 1;
        else
            proof.changed += diff(fine, p, mixed, p) > 1 && diff(coarse, p, mixed, p) <= 1;
        proof.restored += diff(fine, p, restore, p) <= 1;
    }
    return proof;
}
}
