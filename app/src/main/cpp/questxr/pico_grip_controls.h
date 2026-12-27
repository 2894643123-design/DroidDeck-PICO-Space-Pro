#pragma once
#include "xr_tracking.h"
#include <cmath>

namespace ddp {

class GripControls {
    int64_t chord_ = 0;
    bool draining_[2]{};
    bool triggers_[2]{};

    static bool neutral(const DroidDeckXrHand &h) {
        constexpr auto clicks = DROIDDECK_XR_STICK_CLICK | DROIDDECK_XR_PRIMARY_CLICK |
            DROIDDECK_XR_SECONDARY_CLICK | DROIDDECK_XR_MENU_CLICK;
        return !(h.buttons & clicks) && h.trigger < .3f && h.squeeze < .35f &&
            std::abs(h.stick[0]) < .35f && std::abs(h.stick[1]) < .35f;
    }

public:
    static bool tracked(uint64_t flags) { return (flags & 15u) == 15u; }

    void close() {
        draining_[0] = draining_[1] = true;
        chord_ = 0;
        triggers_[0] = triggers_[1] = false;
    }

    bool begin(int64_t now, bool focused, bool automatic, const bool active[2], DroidDeckXrHand input[2]) {
        if (draining_[0] || draining_[1]) {
            for (int i = 0; i < 2; ++i) {
                if (!draining_[i]) continue;
                if (focused && active[i] && neutral(input[i])) draining_[i] = false;
                input[i] = {};
            }
            return false;
        }
        if (!focused) { chord_ = 0; return false; }
        const bool down = active[0] && active[1] &&
            (input[0].buttons & input[1].buttons & DROIDDECK_XR_STICK_CLICK);
        if (down) {
            input[0].buttons &= ~DROIDDECK_XR_STICK_CLICK;
            input[1].buttons &= ~DROIDDECK_XR_STICK_CLICK;
            if (!chord_ || now < chord_) chord_ = now;
        } else chord_ = 0;
        return (automatic && (active[0] || active[1])) || (down && now - chord_ >= 850000000LL);
    }

    int buttons(const DroidDeckXrHand input[2]) {
        int flags = 0;
        for (int i = 0; i < 2; ++i) {
            if (input[i].buttons & DROIDDECK_XR_PRIMARY_CLICK) flags |= i ? 1 : 4;
            if (input[i].buttons & DROIDDECK_XR_SECONDARY_CLICK) flags |= i ? 2 : 8;
            triggers_[i] = input[i].trigger >= (triggers_[i] ? .32f : .67f);
            if (triggers_[i]) flags |= i ? 32 : 16;
        }
        return flags;
    }
};
}
