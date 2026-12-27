#if defined(_WIN32) && !defined(OPENVR_BUILD_STATIC)
#define OPENVR_BUILD_STATIC
#endif
#include "vrc_scene_history.h"

#include <cstdlib>

using namespace ddp::vrc;

static int checks;
#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "Failed at line %d\n", __LINE__); std::exit(1); } ++checks; } while (0)

struct Compositor {
    unsigned serial = 100;
    unsigned fps = 32;
    unsigned batchSize{};
    unsigned calls{};
    bool stopped{}, corrupt{}, moved{}, oldest{}, noTimes{}, unfilled{};

    Timing timing(unsigned age) const {
        Timing row{};
        row.m_nFrameIndex = serial - age;
        row.m_flSystemTimeInSeconds = noTimes ? 0 : (100.0 + serial - age) / fps;
        row.m_nNumFramePresents = 1;
        return row;
    }

    unsigned GetFrameTimings(Timing *rows, unsigned n) {
        CHECK(rows[0].m_nSize == sizeof(*rows));
        if (batchSize > n) return batchSize;
        for (unsigned i = 0; i < batchSize; ++i)
            rows[i] = unfilled ? Timing{} : timing(batchSize - 1 - i);
        return batchSize;
    }

    bool GetFrameTiming(Timing *row, unsigned age) {
        CHECK(row->m_nSize == sizeof(*row));
        ++calls;
        if (stopped) return false;
        if (moved && calls == 2) ++serial;
        if (corrupt && age == 1) ++serial;
        *row = timing(oldest && age > 1 ? 1 : age);
        return true;
    }
};

static void normal() {
    FrameHistory h;
    Compositor c;
    Timing batch[BatchSize]{};
    c.batchSize = 5;
    CHECK(h.read(c, batch) == 5 && c.calls == 0);
    c.batchSize = 0;
    c.serial += 4;
    CHECK(h.read(c, batch) == 5);
    CHECK(c.calls == 6);
    for (unsigned i = 0; i < 5; ++i) CHECK(batch[i].m_nFrameIndex == 100 + i);
    c.batchSize = 1;
    c.serial += 3;
    CHECK(h.read(c, batch) == 4);
    c.batchSize = 4;
    c.unfilled = true;
    c.serial += 5;
    CHECK(h.read(c, batch) == 6);
    c.batchSize = BatchSize + 1;
    CHECK(h.read(c, batch) == 0);
    c.unfilled = false;
    c.batchSize = 0;
    c.serial += 2;
    CHECK(h.read(c, batch) == 2);
    c.serial += BatchSize;
    CHECK(h.read(c, batch) == 0);
}

static void rejectsGaps() {
    FrameHistory h;
    Compositor c;
    Timing batch[BatchSize]{};
    c.stopped = true;
    CHECK(!h.read(c, batch));
    c.stopped = false;
    c.noTimes = true;
    CHECK(!h.read(c, batch));
    c.noTimes = false;
    c.calls = 0;
    c.moved = true;
    CHECK(h.read(c, batch) == 2);
    CHECK(batch[1].m_nFrameIndex == 101);
    c.serial += 5;
    c.oldest = true;
    CHECK(!h.read(c, batch));
    c.oldest = false;
    c.corrupt = true;
    CHECK(!h.read(c, batch));
    c.corrupt = false;
    c.serial = 0xfffffffc;
    CHECK(h.read(c, batch) == 2);
    c.serial += 2;
    CHECK(h.read(c, batch) == 3);
}

static void pipeline() {
    FrameHistory h;
    Compositor c;
    Timing batch[BatchSize]{};
    Window scene;
    Performance perf;
    Outcome outcome = Outcome::Waiting;
    uint64_t now = 1000000000;
    for (unsigned step = 0; step < 10; ++step) {
        c.serial += 4;
        auto n = h.read(c, batch);
        Frame rows[BatchSize]{};
        for (unsigned i = 0; i < n; ++i)
            rows[i] = {batch[i].m_nFrameIndex, batch[i].m_flSystemTimeInSeconds, batch[i].m_nNumFramePresents > 0};
        auto signal = scene.sample(7, 7, rows, n, now, now + 1);
        if (!signal.frames) h.reset();
        if (!step) CHECK(!signal.frames);
        else {
            CHECK(signal.frames > 0);
            outcome = perf.observe(7, batch, n, {}, now);
        }
        now += 125000000;
    }
    CHECK(outcome == Outcome::Report);
    CHECK(std::strstr(perf.data(), "\"runSubmits\":null"));
    CHECK(std::strstr(perf.data(), "\"runShown\":32"));
    CHECK(std::strstr(perf.data(), "\"runElapsedNs\":1000000000"));
    c.stopped = true;
    CHECK(h.read(c, batch) == 0);
    CHECK(!scene.sample(7, 7, nullptr, 0, now, now + 1).frames);
    CHECK(perf.discard() == Outcome::Discard && perf.size() == 0);
}

static void cadence(unsigned fps, bool singleRowApi) {
    Compositor c;
    c.batchSize = singleRowApi ? 0 : BatchSize;
    c.fps = fps;
    FrameHistory history;
    Window scene;
    Performance perf;
    unsigned reports = 0;
    uint64_t lastNew = 0;
    for (unsigned step = 0; step <= 96; ++step) {
        const uint64_t now = 10000000000ULL + 125000000ULL * step;
        c.serial = 200 + step * fps / 8;
        Timing rows[BatchSize]{};
        Frame markers[BatchSize]{};
        auto n = history.read(c, rows);
        CHECK(n >= 2 && n <= BatchSize);
        for (unsigned i = 0; i < n; ++i) {
            rows[i].m_flPreSubmitGpuMs = 12.5;
            markers[i] = {rows[i].m_nFrameIndex, rows[i].m_flSystemTimeInSeconds, true};
        }
        const auto signal = scene.sample(7, 7, markers, n, now, now + 10);
        if (!signal.frames) {
            history.reset();
            perf.discard();
            continue;
        }
        if (signal.advanced) lastNew = now + 10;
        CHECK(signal.monotonicNs == lastNew && now + 10 - lastNew < MaxAgeNs);
        Counters stats{};
        stats.m_nPid = 7;
        stats.m_nNumFrameSubmits = c.serial;
        stats.m_nNumFramePresents = 100 + 9 * step;
        stats.m_flSumApplicationGPUTimeMS = c.serial * 18.75;
        stats.m_nNumTimedOut = step / 4;
        stats.m_nNumFramePresentsTimedOut = step * 2;
        const auto result = perf.observe(7, rows, n, stats, now + 5, signal.advanced);
        if (result != Outcome::Report) continue;
        ++reports;
        CHECK(signal.advanced);
        char submits[40];
        std::snprintf(submits, sizeof(submits), "\"submits\":%u,", fps);
        CHECK(std::strstr(perf.data(), submits));
        CHECK(std::strstr(perf.data(), "\"elapsedNs\":1000000000,"));
        CHECK(std::strstr(perf.data(), "\"sceneGpuMs\":12.500,"));
        CHECK(std::strstr(perf.data(), "\"appGpuMs\":18.750,"));
        CHECK(std::strstr(perf.data(), "\"timeouts\":2,\"timeoutPresents\":16,"));
    }
    CHECK(reports == (fps <= 2 ? 0u : 11u));
}

int main() {
    constexpr unsigned rates[] = {1, 2, 3, 4, 5, 6, 7, 8, 12, 24, 36, 72};
    for (auto rate : rates) {
        cadence(rate, false);
        cadence(rate, true);
    }
    normal();
    rejectsGaps();
    pipeline();
    std::printf("PASS history checks=%d\n", checks);
}
