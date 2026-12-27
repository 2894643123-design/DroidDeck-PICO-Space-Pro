package io.github.droiddeckspace.wireless;

final class SwitchPolicy {
    enum Status { UNSUPPORTED, PERMISSION, UNREADABLE, DEVELOPER, WIFI, READY, ON }

    static Status status(boolean device, boolean permission, int developer, boolean wifi, int enabled) {
        if (!device) return Status.UNSUPPORTED;
        if (!permission) return Status.PERMISSION;
        if (enabled == 1) return Status.ON;
        if (developer == -1 || enabled != 0) return Status.UNREADABLE;
        if (developer != 1) return Status.DEVELOPER;
        if (!wifi) return Status.WIFI;
        return Status.READY;
    }

    static boolean canWrite(Status before, Status now, boolean enable) {
        return before == now && (enable ? now == Status.READY : now == Status.ON);
    }

    static boolean confirmed(int expected, int readback) {
        return (expected == 0 || expected == 1) && readback == expected;
    }

    private SwitchPolicy() {}
}
