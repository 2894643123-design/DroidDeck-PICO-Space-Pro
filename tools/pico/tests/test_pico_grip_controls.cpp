#include "pico_grip_controls.h"
#include "pico_controller_alignment.h"
#include <cassert>
#include <cstdio>

int main() {
    ddp::GripControls gate;
    bool active[2]{true,true};
    DroidDeckXrHand hands[2]{};
    auto open = [&](int64_t ms, bool focused = true, bool automatic = false) {
        for (auto &h : hands) h.buttons = DROIDDECK_XR_STICK_CLICK;
        const bool show = gate.begin(ms * 1000000LL, focused, automatic, active, hands);
        if (focused && active[0] && active[1]) assert(!(hands[0].buttons | hands[1].buttons));
        return show;
    };
    assert(!open(1) && !open(845));
    assert(!open(852, false));
    assert(!open(900) && open(1750));
    hands[0].buttons = hands[1].buttons = DROIDDECK_XR_PRIMARY_CLICK;
    hands[0].trigger = .69f;
    assert(gate.buttons(hands) == (1|4|16));
    hands[1].trigger = .9f;
    hands[0].trigger = .40f;
    hands[1].buttons = DROIDDECK_XR_SECONDARY_CLICK;
    assert(gate.buttons(hands) == (2|4|16|32));
    gate.close();
    assert(!open(1800));
    hands[0].trigger = hands[1].trigger = 0;
    hands[1].stick[1] = 1.f;
    assert(!gate.begin(1850000000LL,true,true,active,hands));
    assert(hands[1].stick[1] == 0);
    assert(!gate.begin(1851000000LL,true,false,active,hands));
    active[0] = false;
    assert(!open(1901) && !open(2850));
    assert(open(2852,true,true));
    assert(!gate.tracked(3u) && !gate.tracked(7u) && gate.tracked(15u) && gate.tracked(31u));
    gate.close();
    hands[0] = hands[1] = {};
    hands[1].buttons = DROIDDECK_XR_PRIMARY_CLICK;
    assert(!gate.begin(2900000000LL,false,false,active,hands));
    assert(hands[1].buttons == 0);
    active[0] = true;
    active[1] = false;
    assert(!gate.begin(3000000000LL,true,false,active,hands));
    hands[0].trigger = 1.f;
    hands[1].buttons = DROIDDECK_XR_PRIMARY_CLICK;
    active[1] = true;
    assert(!gate.begin(3010000000LL,true,false,active,hands));
    assert(hands[0].trigger == 1.f && hands[1].buttons == 0);
    assert(!gate.begin(3020000000LL,true,false,active,hands));
    hands[1].buttons = DROIDDECK_XR_PRIMARY_CLICK;
    assert(!gate.begin(3030000000LL,true,false,active,hands));
    assert(hands[1].buttons == DROIDDECK_XR_PRIMARY_CLICK);
    using namespace droiddeck::pico;
    for (int d=-120; d<=120; d+=5) {
        const DroidDeckXrPose raw{{0,.6f,0,.8f}, {.29f,1.2f,-.33f},15};
        const auto grip = applyControllerAlignment(raw, {{d,-d,d/3,d/2,d/3,-d/2}});
        const auto model = questOriginFromGrip(grip);
        const auto &r = model.orientation;
        const AlignmentQuat q{r[0],r[1],r[2],r[3]};
        const auto delta = multiply(multiply(q,{0,.003f,.097f,0}),{-q.x,-q.y,-q.z,q.w});
        assert(std::abs(model.position[0]+delta.x-grip.position[0])<1e-6f);
        assert(std::abs(model.position[1]+delta.y-grip.position[1])<1e-6f);
        assert(std::abs(model.position[2]+delta.z-grip.position[2])<1e-6f);
        const auto rotated = multiply(q,{std::sin(.04395612f),0,0,std::cos(.04395612f)});
        assert(std::abs(rotated.x - grip.orientation[0])<1e-5f);
        assert(std::abs(rotated.y - grip.orientation[1])<1e-5f);
        assert(std::abs(rotated.z - grip.orientation[2])<1e-5f);
        assert(std::abs(rotated.w - grip.orientation[3])<1e-5f);
    }
    std::puts("PASS: Quest pivot and trim across 49 positions, entry, focus, trigger and release gating");
}
