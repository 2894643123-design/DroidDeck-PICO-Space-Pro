package io.github.droiddeckspace.wireless;

import static io.github.droiddeckspace.wireless.SwitchPolicy.*;
import static io.github.droiddeckspace.wireless.SwitchPolicy.Status.*;

public final class SwitchPolicyTest {
    public static void main(String[] args) {
        assert status(false, true, 1, true, 1) == UNSUPPORTED;
        assert status(true, false, 1, true, 1) == PERMISSION;
        assert status(true, true, 0, true, 0) == DEVELOPER;
        assert status(true, true, 1, false, 0) == WIFI;
        assert status(true, true, 1, true, 0) == READY;
        assert status(true, true, -1, true, 0) == UNREADABLE;
        assert status(true, true, 1, true, -1) == UNREADABLE;
        assert status(true, true, 0, false, 1) == ON;
        for (Status first : Status.values()) for (Status second : Status.values()) {
            assert canWrite(first, second, true) == (first == READY && second == READY);
            assert canWrite(first, second, false) == (first == ON && second == ON);
        }
        for (int a = -1; a <= 2; ++a) for (int b = -1; b <= 2; ++b) {
            assert confirmed(a, b) == (a == b && (b == 0 || b == 1));
        }
        System.out.println("Switch policy passed");
    }
}
