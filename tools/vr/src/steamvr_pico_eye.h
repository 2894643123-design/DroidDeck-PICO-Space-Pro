#pragma once
#include "openvr_driver.h"
#include "../../../xr-core/src/main/cpp/pico_eye_packet.h"
#include <cerrno>
#include <cstddef>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

namespace droiddeck {
class SteamVrEyeInput {
public:
    struct Stats {
        uint64_t received = 0, rejected = 0, fresh = 0, valid = 0, tracked = 0, forwarded = 0, invalidated = 0, errors = 0, expired = 0;
    };
private:
    Stats stats_{};
    int socket_ = -1;
    int64_t last_ = 0;
    bool active_ = false, bound_ = false, freshPeer_ = false;
    vr::IVRDriverInput *input_ = nullptr;
    vr::VRInputComponentHandle_t handle_ = vr::k_ulInvalidInputComponentHandle;
    static constexpr char Path[] = "/run/droiddeck/droiddeck-eye-v1.sock";

    bool invalid() {
        vr::VREyeTrackingData_t data{};
        data.vGazeTarget.v[2] = -1.f;
        active_ = false;
        const bool ok = input_->UpdateEyeTrackingComponent(handle_, &data, 0.0) == vr::VRInputError_None;
        if (ok) ++stats_.invalidated; else ++stats_.errors;
        return ok;
    }
public:
    SteamVrEyeInput() = default;
    SteamVrEyeInput(const SteamVrEyeInput &) = delete;
    ~SteamVrEyeInput() { closeSocket(); }

    bool start(vr::PropertyContainerHandle_t container) {
        closeSocket();
        stats_ = {};
        struct stat marker{};
        if (lstat("/run/droiddeck/droiddeck-eye-v1.enabled", &marker) != 0 ||
            !S_ISREG(marker.st_mode) || (marker.st_mode & 0777) != 0600 || marker.st_size != 0) return false;
        auto *context = vr::VRDriverContext();
        if (!context) return false;
        vr::EVRInitError error = vr::VRInitError_None;
        auto *input = static_cast<vr::IVRDriverInput *>(context->GetGenericInterface(vr::IVRDriverInput_Version, &error));
        if (!input || error != vr::VRInitError_None) return false;

        sockaddr_un address{};
        const auto length = picoeye::address(Path, address);
        if (!length) return false;
        socket_ = socket(AF_UNIX, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
        if (socket_ < 0) return false;
        struct stat old{};
        if (lstat(Path, &old) == 0) {
            if (!S_ISSOCK(old.st_mode) || unlink(Path) != 0) { closeSocket(); return false; }
        } else if (errno != ENOENT) { closeSocket(); return false; }
        if (bind(socket_, reinterpret_cast<const sockaddr *>(&address), length) != 0) { closeSocket(); return false; }
        bound_ = true;
        if (chmod(Path, 0600) != 0) { closeSocket(); return false; }
        if (input->CreateEyeTrackingComponent(container, "/eyetracking", &handle_) != vr::VRInputError_None ||
            handle_ == vr::k_ulInvalidInputComponentHandle) { closeSocket(); return false; }
        input_ = input;
        return true;
    }

    bool ready() const { return input_ && socket_ >= 0; }
    bool peerSeen() const { return freshPeer_; }
    Stats takeStats() { Stats out = stats_; stats_ = {}; return out; }

    void tick() {
        if (!input_ || socket_ < 0) return;
        const auto now = picoeye::monotonicNow();
        picoeye::Packet latest{};
        bool fresh = false;
        // Bound work on each driver tick; process only the newest sane packet.
        for (int i = 0; i < 8; ++i) {
            picoeye::Packet p{};
            const auto n = recv(socket_, &p, sizeof(p), MSG_DONTWAIT | MSG_TRUNC);
            if (n < 0) break;
            ++stats_.received;
            if (n == sizeof(p) && picoeye::check(p, picoeye::monotonicNow()) && p.capturedNs > last_ &&
                (!fresh || p.capturedNs > latest.capturedNs)) {
                latest = p;
                fresh = true;
            } else ++stats_.rejected;
        }
        if (fresh) {
            last_ = latest.capturedNs; freshPeer_ = true;
            ++stats_.fresh;
            const bool valid = (latest.flags & (picoeye::Active | picoeye::Valid)) ==
                               (picoeye::Active | picoeye::Valid);
            if (valid) ++stats_.valid;
            if (valid && (latest.flags & picoeye::Tracked)) ++stats_.tracked;
            if (!valid) {
                if (active_ && !invalid()) closeSocket();
                return;
            }
            vr::VREyeTrackingData_t data{};
            data.bActive = true; data.bValid = true;
            data.bTracked = (latest.flags & picoeye::Tracked) != 0;
            for (int i = 0; i < 3; ++i) data.vGazeTarget.v[i] = latest.direction[i];
            // Match the upstream working example; capture time is used only for freshness.
            active_ = input_->UpdateEyeTrackingComponent(handle_, &data, 0.0) == vr::VRInputError_None;
            if (active_) ++stats_.forwarded; else { ++stats_.errors; closeSocket(); }
        } else if (active_ && (now <= 0 || now - last_ > picoeye::MaxAgeNs)) {
            ++stats_.expired;
            if (!invalid()) closeSocket();
        }
    }

    void stop() {
        if (input_ && active_) invalid();
        closeSocket();
    }
private:
    void closeSocket() {
        if (socket_ >= 0) close(socket_);
        socket_ = -1;
        if (bound_) unlink(Path);
        bound_ = false;
        input_ = nullptr;
        handle_ = vr::k_ulInvalidInputComponentHandle;
        active_ = freshPeer_ = false;
        last_ = 0;
    }
};
} // namespace droiddeck
