#if defined(_WIN32) && !defined(OPENVR_BUILD_STATIC)
#define OPENVR_BUILD_STATIC
#endif
#include "vrc_scene_trial.h"
#ifdef NDEBUG
#undef NDEBUG
#endif
#include <cassert>

using namespace ddp::vrc;

int main() {
    Trial t;
    Counters c{};
    const uint32_t pid = 61009;
    constexpr uint64_t period = 125000000;
    uint64_t ns = 1000000000;
    assert(!t.observe(0, ns, false, c));
    assert(t.observe(pid, ns, false, c));
    assert(t.missing == 1 && !t.all.ns);
    c.m_nPid = 77;
    assert(t.observe(pid, ns += period, true, c));
    assert(t.mismatched == 1 && t.loadingTicks == 1 && !t.all.ns);
    c.m_nPid = pid;
    assert(t.observe(pid, ns += period, false, c));
    for (int i = 1; i <= 8; ++i) {
        c.m_nNumFramePresents += 10;
        c.m_nNumReprojectedFrames += 8;
        c.m_nNumFrameSubmits += 2;
        c.m_flSumApplicationGPUTimeMS += 90;
        c.m_flSumApplicationCPUTimeMS += 52;
        c.m_flSumCompositorGPUTimeMS += 5;
        if (i == 1) {
            c.m_nNumFramePresentsOnStartup += 10;
            c.m_nNumFramePresentsTimedOut += 2;
        }
        if (i == 4) c.m_nNumFramePresentsLoading += 10;
        if (i == 8) c.m_nNumFramePresentsTimedOut += 5;
        assert(t.observe(pid, ns += period, i == 4, c));
    }
    assert(t.all.ns == 1000000000 && t.all.submits == 16 && t.all.presents == 80);
    assert(t.all.reprojections == 64 && t.all.appGpu.samples == 16);
    assert(t.normal.ns == 5 * period && t.normal.submits == 10 && t.normal.appCpu.samples == 10);
    assert(t.timeout == 7 && t.loading == 10 && t.startup == 10);
    assert(t.normal.timedOutPresents == 5 && t.all.timedOutPresents == 7);
    char out[Trial::Capacity];
    assert(t.encode(out) > 0 && !std::strstr(out, "61009") && !std::strstr(out,"pid"));
    assert(std::strstr(out, "\"appGpuMs\":45.000") && std::strstr(out,"\"appCpuMs\":26.000"));
    assert(std::strstr(out,"\"compGpuMs\":2.500"));
    auto partial = t;
    ++partial.normal.submits;
    assert(partial.encode(out) > 0 && std::strstr(out, "\"appCpuMs\":null"));
    assert(std::strstr(out, "\"timedOutPresents\":5,"));
    assert(t.observe(pid, ns += period, false, c));
    assert(t.all.ns == 9 * period && t.all.submits == 16);
    t.gap();
    c.m_nNumFrameSubmits += 20;
    assert(t.observe(pid, ns += period, false, c));
    assert(t.all.ns == 9 * period && t.all.submits == 16 && t.spans == 2);
    assert(t.observe(pid, ns += MaxAgeNs, false, c));
    assert(t.spans == 3 && t.all.ns == 9 * period);
    c.m_nNumFrameSubmits = 0;
    assert(t.observe(pid, ns += period, false, c));
    assert(t.resets == 1 && t.all.submits == 16);
    c.m_nPid = pid + 1;
    assert(t.observe(pid + 1, ns += period, false, c));
    assert(!t.all.ns && !t.normal.ns && !t.resets && !t.all.appCpu.samples);
    assert(t.encode(out) > 0 && std::strstr(out,"\"appGpuMs\":null"));
    std::puts("PASS: trial timing separates game submissions, stalls, startup and inactive gaps");
}
