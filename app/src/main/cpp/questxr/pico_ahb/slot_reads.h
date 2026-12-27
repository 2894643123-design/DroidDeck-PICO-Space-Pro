#pragma once
#include <array>
#include <cstdint>

namespace ddp::bridge {

enum class ReadResult { Signaled, Timeout, Error };

struct ReadStats {
    uint64_t reuses{}, waits{}, delayed{}, timeouts{}, misses{}, errors{};
    uint64_t signals{}, renewed{}, finishes{};
    uint64_t waitNs{}, peakWaitNs{}, finishNs{}, signalNs{};
};

// One owner GL context reads the RGBA targets. Guest ACKs protect a different set of buffers.
template<class Gpu, unsigned Size>
class SlotReads {
    struct Read { typename Gpu::Sync fence{}; bool open{}; };
    std::array<Read, Size> records_{};
    ReadStats stats_{};
    bool profile_{}, enabled_{}, failed_{};

    bool retire(Read &read) {
        const auto old = read.fence;
        read = {};
        return !old || Gpu::destroy(old);
    }

    bool finish() {
        if (!profile_) return Gpu::finish();
        const auto begin = Gpu::now();
        const bool ok = Gpu::finish();
        stats_.finishNs += Gpu::now() - begin;
        ++stats_.finishes;
        return ok;
    }

    bool fallback() {
        failed_ = true;
        ++stats_.errors;
        const bool ok = finish();
        return clear(true) && ok;
    }

public:
    explicit SlotReads(int mode = 0) : profile_(mode == 1 || mode == 2), enabled_(mode == 2) {}
    SlotReads(const SlotReads &) = delete;
    SlotReads &operator=(const SlotReads &) = delete;
    bool profiling() const { return profile_; }
    bool fenced() const { return enabled_ && !failed_; }
    bool failed() const { return failed_; }
    ReadStats take() {
        const auto out = stats_;
        stats_ = {};
        return out;
    }

    bool begin(unsigned slot, bool current) {
        if (!current || slot >= Size) return false;
        if (!fenced()) return true;
        if (records_[slot].open) return fallback();
        records_[slot].open = true;
        return true;
    }

    // Called after both eyes even when they reused a previous source frame.
    bool end(unsigned slot, bool current) {
        if (!current || slot >= Size) return false;
        if (!fenced()) return true;
        auto &record = records_[slot];
        if (!record.open) return fallback();
        const auto start = Gpu::now();
        if (record.fence) ++stats_.renewed;
        if (!retire(record)) return fallback();
        const bool ok = Gpu::insert(record.fence) && record.fence && Gpu::flush();
        stats_.signalNs += Gpu::now() - start;
        if (!ok) return fallback();
        ++stats_.signals;
        return true;
    }

    bool beforeWrite(unsigned slot, bool used, bool current) {
        if (!current || slot >= Size) return false;
        auto &record = records_[slot];
        if (!used && !record.fence && !record.open) return true;
        if (profile_) ++stats_.reuses;
        if (!fenced()) return finish();
        if (record.open) {
            fallback();
            return false;
        }
        if (!record.fence) {
            ++stats_.misses;
            return finish();
        }
        ++stats_.waits;
        const auto start = Gpu::now();
        auto state = Gpu::wait(record.fence, 0);
        if (state == ReadResult::Timeout) {
            ++stats_.delayed;
            state = Gpu::wait(record.fence, 500000);
        }
        const auto elapsed = Gpu::now() - start;
        stats_.waitNs += elapsed;
        if (stats_.peakWaitNs < elapsed) stats_.peakWaitNs = elapsed;
        if (!retire(record) || state == ReadResult::Error) return fallback();
        if (state == ReadResult::Signaled) return true;
        ++stats_.timeouts;
        return finish();
    }

    // A lost owner must never issue commands to another context. Destruction of the owner reclaims its names.
    bool clear(bool current) {
        bool ok = current;
        for (auto &record : records_) {
            if (!current) record = {};
            else if (!retire(record)) ok = false;
        }
        if (!ok) failed_ = true;
        return ok;
    }
};
}
