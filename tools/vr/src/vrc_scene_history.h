#pragma once

#include "vrc_scene_perf.h"

namespace ddp::vrc {

class FrameHistory {
    bool known_{};
    uint32_t completed_{};

    unsigned remember(const Timing *rows, unsigned n) {
        known_ = true;
        completed_ = rows[n - 2].m_nFrameIndex;
        return n;
    }

    template<class Compositor>
    static bool one(Compositor &compositor, Timing &out, unsigned ago) {
        out = {};
        out.m_nSize = sizeof(out);
        return compositor.GetFrameTiming(&out, ago) &&
               std::isfinite(out.m_flSystemTimeInSeconds) && out.m_flSystemTimeInSeconds > 0;
    }

public:
    unsigned reset() {
        known_ = false;
        return 0;
    }

    template<class Compositor>
    unsigned read(Compositor &compositor, Timing (&rows)[BatchSize]) {
        rows[0].m_nSize = sizeof(rows[0]);
        const auto n = compositor.GetFrameTimings(rows, BatchSize);
        if (n > BatchSize) return reset();
        if (n >= 2 && (rows[n - 1].m_flSystemTimeInSeconds != 0 ||
                       rows[n - 2].m_flSystemTimeInSeconds != 0)) return remember(rows, n);

        // GetFrameTiming can repeat the oldest row if the requested history is unavailable.
        for (int attempt = 0; attempt < 2; ++attempt) {
            Timing head{}, latest{}, check{};
            if (!one(compositor, head, 0) || !one(compositor, latest, 1)) return reset();
            if (latest.m_nFrameIndex + 1 != head.m_nFrameIndex ||
                latest.m_flSystemTimeInSeconds >= head.m_flSystemTimeInSeconds) continue;
            const uint32_t gained = known_ ? latest.m_nFrameIndex - completed_ : 1;
            if (gained >= BatchSize) return reset();
            const unsigned count = gained > 1 ? gained + 1 : 2;
            rows[count - 1] = head;
            rows[count - 2] = latest;
            bool ordered = true;
            for (unsigned age = 2; age < count; ++age) {
                auto &older = rows[count - 1 - age];
                if (!one(compositor, older, age)) return reset();
                if (older.m_nFrameIndex + age != head.m_nFrameIndex ||
                    older.m_flSystemTimeInSeconds >= rows[count - age].m_flSystemTimeInSeconds) {
                    ordered = false;
                    break;
                }
            }
            if (ordered && one(compositor, check, 0) && check.m_nFrameIndex == head.m_nFrameIndex &&
                check.m_flSystemTimeInSeconds == head.m_flSystemTimeInSeconds) return remember(rows, count);
        }
        return reset();
    }
};

}
