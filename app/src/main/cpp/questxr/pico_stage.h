#pragma once
#include "pico_math.h"

namespace ddp {
struct CinemaStage {
    XrPosef anchor{{0,0,0,1}, {0,1.6f,0}};
    bool visible = false, settled = false;
    XrTime firstFocus = 0;

    void update(XrTime time, bool focused, const XrSpaceLocation &head, bool manual = false) {
        if (!focused || !valid(head.locationFlags)) {
            firstFocus = 0;
            return;
        }
        if (settled && !manual) return;
        if (!firstFocus) firstFocus = time;
        if (visible && !manual && time-firstFocus < 350000000LL) return;
        const auto look = forward(head.pose.orientation);
        float yaw = std::atan2(-look.x, -look.z);
        if (look.x*look.x + look.z*look.z < .0001f) yaw = 0;
        const float pitch = std::asin(std::clamp(look.y,-1.f,1.f));
        const float a = std::sin(yaw*.5f), b = std::cos(yaw*.5f);
        const float c = std::sin(pitch*.5f), d = std::cos(pitch*.5f);
        anchor = {{b*c, a*d, -a*c, b*d}, head.pose.position};
        settled = visible || manual;
        visible = true;
    }

    void layout(Panel &screen, Panel &bar, int level, float aspect, float toolbarAspect) const {
        const float width = 1.8f + .36f*std::clamp(level,0,4);
        screen.size.width = std::min(width, 2.05f * aspect);
        screen.size.height = screen.size.width / aspect;
        bar.size.width = std::min(2.38f, width);
        bar.size.height = bar.size.width / toolbarAspect;
        auto place = [&](Panel &panel, float y) {
            const auto off = rotate(anchor.orientation, {0,y,-2.f});
            panel.pose = {anchor.orientation, {anchor.position.x+off.x,anchor.position.y+off.y,anchor.position.z+off.z}};
        };
        constexpr float gap = .035f;
        place(screen, (bar.size.height+gap)*.5f);
        place(bar, -(screen.size.height+gap)*.5f);
    }
};

struct DepthRefresh {
    bool needed = true;
    XrTime changedAt = 0;
    void reset() { needed = true; changedAt = 0; }
    void change(XrTime now) { needed = true; changedAt = now; }
    bool validMap(XrTime last) const { return last && (!changedAt || changedAt < last + 350000000LL); }
};
}
