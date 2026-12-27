#include "pico_vrs.h"
#include <cassert>
#include <limits>
#include <cstdio>
using namespace ddp::vrs;
int main() {
    const char receipt[] = "{\"valid\":true,\"frames\":2,\"monotonicNs\":1000000000}\n";
    assert(sceneActive(receipt, 1000000000));
    uint64_t stamp = 0;
    assert(sceneActive(receipt, 1499999999, &stamp));
    assert(stamp == 1000000000);
    assert(sceneFresh(stamp, 1499999999));
    assert(!sceneFresh(stamp, 1500000000));
    assert(!sceneActive(receipt, 1500000000, &stamp));
    assert(!stamp);
    assert(!sceneFresh(0, 1));
    assert(!sceneActive(receipt, 1500000001));
    assert(!sceneActive(receipt, 999999999));
    assert(!sceneActive("", 1));
    assert(!sceneActive(R"({"valid":false,"frames":1,"monotonicNs":4})",4));
    assert(!sceneActive(R"({"valid":true,"frames":1,"monotonicNs":4}junk)",4));
    assert(!sceneActive(R"({"valid":true,"frames":0,"monotonicNs":4})",4));
    assert(!sceneActive(R"({"valid":true,"frames":1,"monotonicNs":0})",4));
    assert(!sceneActive(R"({"valid":true,"frames":1,"monotonicNs":18446744073709551616})",4));
    assert(!sceneActive(R"({"valid":true,"frames":-1,"monotonicNs":4})",4));
    assert(!Region::fromUv(1048, 1170, 0, 0, 1, 1).usable());
    assert(!Region::fromUv(1048, 1170, NAN, .1f, .4f, .4f).usable());
    assert(!Region::fromUv(1048, 1170, .7f, .1f, .4f, .4f).usable());
    for (int w : {1279, 1280, 1920, 3201}) for (int i = 0; i <= 100; ++i) {
        const auto pos = .5f*i/100;
        const auto box = Region::fromUv(w, 1117, pos, pos, .5f, .5f);
        assert(box.usable() && box.x%2 == 0 && box.y%2 == 0 && box.x >= 0 && box.y >= 0);
        assert(box.x + box.width <= w && box.y + box.height <= 1117);
        assert(box.width >= w/2 && box.height >= 558);
    }
    Tile fine{}, coarse{}, mixed{};
    for (int y=0; y<side; ++y) for (int x=0; x<side; ++x) {
        int p=(y*side+x)*4;
        bool center = (x >= 8 && y >= 8 && x < 24 && y < 24);
        for (int ch=0;ch<2;++ch) {
            int value = ch==0 ? x : y;
            fine[p+ch]=uint8_t(value*8);
            coarse[p+ch]=uint8_t((value/2)*16+4);
            mixed[p+ch]=center ? fine[p+ch] : coarse[p+ch];
        }
    }
    assert(compare(fine,coarse,mixed,fine).verified());
    assert(!compare(fine,fine,fine,fine).verified());
    assert(!compare(fine,coarse,coarse,fine).verified());
    assert(!compare(fine,coarse,mixed,coarse).verified());
    assert(!compare(fine,coarse,fine,fine).verified());
    assert(!compare({}, {}, {}, {}).verified());
    std::puts("PASS: VRC scene freshness, stereo bounds and coarse, mixed and restored sampling");
}
