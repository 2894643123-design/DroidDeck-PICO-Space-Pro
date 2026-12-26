#pragma once

namespace ddp {
constexpr int safePeripheralDivisor(int divisor) {
    return divisor >= 2 && divisor <= 4 ? divisor : 2;
}

constexpr int peripheralExtent(int full, int divisor) {
    const int extent = full / safePeripheralDivisor(divisor);
    return extent > 0 ? extent : 1;
}
}
