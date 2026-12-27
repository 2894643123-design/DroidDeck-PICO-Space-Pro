#pragma once
#include <array>
#include <cstdint>

namespace ddp {

enum class FenceState { Pending, Complete, Failed };

// The producer holds a slot until the matching frame ID is returned, even after a newer frame arrives.
template<typename Gpu, unsigned Slots>
class FrameFences {
    struct Record {
        typename Gpu::Sync fence{};
        uint64_t id{};
        int64_t submittedNs{};
    };
    std::array<Record, Slots> records_{};
    unsigned pending_{};
    bool fallback_{};

    void clear(Record &record) {
        if (record.fence) Gpu::destroy(record.fence);
        record = {};
        --pending_;
    }

    template<typename Send>
    bool release(Record &record, Send send) {
        const auto id = record.id;
        clear(record);
        return send(id);
    }

    template<typename Send>
    bool drain(Send send) {
        if (!Gpu::finish()) return false;
        for (auto &record : records_)
            if (record.id && !release(record, send)) return false;
        return true;
    }

public:
    bool free(unsigned slot) const { return slot < Slots && records_[slot].id == 0; }
    unsigned pending() const { return pending_; }
    bool fallback() const { return fallback_; }

    template<typename Send>
    bool submit(unsigned slot, uint64_t id, int64_t now, bool async, Send send) {
        if (!free(slot) || !id) return false;
        if (!async || fallback_) return drain(send) && send(id);
        Record &record = records_[slot];
        record = {Gpu::insert(), id, now};
        ++pending_;
        if (record.fence && Gpu::flush()) return true;
        fallback_ = true;
        return false;
    }

    template<typename Send>
    bool poll(int64_t now, Send send) {
        if (!pending_) return true;
        for (auto &record : records_) {
            if (!record.id) continue;
            if (!record.fence) return false;
            switch (Gpu::test(record.fence)) {
            case FenceState::Complete:
                if (!release(record, send)) return false;
                break;
            case FenceState::Pending:
                if (now - record.submittedNs >= 250000000LL) {
                    fallback_ = true;
                    return drain(send);
                }
                break;
            case FenceState::Failed:
                fallback_ = true;
                return false;
            }
        }
        return true;
    }

    void cancel() {
        if (!pending_) return;
        Gpu::finish();
        for (auto &record : records_) if (record.id) clear(record);
    }
};

} // namespace ddp
