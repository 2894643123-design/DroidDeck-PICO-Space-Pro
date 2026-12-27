#if defined(_WIN32) && !defined(OPENVR_BUILD_STATIC)
#define OPENVR_BUILD_STATIC
#endif
#include "vrc_scene_perf.h"

#include <cstdlib>

using namespace ddp::vrc;

static int checks = 0;
#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "Failed at line %d\n", __LINE__); std::exit(1); } ++checks; } while (0)

struct Fixture {
    Performance perf;
    Timing rows[5]{};
    Counters c{};
    uint32_t owner = 37;
    uint64_t ns = 1000000000;

    explicit Fixture(uint32_t first = 100) {
        c.m_nPid = owner;
        c.m_nNumFrameSubmits = 500;
        c.m_nNumFramePresents = 982;
        c.m_nNumReprojectedFrames = 480;
        c.m_flSumApplicationCPUTimeMS = 2400;
        c.m_flSumApplicationGPUTimeMS = 4500;
        for (unsigned i = 0; i < 5; ++i) {
            rows[i].m_nFrameIndex = first + i;
            rows[i].m_flSystemTimeInSeconds = 10.0 + i / 16.0;
        }
        rows[0].m_nNumFramePresents = 1;
        rows[1].m_nNumFramePresents = 2;
        rows[2].m_nNumFramePresents = 3;
        rows[3].m_nNumFramePresents = 0;
        rows[0].m_nNumDroppedFrames = 1;
        rows[0].m_nReprojectionFlags = vr::VRCompositor_ReprojectionAsync;
        rows[1].m_nReprojectionFlags = vr::VRCompositor_ReprojectionReason_Cpu |
                                       vr::VRCompositor_ReprojectionReason_Gpu;
        rows[2].m_nReprojectionFlags = vr::VRCompositor_ReprojectionMotion;
        rows[3].m_nReprojectionFlags = vr::VRCompositor_ReprojectionReason_Cpu |
                                       vr::VRCompositor_ReprojectionMotion;
        rows[0].m_flPreSubmitGpuMs = 4.25;
        rows[1].m_flPreSubmitGpuMs = 3.75;
        rows[2].m_flPreSubmitGpuMs = 0;
        rows[3].m_flPreSubmitGpuMs = NAN;
        rows[4].m_nNumFramePresents = 91;
        rows[4].m_flPreSubmitGpuMs = 75;
    }

    Outcome read() { return perf.observe(owner, rows, 5, c, ns); }

    void tick() {
        ns += 250000000;
        for (auto &r : rows) {
            r.m_nFrameIndex += 4;
            r.m_flSystemTimeInSeconds += .25;
        }
        if (c.m_nPid) {
            c.m_nNumFrameSubmits += 4;
            c.m_nNumFramePresents += 6;
            c.m_nNumReprojectedFrames += 3;
            c.m_flSumApplicationCPUTimeMS += 16.5;
            c.m_flSumApplicationGPUTimeMS += 29.5;
        }
    }

    void period() {
        for (unsigned i = 0; i < 4; ++i) {
            tick();
            CHECK(read() == (i == 3 ? Outcome::Report : Outcome::Waiting));
        }
    }

    bool contains(const char *part) const {
        return perf.size() && std::strstr(perf.data(), part);
    }
};

static void positive() {
    Fixture f;
    CHECK(f.read() == Outcome::Waiting);
    f.period();
    const char *expected =
        "{\"monotonicNs\":2000000000,\"elapsedNs\":1000000000,\"samples\":16,\"submits\":16,"
        "\"shown\":12,\"repeatPresents\":12,\"reprojected\":12,\"reprojectionFrames\":8,"
        "\"motionFrames\":8,\"dropped\":4,\"sceneGpuMs\":4.000,\"gpuSamples\":8,"
        "\"appCpuMs\":4.125,\"cpuSamples\":16,\"runElapsedNs\":1000000000,\"runSamples\":16,"
        "\"runSubmits\":16,\"runSceneGpuMs\":4.000,\"runGpuSamples\":8,"
        "\"runAppCpuMs\":4.125,\"runCpuSamples\":16,\"runShown\":12,"
        "\"appGpuMs\":7.375,\"appGpuSamples\":16,\"runAppGpuMs\":7.375,\"runAppGpuSamples\":16,"
        "\"timeouts\":0,\"timeoutPresents\":0,\"runTimeouts\":0,\"runTimeoutPresents\":0}\n";
    CHECK(std::strcmp(expected, f.perf.data()) == 0);
    CHECK(f.perf.size() == static_cast<int>(std::strlen(expected)));
    CHECK(f.perf.size() < static_cast<int>(MaxPerfBytes));
    f.rows[0].m_flPreSubmitGpuMs = 10;
    f.rows[1].m_flPreSubmitGpuMs = 0;
    f.period();
    CHECK(f.contains("\"runElapsedNs\":2000000000,\"runSamples\":32,\"runSubmits\":32"));
    CHECK(f.contains("\"sceneGpuMs\":10.000,\"gpuSamples\":4"));
    CHECK(f.contains("\"runSceneGpuMs\":6.000,\"runGpuSamples\":12"));
    CHECK(f.contains("\"runAppCpuMs\":4.125,\"runCpuSamples\":32"));
    CHECK(f.contains("\"runShown\":24"));
    CHECK(f.perf.discard() == Outcome::Discard && f.perf.size() == 0);
    CHECK(f.read() == Outcome::Waiting);
    f.period();
    CHECK(f.contains("\"runElapsedNs\":1000000000,\"runSamples\":16"));
    Fixture wrap(0xfffffff9);
    CHECK(wrap.read() == Outcome::Waiting);
    wrap.period();
    CHECK(wrap.contains("\"samples\":16,\"submits\":16"));
}

static void unsupported() {
    Fixture f;
    f.c = {};
    f.rows[0].m_flPreSubmitGpuMs = -1;
    f.rows[1].m_flPreSubmitGpuMs = INFINITY;
    for (auto &row : f.rows) row.m_nReprojectionFlags = vr::VRCompositor_ReprojectionAsync;
    CHECK(f.read() == Outcome::Waiting);
    f.period();
    CHECK(f.contains("\"submits\":null"));
    CHECK(f.contains("\"reprojected\":null,\"reprojectionFrames\":0,\"motionFrames\":0"));
    CHECK(f.contains("\"sceneGpuMs\":null,\"gpuSamples\":0,\"appCpuMs\":null,\"cpuSamples\":0"));
    CHECK(f.contains("\"runSubmits\":null,\"runSceneGpuMs\":null,\"runGpuSamples\":0"));
    CHECK(f.contains("\"runAppCpuMs\":null,\"runCpuSamples\":0"));
    CHECK(f.contains("\"runAppGpuMs\":null,\"runAppGpuSamples\":0"));
    CHECK(f.contains("\"runTimeouts\":null,\"runTimeoutPresents\":null"));
    Fixture g;
    CHECK(g.read() == Outcome::Waiting);
    g.c.m_flSumApplicationCPUTimeMS = NAN;
    g.period();
    CHECK(g.contains("\"appCpuMs\":null,\"cpuSamples\":0"));
    CHECK(g.contains("\"submits\":16"));
    Fixture h;
    CHECK(h.read() == Outcome::Waiting);
    for (int i = 0; i < 4; ++i) {
        h.tick();
        h.c.m_nNumFrameSubmits -= 4;
        h.c.m_nNumFramePresents -= 6;
        h.c.m_nNumReprojectedFrames -= 3;
        CHECK(h.read() == (i == 3 ? Outcome::Report : Outcome::Waiting));
    }
    CHECK(h.contains("\"submits\":null"));
    CHECK(h.contains("\"appCpuMs\":null,\"cpuSamples\":0"));
    CHECK(h.contains("\"reprojected\":null"));
}

static void variableCadence() {
    Fixture f;
    CHECK(f.read() == Outcome::Waiting);
    for (int i = 0; i < 4; ++i) {
        f.tick();
        f.ns += 2000000;
        CHECK(f.read() == (i == 3 ? Outcome::Report : Outcome::Waiting));
    }
    CHECK(f.contains("\"elapsedNs\":1008000000"));
    f.period();
    CHECK(f.contains("\"runElapsedNs\":2008000000"));
    CHECK(f.contains("\"runSubmits\":32"));
    Fixture g;
    CHECK(g.read() == Outcome::Waiting);
    g.tick();
    CHECK(g.read() == Outcome::Waiting);
    g.tick();
    for (auto &row : g.rows) row.m_flSystemTimeInSeconds += 0.25;
    CHECK(g.read() == Outcome::Waiting);
    g.tick();
    for (auto &row : g.rows) row.m_flSystemTimeInSeconds += 0.25;
    CHECK(g.read() == Outcome::Discard);
}

template<class Change>
static void breaksRun(Change mutate) {
    Fixture f;
    CHECK(f.read() == Outcome::Waiting);
    f.period();
    f.tick();
    mutate(f);
    CHECK(f.read() == Outcome::Discard);
    CHECK(!f.perf.size());
    CHECK(*f.perf.data() == '\0');
}

static void frozenCounters() {
    Fixture f;
    CHECK(f.read() == Outcome::Waiting);
    f.period();
    CHECK(f.contains("\"runSubmits\":16"));
    for (int i = 0; i < 4; ++i) {
        f.tick();
        f.c.m_nNumFrameSubmits -= 4;
        f.c.m_flSumApplicationCPUTimeMS -= 16.5;
        CHECK(f.read() == (i == 3 ? Outcome::Report : Outcome::Waiting));
    }
    CHECK(f.contains("\"submits\":null"));
    CHECK(f.contains("\"runSubmits\":null"));
    CHECK(f.contains("\"runAppCpuMs\":null,\"runCpuSamples\":0"));
    CHECK(f.contains("\"runShown\":24"));
    f.c.m_nNumFrameSubmits += 16;
    f.c.m_flSumApplicationCPUTimeMS += 66;
    f.period();
    CHECK(f.contains("\"submits\":null"));
    CHECK(f.contains("\"runSubmits\":null"));
    f.period();
    CHECK(f.contains("\"runElapsedNs\":1000000000,\"runSamples\":16,\"runSubmits\":16"));
    CHECK(f.contains("\"runAppCpuMs\":4.125,\"runCpuSamples\":16"));
    for (int i = 0; i < 4; ++i) {
        f.tick();
        f.c.m_flSumApplicationCPUTimeMS -= 16.5;
        CHECK(f.read() == (i == 3 ? Outcome::Report : Outcome::Waiting));
    }
    CHECK(f.contains("\"runSubmits\":32"));
    CHECK(f.contains("\"runAppCpuMs\":null,\"runCpuSamples\":0"));
    f.c.m_flSumApplicationCPUTimeMS += 66;
    f.period();
    CHECK(f.contains("\"runAppCpuMs\":null,\"runCpuSamples\":0"));
    f.period();
    CHECK(f.contains("\"runAppCpuMs\":4.125,\"runCpuSamples\":16"));
}

static void timeoutsAndGpu() {
    Fixture f;
    CHECK(f.read() == Outcome::Waiting);
    for (int i = 0; i < 8; ++i) {
        f.tick();
        if (!(i % 2)) ++f.c.m_nNumTimedOut;
        f.c.m_nNumFramePresentsTimedOut += 3;
        CHECK(f.read() == ((i % 4 == 3) ? Outcome::Report : Outcome::Waiting));
    }
    CHECK(f.contains("\"timeouts\":2,\"timeoutPresents\":12,\"runTimeouts\":4,\"runTimeoutPresents\":24"));
    CHECK(f.contains("\"runElapsedNs\":2000000000,\"runSamples\":32,\"runSubmits\":32"));
    CHECK(f.contains("\"runAppGpuMs\":7.375,\"runAppGpuSamples\":32"));
    CHECK(f.contains("\"runSceneGpuMs\":4.000,\"runGpuSamples\":16"));
    f.tick();
    f.c.m_nNumTimedOut = 0;
    CHECK(f.read() == Outcome::Discard && !f.perf.size());
    Fixture g;
    g.c.m_nNumFramePresentsTimedOut = 5;
    CHECK(g.read() == Outcome::Waiting);
    g.period();
    g.tick();
    g.c.m_nNumFramePresentsTimedOut = 4;
    CHECK(g.read() == Outcome::Discard && !g.perf.size());
    Fixture m;
    CHECK(m.read() == Outcome::Waiting);
    m.period();
    for (int i = 0; i < 4; ++i) {
        m.tick();
        m.c.m_flSumApplicationGPUTimeMS -= 29.5;
        CHECK(m.read() == (i == 3 ? Outcome::Report : Outcome::Waiting));
    }
    CHECK(m.contains("\"runAppGpuMs\":null,\"runAppGpuSamples\":0"));
    CHECK(m.contains("\"runSceneGpuMs\":4.000,\"runGpuSamples\":16"));
    CHECK(m.contains("\"runAppCpuMs\":4.125,\"runCpuSamples\":32"));
    m.c.m_flSumApplicationGPUTimeMS += 118;
    m.period();
    CHECK(m.contains("\"runAppGpuMs\":null,\"runAppGpuSamples\":0"));
    m.period();
    CHECK(m.contains("\"runAppGpuMs\":7.375,\"runAppGpuSamples\":16"));
    m.c.m_flSumApplicationGPUTimeMS = INFINITY;
    m.period();
    CHECK(m.contains("\"runAppGpuMs\":null,\"runAppGpuSamples\":0"));
    CHECK(m.contains("\"runSubmits\":80"));
}

int main() {
    timeoutsAndGpu();
    frozenCounters();
    positive();
    unsupported();
    variableCadence();
    breaksRun([](Fixture &f) { ++f.owner; f.c.m_nPid = f.owner; });
    breaksRun([](Fixture &f) { f.owner = 0; });
    breaksRun([](Fixture &f) { ++f.c.m_nPid; });
    breaksRun([](Fixture &f) { f.c = {}; });
    breaksRun([](Fixture &f) { ++f.c.m_nNumLoading; });
    breaksRun([](Fixture &f) { ++f.c.m_nNumFramePresentsLoading; });
    breaksRun([](Fixture &f) { f.c.m_nNumFrameSubmits = 0; });
    breaksRun([](Fixture &f) { f.c.m_flSumApplicationCPUTimeMS = 1; });
    breaksRun([](Fixture &f) { f.ns += 250000000; });
    breaksRun([](Fixture &f) { f.ns = 1; });
    breaksRun([](Fixture &f) { f.rows[1].m_nFrameIndex++; });
    breaksRun([](Fixture &f) { f.rows[2].m_flSystemTimeInSeconds = NAN; });
    breaksRun([](Fixture &f) { f.rows[2].m_flSystemTimeInSeconds -= 0.25; });
    breaksRun([](Fixture &f) { for (auto &row : f.rows) row.m_flSystemTimeInSeconds += 10; });
    breaksRun([](Fixture &f) { for (auto &row : f.rows) row.m_nFrameIndex += 10; });
    breaksRun([](Fixture &f) { for (auto &row : f.rows) row.m_nFrameIndex -= 4; });
    std::printf("PASS perf checks=%d\n", checks);
}
