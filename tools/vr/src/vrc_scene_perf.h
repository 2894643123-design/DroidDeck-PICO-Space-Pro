#pragma once

#include "openvr.h"
#include "vrc_scene_signal.h"

namespace ddp::vrc {

inline constexpr unsigned MaxPerfBytes = 1024;
inline constexpr uint64_t ReportNs = 1000000000;

using Timing = vr::Compositor_FrameTiming;
using Counters = vr::Compositor_CumulativeStats;
using Count = unsigned long long;

enum class Outcome { Discard, Waiting, Report };

struct MeanTime {
    double ms{};
    Count samples{};

    void add(double duration, Count count = 1) {
        if (!count || !std::isfinite(duration)) return;
        const double average = duration / static_cast<double>(count);
        if (average < 0.0005 || average >= 60000) return;
        ms += duration;
        samples += count;
    }

    const char *encode(char (&buf)[24]) const {
        if (!samples) return "null";
        const auto us = static_cast<Count>(ms * 1000.0 / samples + 0.5);
        std::snprintf(buf, sizeof(buf), "%llu.%03llu", us / 1000, us % 1000);
        return buf;
    }
};

struct SampleTotals {
    Count samples{}, shown{}, repeats{}, flags{}, motion{}, drops{};
    MeanTime gpu{};

    void add(const Timing &r) {
        ++samples;
        if (r.m_nNumFramePresents) {
            ++shown;
            repeats += r.m_nNumFramePresents - 1;
        }
        // ReprojectionAsync only indicates a runtime mode, not an actual reuse.
        flags += !!(r.m_nReprojectionFlags &
                    (vr::VRCompositor_ReprojectionReason_Cpu | vr::VRCompositor_ReprojectionReason_Gpu));
        motion += !!(r.m_nReprojectionFlags & vr::VRCompositor_ReprojectionMotion);
        drops += r.m_nNumDroppedFrames;
        gpu.add(r.m_flPreSubmitGpuMs);
    }
};

struct CounterDelta {
    Count submits{}, reprojected{}, timeouts{}, timeoutPresents{};
    bool haveProjection{}, haveTimeouts{};
    MeanTime cpu{}, appGpu{};

    CounterDelta(const Counters &first, const Counters &last) {
        if (!first.m_nPid || first.m_nPid != last.m_nPid) return;
        submits = last.m_nNumFrameSubmits - first.m_nNumFrameSubmits;
        const auto presents = last.m_nNumFramePresents - first.m_nNumFramePresents;
        reprojected = last.m_nNumReprojectedFrames - first.m_nNumReprojectedFrames;
        haveProjection = presents && reprojected <= presents;
        timeouts = last.m_nNumTimedOut - first.m_nNumTimedOut;
        timeoutPresents = last.m_nNumFramePresentsTimedOut - first.m_nNumFramePresentsTimedOut;
        haveTimeouts = presents || timeouts || timeoutPresents;
        if (first.m_flSumApplicationCPUTimeMS >= 0) {
            cpu.add(last.m_flSumApplicationCPUTimeMS - first.m_flSumApplicationCPUTimeMS, submits);
        }
        if (first.m_flSumApplicationGPUTimeMS >= 0)
            appGpu.add(last.m_flSumApplicationGPUTimeMS - first.m_flSumApplicationGPUTimeMS, submits);
    }
};

class Performance {
    uint32_t owner_{};
    uint32_t index_{};
    double seconds_{}, runSeconds_{};
    uint64_t lastNs_{}, periodNs_{}, runNs_{};
    Counters last_{}, period_{}, run_{};
    SampleTotals interval_{}, total_{};
    bool missingSubmits_{}, missingCpu_{}, missingAppGpu_{}, gpuInterrupted_{};
    MeanTime cpuRun_{}, appGpuRun_{};
    char report_[MaxPerfBytes]{};
    int length_{};

    static bool continuous(const Counters &p, const Counters &c) {
        if (p.m_nPid != c.m_nPid) return false;
        if (!p.m_nPid) return true;
        return p.m_nNumFrameSubmits <= c.m_nNumFrameSubmits &&
               p.m_nNumFramePresents <= c.m_nNumFramePresents &&
               p.m_nNumReprojectedFrames <= c.m_nNumReprojectedFrames &&
               p.m_nNumDroppedFrames <= c.m_nNumDroppedFrames &&
               p.m_nNumLoading == c.m_nNumLoading &&
               p.m_nNumFramePresentsLoading == c.m_nNumFramePresentsLoading &&
               p.m_nNumTimedOut <= c.m_nNumTimedOut &&
               p.m_nNumFramePresentsTimedOut <= c.m_nNumFramePresentsTimedOut &&
               !(p.m_flSumApplicationCPUTimeMS > c.m_flSumApplicationCPUTimeMS);
    }

    static const char *number(Count value, bool supported, char (&buf)[24]) {
        if (!supported) return "null";
        std::snprintf(buf, sizeof(buf), "%llu", value);
        return buf;
    }

    bool format() {
        CounterDelta part(period_, last_), run(run_, last_);
        // A newly advancing cumulative counter can include work from a previous stalled interval.
        const bool rebase = missingSubmits_ && part.submits;
        const bool cpuRebase = missingCpu_ && part.cpu.samples;
        if (gpuInterrupted_) part.appGpu = {};
        gpuInterrupted_ = false;
        const bool gpuRebase = missingAppGpu_ && part.appGpu.samples;
        missingSubmits_ = !part.submits;
        missingCpu_ = !part.cpu.samples;
        missingAppGpu_ = !part.appGpu.samples;
        if (missingSubmits_ || rebase) {
            part.submits = run.submits = 0;
            part.cpu = {};
            part.appGpu = {};
        }
        if (cpuRebase) part.cpu = {};
        if (gpuRebase) part.appGpu = {};
        if (part.cpu.samples) cpuRun_.add(part.cpu.ms, part.cpu.samples);
        else cpuRun_ = {};
        if (part.appGpu.samples) appGpuRun_.add(part.appGpu.ms, part.appGpu.samples);
        else appGpuRun_ = {};
        char submit[24], proj[24], allSubmit[24], gpu[24], cpu[24], allGpu[24], allCpu[24];
        char appGpu[24], allAppGpu[24], timeout[24], timed[24], allTimeout[24], allTimed[24];
        length_ = std::snprintf(report_, sizeof(report_),
            "{\"monotonicNs\":%llu,\"elapsedNs\":%llu,\"samples\":%llu,\"submits\":%s,"
            "\"shown\":%llu,\"repeatPresents\":%llu,\"reprojected\":%s,\"reprojectionFrames\":%llu,"
            "\"motionFrames\":%llu,\"dropped\":%llu,\"sceneGpuMs\":%s,\"gpuSamples\":%llu,"
            "\"appCpuMs\":%s,\"cpuSamples\":%llu,\"runElapsedNs\":%llu,\"runSamples\":%llu,"
            "\"runSubmits\":%s,\"runSceneGpuMs\":%s,\"runGpuSamples\":%llu,"
            "\"runAppCpuMs\":%s,\"runCpuSamples\":%llu,\"runShown\":%llu,"
            "\"appGpuMs\":%s,\"appGpuSamples\":%llu,\"runAppGpuMs\":%s,\"runAppGpuSamples\":%llu,"
            "\"timeouts\":%s,\"timeoutPresents\":%s,\"runTimeouts\":%s,\"runTimeoutPresents\":%s}\n",
            Count(lastNs_), Count(lastNs_ - periodNs_), interval_.samples,
            number(part.submits, part.submits > 0, submit), interval_.shown, interval_.repeats,
            number(part.reprojected, part.haveProjection, proj), interval_.flags, interval_.motion, interval_.drops,
            interval_.gpu.encode(gpu), interval_.gpu.samples, part.cpu.encode(cpu), part.cpu.samples,
            Count(lastNs_ - runNs_), total_.samples, number(run.submits, run.submits > 0, allSubmit),
            total_.gpu.encode(allGpu), total_.gpu.samples, cpuRun_.encode(allCpu), cpuRun_.samples, total_.shown,
            part.appGpu.encode(appGpu), part.appGpu.samples, appGpuRun_.encode(allAppGpu), appGpuRun_.samples,
            number(part.timeouts, part.haveTimeouts, timeout), number(part.timeoutPresents, part.haveTimeouts, timed),
            number(run.timeouts, run.haveTimeouts, allTimeout), number(run.timeoutPresents, run.haveTimeouts, allTimed));
        if (rebase) {
            run_ = last_;
            runNs_ = lastNs_;
            runSeconds_ = seconds_;
            total_ = {};
            cpuRun_ = {};
            appGpuRun_ = {};
        }
        return length_ > 0 && length_ < static_cast<int>(sizeof(report_));
    }

public:
    const char *data() const { return report_; }
    int size() const { return length_; }

    Outcome discard() {
        *this = {};
        return Outcome::Discard;
    }

    Outcome observe(uint32_t owner, const Timing *rows, unsigned n, const Counters &c, uint64_t ns,
                    bool advanced = true) {
        if (!owner || !rows || n < 2 || n > BatchSize || !ns ||
            (c.m_nPid && c.m_nPid != owner)) return discard();
        const auto &completed = rows[n - 2];
        if (!(completed.m_flSystemTimeInSeconds > 0) ||
            !std::isfinite(completed.m_flSystemTimeInSeconds)) return discard();
        if (!owner_) {
            if (!advanced) return Outcome::Waiting;
            owner_ = owner;
            index_ = completed.m_nFrameIndex;
            runSeconds_ = seconds_ = completed.m_flSystemTimeInSeconds;
            lastNs_ = periodNs_ = runNs_ = ns;
            last_ = period_ = run_ = c;
            return Outcome::Waiting;
        }
        if (owner != owner_ || ns <= lastNs_ || ns - lastNs_ >= MaxAgeNs || !continuous(last_, c))
            return discard();
        if (!std::isfinite(c.m_flSumApplicationGPUTimeMS) ||
            c.m_flSumApplicationGPUTimeMS < last_.m_flSumApplicationGPUTimeMS) gpuInterrupted_ = true;
        if (!advanced) return Outcome::Waiting;
        const double frameSeconds = completed.m_flSystemTimeInSeconds;
        const auto drift = [&](double start, uint64_t since) {
            return std::fabs(std::round((frameSeconds - start) * 1e9) - static_cast<double>(ns - since));
        };
        if (drift(seconds_, lastNs_) >= MaxAgeNs || drift(runSeconds_, runNs_) >= MaxAgeNs)
            return discard();

        // Only freshly completed, consecutive indices belong to this observation interval.
        const uint32_t gained = completed.m_nFrameIndex - index_;
        if (!gained || gained > n - 1) return discard();
        for (unsigned i = n - 1 - gained; i + 1 < n; ++i) {
            const auto &frame = rows[i];
            const double stamp = frame.m_flSystemTimeInSeconds;
            if (frame.m_nFrameIndex != index_ + 1 || !std::isfinite(stamp) || stamp <= seconds_)
                return discard();
            index_ = frame.m_nFrameIndex;
            seconds_ = stamp;
            interval_.add(frame);
            total_.add(frame);
        }
        last_ = c;
        lastNs_ = ns;
        if (ns - periodNs_ < ReportNs) return Outcome::Waiting;
        if (!format()) return discard();
        interval_ = {};
        period_ = c;
        periodNs_ = ns;
        return Outcome::Report;
    }
};

}
