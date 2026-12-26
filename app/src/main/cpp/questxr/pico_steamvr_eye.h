#pragma once
#include "../../../../../xr-core/src/main/cpp/pico_eye_packet.h"
#include <fcntl.h>
#include <string>
#include <sys/stat.h>
#include <unistd.h>

namespace ddp {
class SteamVrEyeSender {
    using Packet = droiddeck::picoeye::Packet;
    int socket_ = -1;
    std::string marker_;
    std::string privateTarget_;
    sockaddr_un target_{};
    socklen_t addressSize_ = 0;
public:
    SteamVrEyeSender() = default;
    SteamVrEyeSender(const SteamVrEyeSender &) = delete;
    ~SteamVrEyeSender() { stop(); }

    void start(const std::string &directory, bool enabled) {
        stop();
        namespace pe = droiddeck::picoeye;
        const auto marker = directory + "/" + pe::MarkerName;
        unlink(marker.c_str()); // previous app-owned session's opt-in marker, never raw gaze
        if (!enabled) return;
        addressSize_ = pe::address((directory + "/" + pe::SocketName).c_str(), target_);
        if (!addressSize_) return;
        socket_ = socket(AF_UNIX, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
        if (socket_ < 0) return;
        const int markerFd = open(marker.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
        if (markerFd < 0) { stop(); return; }
        close(markerFd);
        marker_ = marker;
    }

    void startLocalVrs(const std::string &directory, bool enabled) {
        stop();
        if (!enabled) return;
        namespace pe = droiddeck::picoeye;
        privateTarget_ = directory + "/droiddeck-vrs-eye-v1.sock";
        addressSize_ = pe::address(privateTarget_.c_str(), target_);
        if (!addressSize_) { privateTarget_.clear(); return; }
        socket_ = socket(AF_UNIX, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    }

    void send(const XrVector3f *direction, bool tracked) const {
        if (socket_ < 0) return;
        if (!privateTarget_.empty()) {
            struct stat receiver{};
            if (lstat(privateTarget_.c_str(), &receiver) != 0 || !S_ISSOCK(receiver.st_mode) ||
                (receiver.st_mode & 0777) != 0600 || receiver.st_uid != getuid()) return;
        }
        namespace pe = droiddeck::picoeye;
        Packet p{};
        p.capturedNs = pe::monotonicNow();
        if (direction) {
            p.flags = pe::Active | pe::Valid | (tracked ? pe::Tracked : 0);
            p.direction[0] = direction->x; p.direction[1] = direction->y; p.direction[2] = direction->z;
            if (!pe::normalize(p.direction)) p.flags = 0;
        }
        if (p.capturedNs > 0)
            sendto(socket_, &p, sizeof(p), MSG_DONTWAIT, reinterpret_cast<const sockaddr *>(&target_), addressSize_);
    }

    void stop() {
        if (socket_ >= 0) send(nullptr, false);
        if (socket_ >= 0) close(socket_);
        socket_ = -1;
        if (!marker_.empty()) unlink(marker_.c_str());
        marker_.clear();
        privateTarget_.clear();
    }
};
} // namespace ddp
