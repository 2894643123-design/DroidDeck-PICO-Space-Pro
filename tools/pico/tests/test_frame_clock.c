#include <assert.h>
#include <stdio.h>
#include "dd_frame_clock.h"

int main(void) {
    struct dd_frame_clock fc = {0};
    assert(dd_frame_ms(&fc, 1000000000) == -1);
    assert(atomic_load(&fc.count) == 0);
    assert(!atomic_load(&fc.pico_vr));
    dd_frame_record(&fc, 1000000000);
    assert(dd_frame_ms(&fc, 1000000000) == 0);
    assert(dd_frame_ms(&fc, 1009000000) == 9);
    dd_frame_record(&fc, 1016000000);
    assert(dd_frame_ms(&fc, 1016000000) == 16);
    atomic_store(&fc.pico_vr, true);
    dd_frame_record(&fc, 1048000000);
    assert(dd_frame_ms(&fc, 1048000000) == 20);
    assert(dd_frame_ms(&fc, 1040000000) == 20);
    assert(dd_frame_ms(&fc, 1081000000) == 33);
    assert(atomic_load(&fc.count) == 3);
    atomic_store(&fc.pico_vr, false);
    for (int frame = 1; frame <= 5000; ++frame) {
        int64_t t = 1048000000LL + 16000000LL * frame;
        dd_frame_record(&fc, t);
        assert(dd_frame_ms(&fc, t) >= 16 && dd_frame_ms(&fc, t) <= 20);
    }
    assert(atomic_load(&fc.count) == 5003);
    assert(dd_frame_ms(&fc, 81048000000LL) == 16);
    puts("Wayland monotonic frame clock, EMA and VR changes pass");
}
