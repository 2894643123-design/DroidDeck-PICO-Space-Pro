#include "pico_frame_fences.h"
#include <cstdio>
#include <cstdlib>

namespace {

int checks;
#define CHECK(condition) do { ++checks; if (!(condition)) { \
    std::fprintf(stderr, "line %d failed: %s\n", __LINE__, #condition); std::abort(); \
} } while (0)

struct FakeGpu {
    using Sync = unsigned;
    static inline std::array<bool, 4> live{}, signaled{};
    static inline unsigned inserts{}, finishes{}, flushes{}, retired{}, failures{};
    static inline bool failInsert{}, failFlush{}, failPoll{}, failFinish{};

    static void reset() {
        for (bool value : live) CHECK(!value);
        signaled = {};
        inserts = finishes = flushes = retired = failures = 0;
        failInsert = failFlush = failPoll = failFinish = false;
    }
    static Sync insert() {
        if (failInsert) return 0;
        for (unsigned i = 1; i <= 3; ++i) {
            if (live[i]) continue;
            live[i] = true;
            signaled[i] = false;
            ++inserts;
            return i;
        }
        CHECK(false);
        return 0;
    }
    static bool flush() { ++flushes; return !failFlush; }
    static bool finish() {
        ++finishes;
        if (failFinish) { ++failures; return false; }
        for (unsigned i = 1; i <= 3; ++i) if (live[i]) signaled[i] = true;
        return true;
    }
    static void destroy(Sync s) {
        CHECK(s && s < live.size() && live[s]);
        CHECK(signaled[s] || failures);
        live[s] = false;
        ++retired;
    }
    static ddp::FenceState test(Sync s) {
        CHECK(s && s < live.size() && live[s]);
        if (failPoll) return ddp::FenceState::Failed;
        return signaled[s] ? ddp::FenceState::Complete : ddp::FenceState::Pending;
    }
};

using Queue = ddp::FrameFences<FakeGpu, 3>;
struct Receiver {
    Queue queue;
    std::array<uint64_t, 8> ack{};
    unsigned count{};
    bool failSend{};

    Receiver() { FakeGpu::reset(); }
    bool send(uint64_t id) {
        if (failSend) return false;
        CHECK(count < ack.size());
        ack[count++] = id;
        return true;
    }
    bool put(unsigned slot, uint64_t id, int64_t now = 0, bool async = true) {
        return queue.submit(slot, id, now, async, [this](uint64_t n) { return send(n); });
    }
    bool poll(int64_t now = 0) {
        return queue.poll(now, [this](uint64_t n) { return send(n); });
    }
    ~Receiver() {
        queue.cancel();
        CHECK(!queue.pending());
        CHECK(FakeGpu::inserts == FakeGpu::retired);
    }
};

void ordinary() {
    Receiver r;
    CHECK(r.poll() && !r.count);
    CHECK(!r.put(3, 2) && !r.put(0, 0));
    CHECK(r.put(2, 10));
    CHECK(r.put(1, 11));
    CHECK(!r.put(2, 12));
    CHECK(!r.queue.free(2) && r.queue.free(0));
    CHECK(r.queue.pending() == 2 && !r.queue.fallback());
    CHECK(!r.count && FakeGpu::flushes == 2 && !FakeGpu::finishes);
    for (int i = 1; i <= 5; ++i) CHECK(r.poll(i) && !r.count);
    FakeGpu::signaled[2] = true;
    CHECK(r.poll(20) && r.count == 1 && r.ack[0] == 11);
    CHECK(r.queue.free(1) && !r.queue.free(2));
    CHECK(r.put(0, 12, 22) && r.put(1, 13, 23));
    CHECK(r.queue.pending() == 3 && !r.put(1, 14));
    FakeGpu::signaled[1] = true;
    CHECK(r.poll(28) && r.ack[1] == 10 && r.count == 2);
    FakeGpu::signaled[2] = FakeGpu::signaled[3] = true;
    CHECK(r.poll(32) && r.count == 4 && r.ack[2] == 12 && r.ack[3] == 13);
    CHECK(r.poll(34) && r.count == 4 && !r.queue.pending() && !FakeGpu::finishes);
}

void switchScene() {
    Receiver r;
    CHECK(r.put(1, 71, 0, false) && r.count == 1 && r.ack[0] == 71);
    CHECK(FakeGpu::finishes == 1 && !FakeGpu::inserts);
    CHECK(r.put(0, 72, 1) && r.count == 1);
    CHECK(r.put(2, 73, 2, false) && r.count == 3 && r.ack[1] == 72 && r.ack[2] == 73);
    CHECK(FakeGpu::finishes == 2 && !r.queue.pending());
    CHECK(r.put(1, 74, 3) && r.count == 3);
    r.queue.cancel();
    CHECK(FakeGpu::finishes == 3 && !r.queue.pending() && r.count == 3);
    r.queue.cancel();
    CHECK(r.put(1, 1, 4));
    CHECK(r.poll(5) && r.count == 3);
    FakeGpu::signaled[1] = true;
    CHECK(r.poll(6) && r.count == 4 && r.ack[3] == 1);
}

void stalled() {
    Receiver r;
    CHECK(r.put(0, 10, 123));
    CHECK(r.put(2, 11, 456));
    CHECK(r.poll(250000122) && !r.count && !FakeGpu::finishes && !r.queue.fallback());
    CHECK(r.poll(250000123) && r.count == 2 && FakeGpu::finishes == 1 && r.queue.fallback());
    CHECK(r.ack[0] == 10 && r.ack[1] == 11 && !r.queue.pending());
    CHECK(r.put(2, 12, 250000150) && r.count == 3 && r.ack[2] == 12 && FakeGpu::finishes == 2);
    CHECK(FakeGpu::inserts == 2);
}

void errors() {
    {
        Receiver r;
        FakeGpu::failInsert = true;
        CHECK(!r.put(0, 1) && !r.count && r.queue.fallback());
        r.queue.cancel();
        CHECK(!r.count && FakeGpu::finishes == 1);
        CHECK(r.put(0, 1) && r.ack[0] == 1 && FakeGpu::finishes == 2);
    }
    {
        Receiver r;
        FakeGpu::failFlush = true;
        CHECK(!r.put(0, 1) && !r.count && r.queue.fallback());
    }
    {
        Receiver r;
        CHECK(r.put(2, 1));
        FakeGpu::failPoll = true;
        CHECK(!r.poll(2) && !r.count && r.queue.fallback());
        r.queue.cancel();
        CHECK(!r.count);
    }
    {
        Receiver r;
        CHECK(r.put(2, 1));
        FakeGpu::failFinish = true;
        CHECK(!r.poll(250000000) && !r.count);
        r.queue.cancel();
        CHECK(!r.count && !r.put(0, 2, 2, false) && !r.count);
    }
    {
        Receiver r;
        CHECK(r.put(0, 1) && r.put(2, 2));
        FakeGpu::signaled[1] = true;
        r.failSend = true;
        CHECK(!r.poll(2) && !r.count && r.queue.pending() == 1);
        r.queue.cancel();
        CHECK(!r.count && FakeGpu::finishes == 1 && FakeGpu::retired == 2);
    }
}

void twoOutstanding() {
    FakeGpu::reset();
    Queue queue;
    int64_t now = 0;
    unsigned sent = 0, replies = 0;
    std::array<uint64_t, 3> pending{};
    std::array<unsigned, 3> handles{};
    std::array<int64_t, 3> readyAt{};
    auto ack = [&](uint64_t id) {
        for (unsigned n = 0; n < 3; ++n) {
            if (pending[n] != id) continue;
            CHECK(now >= readyAt[n] && FakeGpu::signaled[handles[n]]);
            CHECK(!FakeGpu::live[handles[n]]);
            pending[n] = 0;
            ++replies;
            return true;
        }
        CHECK(false);
        return false;
    };
    for (unsigned tick = 0; tick < 5000; ++tick) {
        now += 11111111;
        for (unsigned i = 0; i < 3; ++i)
            if (pending[i] && now >= readyAt[i]) FakeGpu::signaled[handles[i]] = true;
        CHECK(queue.poll(now, ack));
        for (unsigned i = 0; i < 3; ++i) CHECK(queue.free(i) == !pending[i]);
        if (sent < 3000 && sent - replies < 2) {
            unsigned slot = sent % 3;
            while (pending[slot]) slot = (slot + 1) % 3;
            const auto before = FakeGpu::live;
            pending[slot] = ++sent;
            readyAt[slot] = now + 1000000 + (sent * 47999LL) % 27777777;
            CHECK(queue.submit(slot, sent, now, true, ack));
            for (unsigned s = 1; s < before.size(); ++s)
                if (!before[s] && FakeGpu::live[s]) handles[slot] = s;
        }
        CHECK(sent - replies == queue.pending() && queue.pending() <= 2);
    }
    CHECK(replies == sent && sent == 3000 && !FakeGpu::finishes);
    CHECK(!queue.pending() && !queue.fallback() && FakeGpu::retired == sent);
}

} // namespace

int main() {
    ordinary();
    switchScene();
    stalled();
    errors();
    twoOutstanding();
    std::printf("PASS %d assertions across 3000 simulated copies and edge cases\n", checks);
}
