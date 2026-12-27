#include "vrc_scene_signal.h"

#include <cstdlib>

using namespace ddp::vrc;

static int checks = 0;
#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "Failed at line %d\n", __LINE__); std::exit(1); } ++checks; } while (0)

static void identity() {
    constexpr const char *target = "steam.app.438100";
    CHECK(matches(20, 20, 20, target, true, false));
    CHECK(!matches(0, 0, 0, target, true, false));
    CHECK(!matches(20, 10, 20, target, true, false));
    CHECK(!matches(20, 20, 10, target, true, false));
    CHECK(!matches(20, 20, 20, target, true, true));
    CHECK(!matches(20, 20, 20, target, false, false));
    CHECK(!matches(20, 20, 20, nullptr, true, false));
    CHECK(!matches(20, 20, 20, "steam.app.4381001", true, false));
    CHECK(!matches(20, 20, 20, "steam.app.250820", true, false));
}

static void history() {
    Window window;
    Frame rows[10];
    for (unsigned i = 0; i < 10; i++) rows[i] = {8 + i, i + 0.25, true};
    rows[5].presented = false;
    CHECK(!window.sample(11, 11, rows, 3, 5, 9).frames);
    CHECK(!window.sample(11, 11, rows, 4, 12, 14).frames);
    auto sample = window.sample(11, 11, rows, 6, 20, 21);
    CHECK(sample.frames == 2 && sample.monotonicNs == 21);
    CHECK(window.sample(11, 11, rows + 2, 7, 25, 26).frames == 4);
    auto held = window.sample(11, 11, rows + 2, 7, 30, 32);
    CHECK(held.frames == 4 && !held.advanced && held.monotonicNs == 26);
    CHECK(window.sample(11, 11, rows + 2, 8, 40, 43).frames == 5);
    CHECK(!window.sample(11, 12, rows, 5, 45, 46).frames);
    CHECK(!window.sample(12, 12, rows, 8, 48, 49).frames);
    CHECK(window.sample(12, 12, rows, 10, 57, 60).frames == 1);
    CHECK(!window.sample(13, 13, rows, 4, 65, 68).frames);
    CHECK(window.sample(13, 13, rows, 6, 72, 73).frames == 1);
    CHECK(!window.sample(0, 0, rows, 7, 75, 77).frames);
    CHECK(!window.sample(13, 13, rows, 8, 80, 83).frames);
    CHECK(!window.sample(13, 13, rows, 10, 83 + MaxAgeNs, 89 + MaxAgeNs).frames);
    CHECK(!window.sample(13, 13, rows, 10, 105, 111).frames);
    CHECK(!window.sample(13, 13, rows, 4, 120, 123).frames);
    CHECK(!window.sample(13, 13, rows, 9, 125, 125 + MaxAgeNs / 2).frames);
    CHECK(!window.sample(13, 13, rows, 4, 0, 1).frames);
    CHECK(!window.sample(13, 13, rows, 9, 5, 2).frames);
    CHECK(!window.sample(13, 13, nullptr, BatchSize, 5, 8).frames);
    CHECK(!window.sample(13, 13, rows, BatchSize + 1, 5, 8).frames);
    CHECK(!window.sample(13, 13, rows, 1, 5, 8).frames);
    CHECK(!window.sample(13, 13, rows, 2, 10, 12).frames);
    rows[3].time = INFINITY;
    CHECK(!window.sample(13, 13, rows, 5, 13, 14).frames);
    rows[3].time = NAN;
    CHECK(!window.sample(13, 13, rows, 5, 15, 16).frames);
    rows[3].time = rows[2].time;
    CHECK(!window.sample(13, 13, rows, 5, 18, 20).frames);
    rows[3].time = 3.25;
    rows[3].index = rows[1].index;
    CHECK(!window.sample(13, 13, rows, 5, 21, 22).frames);
}

static void wrap() {
    Window window;
    Frame rows[] = {
        {0xfffffffe, 3.05, true}, {0xffffffff, 3.11, true},
        {0, 3.17, true}, {4, 3.26, true}, {6, 3.30, false},
    };
    CHECK(!window.sample(3, 3, rows, 2, 1, 2).frames);
    CHECK(window.sample(3, 3, rows, 5, 5, 7).frames == 2);
    CHECK(!window.reset(8).frames);
    CHECK(!window.sample(3, 3, rows, 5, 10, 11).frames);
}

static void expiry() {
    Window w;
    Frame f[] = {{1, 1, true}, {2, 2, true}, {3, 3, true}, {4, 4, true},
                 {5, 5, false}, {6, 6, true}, {7, 7, true}};
    CHECK(!w.sample(1, 1, f, 2, 5, 10).frames);
    auto active = w.sample(1, 1, f, 5, 50, 100);
    CHECK(active.advanced && active.frames == 2);
    auto held = w.sample(1, 1, f, 5, 150, 200);
    CHECK(!held.advanced && held.frames == 2 && held.monotonicNs == active.monotonicNs);
    auto skipped = w.sample(1, 1, f, 6, MaxAgeNs + 98, MaxAgeNs + 99);
    CHECK(!skipped.advanced && skipped.frames == 2 && skipped.monotonicNs == 100);
    auto aged = w.sample(1, 1, f, 6, MaxAgeNs + 100, MaxAgeNs + 100);
    CHECK(!aged.advanced && !aged.frames);
    auto fresh = w.sample(1, 1, f, 7, MaxAgeNs + 110, MaxAgeNs + 111);
    CHECK(fresh.advanced && fresh.frames == 1 && fresh.monotonicNs == MaxAgeNs + 111);
    CHECK(!w.sample(1, 2, f, 7, MaxAgeNs + 115, MaxAgeNs + 116).frames);
    CHECK(!w.sample(1, 1, f, 7, MaxAgeNs + 120, MaxAgeNs + 125).frames);
}

static void wire() {
    char buffer[MaxBytes];
    Signal s{3, 125000001};
    CHECK(s.encode(buffer) == static_cast<int>(std::strlen("{\"valid\":true,\"frames\":3,\"monotonicNs\":125000001}\n")));
    CHECK(std::strcmp(buffer, "{\"valid\":true,\"frames\":3,\"monotonicNs\":125000001}\n") == 0);
    s = {0, 33};
    CHECK(s.encode(buffer) > 0);
    CHECK(std::strcmp(buffer, "{\"valid\":false,\"frames\":0,\"monotonicNs\":33}\n") == 0);
    s = {UINT64_MAX, UINT64_MAX};
    CHECK(s.encode(buffer) > 0 && std::strlen(buffer) < MaxBytes);
}

int main() {
    expiry();
    identity();
    history();
    wrap();
    wire();
    std::printf("PASS checks=%d\n", checks);
}
