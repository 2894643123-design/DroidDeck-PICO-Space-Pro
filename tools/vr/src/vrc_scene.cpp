#include "openvr.h"
#include "vrc_scene_signal.h"
#include "vrc_scene_perf.h"

#include <dlfcn.h>
#include <fcntl.h>
#include <initializer_list>
#include <signal.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

namespace {
using namespace ddp::vrc;
constexpr char Directory[] = "/run/droiddeck/droiddeck-steamvr";
constexpr char File[] = "vrc-scene.json";
constexpr char Staging[] = ".vrc-scene.tmp";
constexpr char PerfMarker[] = "/run/droiddeck/droiddeck-vrc-perf";
constexpr char PerfFile[] = "vrc-perf.json";
constexpr char PerfStaging[] = ".vrc-perf.tmp";
constexpr char Library[] = "/opt/steamvr/bin/linuxarm64/libopenvr_api.so";

volatile sig_atomic_t stopping = 0;
void interrupt(int) { stopping = 1; }

uint64_t now() {
    timespec ts{};
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    return static_cast<uint64_t>(ts.tv_sec) * 1000000000u + ts.tv_nsec;
}

struct Output {
    int dir = -1;
    int marker = -1;
    struct stat original{};
    bool locked = false;
    bool sentInvalid = false;
    bool perfEnabled = false;
    bool haveReport = false;
    struct stat perfMarker{};

    bool acquire() {
        dir = open(Directory, O_RDONLY | O_CLOEXEC | O_DIRECTORY | O_NOFOLLOW);
        if (dir < 0) return false;
        marker = openat(dir, "active", O_RDONLY | O_CLOEXEC | O_NONBLOCK | O_NOFOLLOW);
        if (marker < 0 || fstat(marker, &original) != 0 || !S_ISREG(original.st_mode)) return false;
        if (flock(dir, LOCK_EX | LOCK_NB) != 0) return false;
        locked = true;
        clear();
        return active() && writeSignal({0, now()});
    }

    bool active() const {
        struct stat current{};
        return !stopping && fstatat(dir, "active", &current, AT_SYMLINK_NOFOLLOW) == 0 &&
            original.st_ino == current.st_ino && original.st_dev == current.st_dev;
    }

    bool publish(const char *staging, const char *path, const char *buffer, int size) const {
        if (size <= 0) return false;
        const int fd = openat(dir, staging, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC | O_NOFOLLOW, 0600);
        if (fd < 0) return false;
        const bool written = write(fd, buffer, size) == size;
        if (close(fd) == 0 && written && active() && renameat(dir, staging, dir, path) == 0) return true;
        unlinkat(dir, staging, 0);
        return false;
    }

    bool writeSignal(const Signal &signal) {
        if (!signal.monotonicNs) return false;
        if (!signal.frames && sentInvalid) return true;
        char buffer[MaxBytes];
        if (!publish(Staging, File, buffer, signal.encode(buffer))) return false;
        sentInvalid = signal.frames == 0;
        return true;
    }

    void discardReport(Performance &perf) {
        perf.discard();
        if (haveReport) unlinkat(dir, PerfFile, 0);
        haveReport = false;
    }

    bool requested(Performance &perf) {
        struct stat s{};
        const bool enabled = lstat(PerfMarker, &s) == 0 && S_ISREG(s.st_mode);
        if (enabled != perfEnabled || (enabled && (s.st_dev != perfMarker.st_dev ||
            s.st_ino != perfMarker.st_ino || s.st_ctim.tv_sec != perfMarker.st_ctim.tv_sec ||
            s.st_ctim.tv_nsec != perfMarker.st_ctim.tv_nsec))) {
            discardReport(perf);
            perfMarker = s;
        }
        perfEnabled = enabled;
        return enabled;
    }

    void updateReport(Performance &perf, Outcome result) {
        if (result == Outcome::Discard) discardReport(perf);
        if (result != Outcome::Report || !requested(perf) || !perf.size()) return;
        if (publish(PerfStaging, PerfFile, perf.data(), perf.size())) haveReport = true;
        else discardReport(perf);
    }

    void clear() const {
        if (locked) {
            unlinkat(dir, File, 0);
            unlinkat(dir, Staging, 0);
            unlinkat(dir, PerfFile, 0);
            unlinkat(dir, PerfStaging, 0);
        }
    }

    ~Output() {
        clear();
        if (marker >= 0) close(marker);
        if (dir >= 0) close(dir);
    }
};

struct Runtime {
    void *library = nullptr;
    decltype(&vr::VR_ShutdownInternal) shutdown = nullptr;
    vr::IVRApplications *apps{};
    vr::IVRCompositor *compositor{};
    vr::IVROverlay *overlay{};
    vr::IVRSystem *system{};

    bool connect() {
        library = dlopen(Library, RTLD_LOCAL | RTLD_NOW);
        if (!library) return false;
        auto init = reinterpret_cast<decltype(&vr::VR_InitInternal2)>(dlsym(library, "VR_InitInternal2"));
        auto stop = reinterpret_cast<decltype(shutdown)>(dlsym(library, "VR_ShutdownInternal"));
        auto get = reinterpret_cast<decltype(&vr::VR_GetGenericInterface)>(dlsym(library, "VR_GetGenericInterface"));
        if (!init || !stop || !get) return false;
        vr::EVRInitError error = vr::VRInitError_None;
        init(&error, vr::VRApplication_Background, nullptr);
        if (error != vr::VRInitError_None) return false;
        shutdown = stop;
        system = static_cast<vr::IVRSystem *>(get(vr::IVRSystem_Version, &error));
        if (!system || error != vr::VRInitError_None) return false;
        apps = static_cast<vr::IVRApplications *>(get(vr::IVRApplications_Version, &error));
        if (!apps || error != vr::VRInitError_None) return false;
        compositor = static_cast<vr::IVRCompositor *>(get(vr::IVRCompositor_Version, &error));
        if (!compositor || error != vr::VRInitError_None) return false;
        overlay = static_cast<vr::IVROverlay *>(get(vr::IVROverlay_Version, &error));
        return overlay && error == vr::VRInitError_None;
    }

    ~Runtime() {
        if (shutdown) shutdown();
        if (library) dlclose(library);
    }

    bool steady() const {
        bool stable = true;
        vr::VREvent_t event{};
        for (unsigned count = 0; count < 32; ++count) {
            if (!system->PollNextEvent(&event, sizeof(event))) return stable;
            switch (event.eventType) {
            case vr::VREvent_Quit:
                stopping = 1;
                system->AcknowledgeQuit_Exiting();
                return false;
            case vr::VREvent_DriverRequestedQuit:
                stopping = 1;
                return false;
            case vr::VREvent_SceneApplicationChanged:
            case vr::VREvent_DashboardActivated:
            case vr::VREvent_DashboardDeactivated:
                stable = false;
                break;
            }
        }
        return false;
    }

    uint32_t target() const {
        const uint32_t pid = apps->GetCurrentSceneProcessId();
        if (!pid) return 0;
        char key[vr::k_unMaxApplicationKeyLength]{};
        auto result = apps->GetApplicationKeyByProcessId(pid, key, sizeof(key));
        key[sizeof(key) - 1] = 0;
        if (result != vr::VRApplicationError_None || std::strcmp(key, "steam.app.438100")) return 0;
        return matches(pid, compositor->GetCurrentSceneFocusProcess(), compositor->GetLastFrameRenderer(),
                       key, true, overlay->IsDashboardVisible()) ? pid : 0;
    }

    Signal read(Window &window, Performance *perf, Outcome &result) const {
        const auto start = now();
        if (!steady()) return window.reset(now());
        const auto before = target();
        if (!before) return window.reset(now());
        vr::Compositor_FrameTiming rows[BatchSize]{};
        rows[0].m_nSize = sizeof(rows[0]);
        const unsigned count = compositor->GetFrameTimings(rows, BatchSize);
        if (count < 2 || count > BatchSize) return window.reset(now());
        Frame frames[BatchSize];
        for (unsigned i = 0; i < count; ++i) {
            frames[i] = {rows[i].m_nFrameIndex, rows[i].m_flSystemTimeInSeconds,
                         rows[i].m_nNumFramePresents != 0};
        }
        Counters counters{};
        uint64_t sampleNs = 0;
        if (perf && !compositor->IsCurrentSceneFocusAppLoading()) {
            compositor->GetCumulativeStats(&counters, sizeof(counters));
            sampleNs = now();
        }
        const auto after = target();
        if (!steady()) return window.reset(now());
        const auto signal = window.sample(before, after, frames, count, start, now());
        if (perf && sampleNs && signal.frames)
            result = perf->observe(before, rows, count, counters, sampleNs);
        return signal;
    }
};

}

int main(int argc, char **) {
    if (argc != 1) return 1;
    struct sigaction action{};
    action.sa_handler = interrupt;
    sigemptyset(&action.sa_mask);
    for (int sig : {SIGTERM, SIGINT, SIGHUP}) sigaction(sig, &action, nullptr);
    alarm(5);
    Runtime runtime;
    Output output;
    if (!output.acquire()) return 2;
    if (!runtime.connect()) return 3;
    Window window;
    Performance perf;
    const timespec period{0, 125000000};
    while (output.active()) {
        // A stalled runtime must never keep a fresh signal or a persistent background client.
        alarm(2);
        const bool enabled = output.requested(perf);
        Outcome result = Outcome::Discard;
        Signal value = runtime.read(window, enabled ? &perf : nullptr, result);
        if (!output.active()) break;
        if (!output.writeSignal(value)) return 4;
        if (enabled) output.updateReport(perf, result);
        nanosleep(&period, nullptr);
    }
    return 0;
}
