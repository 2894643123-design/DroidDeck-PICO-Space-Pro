#pragma once
#include "vrc_scene_perf.h"

namespace ddp::vrc {

struct Trial {
    static constexpr unsigned Capacity = 1536;
    struct Interval {
        Count ns{}, submits{}, dropped{}, reprojections{}, presents{}, timedOutPresents{};
        MeanTime appGpu{}, appCpu{}, compositorGpu{};

        void add(uint64_t duration, const Counters &a, const Counters &b) {
            const Count frames = b.m_nNumFrameSubmits - a.m_nNumFrameSubmits;
            ns += duration;
            submits += frames;
            dropped += b.m_nNumDroppedFrames - a.m_nNumDroppedFrames;
            reprojections += b.m_nNumReprojectedFrames - a.m_nNumReprojectedFrames;
            presents += b.m_nNumFramePresents - a.m_nNumFramePresents;
            timedOutPresents += b.m_nNumFramePresentsTimedOut - a.m_nNumFramePresentsTimedOut;
            appGpu.add(b.m_flSumApplicationGPUTimeMS - a.m_flSumApplicationGPUTimeMS, frames);
            appCpu.add(b.m_flSumApplicationCPUTimeMS - a.m_flSumApplicationCPUTimeMS, frames);
            compositorGpu.add(b.m_flSumCompositorGPUTimeMS - a.m_flSumCompositorGPUTimeMS, frames);
        }

        bool encode(char (&out)[480]) const {
            char gpu[24], cpu[24], comp[24];
            int n = std::snprintf(out, sizeof out,
                "{\"elapsedNs\":%llu,\"submits\":%llu,\"presents\":%llu,\"dropped\":%llu,"
                "\"reprojected\":%llu,\"timedOutPresents\":%llu,\"appGpuMs\":%s,\"appGpuSamples\":%llu,\"appCpuMs\":%s,"
                "\"appCpuSamples\":%llu,\"compGpuMs\":%s,\"compGpuSamples\":%llu}",
                ns, submits, presents, dropped, reprojections, timedOutPresents,
                appGpu.samples == submits ? appGpu.encode(gpu) : "null", appGpu.samples,
                appCpu.samples == submits ? appCpu.encode(cpu) : "null", appCpu.samples,
                compositorGpu.samples == submits ? compositorGpu.encode(comp) : "null", compositorGpu.samples);
            return n > 0 && n < int(sizeof out);
        }
    };
    uint32_t owner{};
    Count lastNs{}, ticks{}, missing{}, mismatched{}, loadingTicks{}, startup{}, loading{}, timeout{};
    Count resets{}, spans{};
    bool previousLoading{};
    Counters last{};
    Interval all{}, normal{};

    void gap() { lastNs = 0; }

    bool observe(uint32_t pid, uint64_t ns, bool loadingNow, const Counters &c) {
        if (!pid || !ns) { gap(); return false; }
        if (owner != pid) { *this = {}; owner = pid; }
        ++ticks;
        if (loadingNow) ++loadingTicks;
        if (c.m_nPid != pid) {
            if (c.m_nPid) ++mismatched; else ++missing;
            gap();
            return true;
        }
        if (lastNs && ns > lastNs && ns - lastNs < MaxAgeNs) {
            if (c.m_nNumFrameSubmits < last.m_nNumFrameSubmits ||
                c.m_nNumFramePresents < last.m_nNumFramePresents ||
                c.m_nNumDroppedFrames < last.m_nNumDroppedFrames ||
                c.m_nNumReprojectedFrames < last.m_nNumReprojectedFrames ||
                c.m_nNumFramePresentsOnStartup < last.m_nNumFramePresentsOnStartup ||
                c.m_nNumFramePresentsLoading < last.m_nNumFramePresentsLoading ||
                c.m_nNumFramePresentsTimedOut < last.m_nNumFramePresentsTimedOut) {
                ++resets;
                gap();
            } else {
                const auto initial = c.m_nNumFramePresentsOnStartup - last.m_nNumFramePresentsOnStartup;
                const auto load = c.m_nNumFramePresentsLoading - last.m_nNumFramePresentsLoading;
                const auto stalled = c.m_nNumFramePresentsTimedOut - last.m_nNumFramePresentsTimedOut;
                startup += initial;
                loading += load;
                timeout += stalled;
                // Keep slow intervals in the denominator. Only separate explicit startup and loading.
                all.add(ns - lastNs, last, c);
                if (!initial && !load && !loadingNow && !previousLoading && c.m_nNumLoading == last.m_nNumLoading)
                    normal.add(ns - lastNs, last, c);
            }
        } else gap();
        if (!lastNs) ++spans;
        lastNs = ns;
        last = c;
        previousLoading = loadingNow;
        return true;
    }

    int encode(char (&out)[Capacity]) const {
        char a[480], b[480];
        if (!all.encode(a) || !normal.encode(b)) return 0;
        int n = std::snprintf(out, sizeof out,
            "{\"ticks\":%llu,\"missing\":%llu,\"mismatched\":%llu,\"loadingTicks\":%llu,"
            "\"startupPresents\":%llu,\"loadingPresents\":%llu,\"timedOutPresents\":%llu,"
            "\"resets\":%llu,\"spans\":%llu,\"all\":%s,\"normal\":%s}\n",
            ticks, missing, mismatched, loadingTicks, startup, loading, timeout, resets, spans, a, b);
        return n > 0 && n < int(sizeof out) ? n : 0;
    }
};

}
