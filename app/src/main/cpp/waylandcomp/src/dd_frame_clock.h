#pragma once

#include <stdbool.h>
#include <stdint.h>
#include <stdatomic.h>

struct dd_frame_clock {
    _Atomic bool pico_vr;
    _Atomic int64_t count;
    _Atomic int64_t last_ns;
    _Atomic int64_t interval_ns;
};

static inline void dd_frame_record(struct dd_frame_clock *clock, int64_t now) {
    const int64_t previous = atomic_load_explicit(&clock->last_ns, memory_order_relaxed);
    if (previous > 0 && now > previous) {
        const int64_t gap = now - previous;
        const int64_t smooth = atomic_load_explicit(&clock->interval_ns, memory_order_relaxed);
        atomic_store_explicit(&clock->interval_ns, smooth ? (3 * smooth + gap) / 4 : gap, memory_order_relaxed);
    }
    atomic_store_explicit(&clock->last_ns, now, memory_order_release);
    atomic_fetch_add_explicit(&clock->count, 1, memory_order_relaxed);
}

static inline int64_t dd_frame_ms(const struct dd_frame_clock *clock, int64_t now) {
    const int64_t last = atomic_load_explicit(&clock->last_ns, memory_order_acquire);
    if (!last) return -1;
    const int64_t interval = atomic_load_explicit(&clock->interval_ns, memory_order_relaxed);
    const int64_t age = now - last;
    return (age > interval ? age : interval) / 1000000;
}
