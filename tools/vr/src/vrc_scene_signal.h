#pragma once

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>

namespace ddp::vrc {

inline constexpr uint64_t MaxAgeNs = 500000000;
inline constexpr unsigned BatchSize = 32;
inline constexpr unsigned MaxBytes = 96;

inline bool matches(uint32_t scene, uint32_t focus, uint32_t lastRenderer,
                    const char *key, bool keyRead, bool dashboard) {
    return scene && scene == focus && scene == lastRenderer && !dashboard &&
           keyRead && key && !std::strcmp(key, "steam.app.438100");
}

struct Signal {
    uint64_t frames{};
    uint64_t monotonicNs{};
    bool advanced{};

    int encode(char (&out)[MaxBytes]) const {
        const int n = std::snprintf(out, sizeof(out),
            "{\"valid\":%s,\"frames\":%llu,\"monotonicNs\":%llu}\n",
            frames ? "true" : "false", static_cast<unsigned long long>(frames),
            static_cast<unsigned long long>(monotonicNs));
        return n > 0 && n < static_cast<int>(sizeof(out)) ? n : 0;
    }
};

struct Frame {
    uint32_t index;
    double time;
    bool presented;
};

class Window {
    uint32_t owner_{};
    Frame last_{};
    uint64_t checked_{};
    uint64_t presentedNs_{};
    uint64_t frames_{};

    static bool newer(const Frame &frame, const Frame &previous) {
        const uint32_t advance = frame.index - previous.index;
        return advance && advance < 0x80000000u && frame.time > previous.time;
    }

public:
    Signal reset(uint64_t now) {
        *this = {};
        return {0, now};
    }

    Signal sample(uint32_t before, uint32_t after, const Frame *frames, unsigned n,
                  uint64_t beginNs, uint64_t endNs) {
        if (!before || before != after || !frames || n < 2 || n > BatchSize || !beginNs ||
            endNs < beginNs || endNs - beginNs >= MaxAgeNs / 2) return reset(endNs);
        for (unsigned i = 0; i < n; ++i) {
            if (!std::isfinite(frames[i].time) || frames[i].time <= 0 ||
                (i && !newer(frames[i], frames[i - 1]))) return reset(endNs);
        }
        const Frame &latest = frames[n - 1];
        if (before != owner_ || beginNs <= checked_ || beginNs - checked_ >= MaxAgeNs ||
            (latest.index != last_.index && !newer(latest, last_))) {
            reset(endNs);
            owner_ = before;
            checked_ = endNs;
            // OpenVR includes history belonging to the previous scene in the first batch.
            last_ = latest;
            return {0, endNs};
        }
        checked_ = endNs;
        if (frames_ && endNs - presentedNs_ >= MaxAgeNs) frames_ = 0;
        uint64_t added = 0;
        // The newest compositor frame may still be in flight.
        for (unsigned i = 0; i + 1 < n; ++i) {
            if (!newer(frames[i], last_)) continue;
            last_ = frames[i];
            if (last_.presented) ++added;
        }
        // Polling more often than the game presents must not renew an old frame's lifetime.
        if (added) {
            frames_ += added;
            presentedNs_ = endNs;
        }
        return {frames_, frames_ ? presentedNs_ : endNs, added != 0};
    }
};

}
