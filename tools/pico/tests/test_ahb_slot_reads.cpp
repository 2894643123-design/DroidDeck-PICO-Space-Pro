#include "pico_ahb/slot_reads.h"
#include <cassert>
#include <cstdio>

using namespace ddp::bridge;
struct Mock {
    using Sync = unsigned;
    enum Failure { None, Create, CreateError, Flush, Wait, WaitAgain, Delete, Finish };
    inline static bool live[512]{}, owner = true;
    inline static unsigned issued{}, completed{}, handles{}, calls{}, pending{}, closes{};
    inline static unsigned boundary[512]{}, lastRead[3]{};
    inline static uint64_t ns{};
    static inline Failure failure = None;
    static uint64_t now() { return ns; }
    static void command() { assert(owner); ++calls; }
    static void draw(unsigned slot, unsigned passes = 1) {
        command();
        issued += passes;
        lastRead[slot] = issued;
    }
    static bool insert(Sync &fence) {
        command();
        if (failure == Create) return false;
        ns += 5;
        fence = ++handles;
        assert(handles < 512);
        live[fence] = true;
        boundary[fence] = issued;
        return failure != CreateError;
    }
    static bool flush() { command(); ns += 2; return failure != Flush; }
    static bool finish() {
        command();
        ns += 60000;
        if (failure == Finish) return false;
        completed = issued;
        return true;
    }
    static bool destroy(Sync fence) {
        command();
        assert(fence && live[fence]);
        live[fence] = false;
        ++closes;
        return failure != Delete;
    }
    static ReadResult wait(Sync fence, uint64_t budget) {
        command();
        assert(fence && live[fence]);
        assert(budget == 0 || budget == 500000);
        ns += budget ? budget : 20;
        if (failure == Wait || (failure == WaitAgain && budget)) return ReadResult::Error;
        if (pending) { --pending; return ReadResult::Timeout; }
        if (completed < boundary[fence]) completed = boundary[fence];
        return ReadResult::Signaled;
    }
    static void reset() {
        assert(handles == closes);
        for (bool open : live) assert(!open);
        issued = completed = handles = calls = pending = closes = 0;
        for (auto &n : lastRead) n = 0;
        ns = 0;
        owner = true;
        failure = None;
    }
    static void contextDestroyed() {
        assert(!owner);
        for (unsigned i = 1; i <= handles; ++i) if (live[i]) { live[i] = false; ++closes; }
    }
};
using Reads = SlotReads<Mock, 3>;
static void stereo(Reads &f, unsigned s, bool focus = false) {
    assert(f.begin(s, true));
    for (unsigned eye = 0; eye < 2; ++eye) {
        if (focus) Mock::draw(s);
        Mock::draw(s, 2);
    }
    assert(f.end(s, true));
}
static void overwrite(Reads &f, unsigned slot) {
    assert(f.beforeWrite(slot, true, true));
    assert(Mock::completed >= Mock::lastRead[slot]);
}
int main() {
    for (int mode : {0, 1, 17}) {
        Mock::reset();
        Reads f(mode);
        assert(!f.fenced() && f.profiling() == (mode == 1));
        assert(f.beforeWrite(0, false, true) && !Mock::calls);
        stereo(f, 0);
        overwrite(f, 0);
        assert(Mock::handles == 0);
        const auto s = f.take();
        assert(s.finishes == (mode == 1 ? 1U : 0U) && s.waits == 0 && s.signals == 0);
        assert(f.clear(true));
    }
    Mock::reset();
    {
        Reads f(2);
        stereo(f, 0, true);
        stereo(f, 1);
        stereo(f, 2);
        assert(Mock::issued == 14);
        overwrite(f, 0);
        assert(Mock::completed == 6);
        stereo(f, 1, true);
        const auto latest = Mock::issued;
        stereo(f, 0);
        Mock::pending = 1;
        overwrite(f, 1);
        assert(Mock::completed == latest && Mock::completed < Mock::issued);
        Mock::pending = 2;
        overwrite(f, 2);
        assert(Mock::completed == Mock::issued && f.fenced());
        const auto s = f.take();
        assert(s.signals == 5 && s.renewed == 1 && s.reuses == 3 && s.waits == 3);
        assert(s.delayed == 2 && s.timeouts == 1 && s.errors == 0 && s.finishes == 1);
        assert(s.waitNs == 1000060 && s.peakWaitNs == 500020);
        assert(s.signalNs == 35 && s.finishNs == 60000);
        assert(f.take().reuses == 0);
        overwrite(f, 1);
        assert(f.take().misses == 1);
        assert(f.clear(true) && f.clear(true));
        assert(f.beforeWrite(1, false, true));
        stereo(f, 1);
        overwrite(f, 1);
        assert(f.clear(true));
    }
    for (auto fail : {Mock::Create, Mock::CreateError, Mock::Flush, Mock::Wait, Mock::WaitAgain, Mock::Delete}) {
        Mock::reset();
        Reads f(2);
        stereo(f, 0);
        Mock::failure = fail;
        if (fail == Mock::Create || fail == Mock::CreateError || fail == Mock::Flush) stereo(f, 1);
        else {
            if (fail == Mock::WaitAgain) Mock::pending = 1;
            overwrite(f, 0);
        }
        assert(f.failed() && !f.fenced() && Mock::completed == Mock::issued);
        Mock::failure = Mock::None;
        stereo(f, 2);
        overwrite(f, 2);
        auto s = f.take();
        assert(s.errors == 1 && s.finishes == 2 && f.clear(true));
    }
    Mock::reset();
    {
        Reads f(2);
        stereo(f, 0);
        assert(f.begin(0, true));
        Mock::draw(0);
        assert(!f.beforeWrite(0, true, true));
        assert(Mock::completed == Mock::issued);
        assert(f.failed() && f.clear(true));
    }
    Mock::reset();
    {
        Reads f(2);
        stereo(f, 1);
        Mock::pending = 2;
        Mock::failure = Mock::Finish;
        assert(!f.beforeWrite(1, true, true));
        assert(Mock::completed == 0 && f.clear(true));
    }
    Mock::reset();
    {
        Reads f(2);
        stereo(f, 0);
        Mock::owner = false;
        assert(!f.beforeWrite(0, true, false) && !f.begin(0, false) && !f.end(0, false));
        assert(!f.clear(false) && f.failed());
        Mock::contextDestroyed();
    }
    Mock::reset();
    {
        Reads f(2);
        assert(!f.beforeWrite(3, true, true) && !f.begin(3, true) && !f.end(3, true));
        bool used[3]{};
        unsigned seed = 0x71ba3u;
        for (unsigned i = 0; i < 200; ++i) {
            seed = seed * 1664525u + 1013904223u;
            const unsigned slot = seed % 3;
            if (used[slot]) overwrite(f, slot);
            else assert(f.beforeWrite(slot, false, true));
            used[slot] = true;
            if (seed & 4) stereo(f, slot, seed & 32);
            if (seed & 8) stereo(f, slot, seed & 16);
            if (seed & 64) Mock::pending = (seed >> 8) % 3;
            if (i % 72 == 71) f.take();
            if (i % 41 == 40) {
                assert(f.clear(true));
                assert(Mock::finish());
                for (auto &flag : used) flag = false;
            }
        }
        assert(!f.failed() && f.clear(true));
    }
    Mock::reset();
    std::puts("PASS: stereo, replay, stale reads, per-slot isolation, bounded waits, errors, owner loss, teardown and 200 mixed reuses");
}
