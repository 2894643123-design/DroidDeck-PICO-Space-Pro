#pragma once
#include "pattern.h"
#include <android/hardware_buffer.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/mman.h>
#include <sys/ioctl.h>
#include <linux/dma-buf.h>
#include <cerrno>
#include <unistd.h>

namespace ddp::bridge {
class DmaCheck {
    int fd_ = -1;
    uint64_t size_{};

    bool sync(uint64_t flags) const {
        dma_buf_sync arg{flags | DMA_BUF_SYNC_READ};
        for (int n = 0; n < 32; ++n) {
            if (!ioctl(fd_, DMA_BUF_IOCTL_SYNC, &arg)) return true;
            if (errno != EINTR && errno != EAGAIN) break;
        }
        return false;
    }
public:
    DmaCheck() = default;
    DmaCheck(const DmaCheck &) = delete;
    DmaCheck &operator=(const DmaCheck &) = delete;
    ~DmaCheck() { closeFd(); }
    void closeFd() {
        if (fd_ >= 0) close(fd_);
        fd_ = -1;
        size_ = 0;
    }

    bool capture(AHardwareBuffer *blob, uint64_t bytes) {
        if (fd_ >= 0 || !blob || !bytes || bytes > 64u * 1024u * 1024u) return false;
        AHardwareBuffer_Desc d{};
        AHardwareBuffer_describe(blob, &d);
        if (d.width != bytes || d.format != AHARDWAREBUFFER_FORMAT_BLOB ||
            d.height != 1 || d.layers != 1 ||
            !(d.usage & AHARDWAREBUFFER_USAGE_CPU_READ_MASK)) return false;
        int pair[2];
        if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, pair)) return false;
        const bool sent = AHardwareBuffer_sendHandleToUnixSocket(blob, pair[0]) == 0;
        close(pair[0]);
        bool valid = sent;
        unsigned matches = 0;
        while (valid) {
            uint8_t data[1024]{};
            iovec iov{data, sizeof(data)};
            alignas(cmsghdr) uint8_t control[CMSG_SPACE(32 * sizeof(int))]{};
            msghdr msg{};
            msg.msg_iov = &iov;
            msg.msg_iovlen = 1;
            msg.msg_control = control;
            msg.msg_controllen = sizeof(control);
            const ssize_t n = recvmsg(pair[1], &msg, MSG_CMSG_CLOEXEC);
            if (n < 0 && errno == EINTR) continue;
            if (n < 0) valid = false;
            if (n <= 0) break;
            for (auto *c = CMSG_FIRSTHDR(&msg); c; c = CMSG_NXTHDR(&msg, c)) {
                if (c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) continue;
                if (c->cmsg_len < CMSG_LEN(0)) { valid = false; continue; }
                const auto count = (c->cmsg_len - CMSG_LEN(0)) / sizeof(int);
                for (size_t i = 0; i < count; ++i) {
                    int fd{};
                    std::memcpy(&fd, CMSG_DATA(c) + i * sizeof(int), sizeof(int));
                    struct stat st{};
                    if (fstat(fd, &st) == 0 && st.st_size >= static_cast<int64_t>(bytes) &&
                        st.st_size <= static_cast<int64_t>(bytes + 65536) && ++matches == 1) {
                        fd_ = fd;
                        size_ = bytes;
                    } else close(fd);
                }
            }
            if (msg.msg_flags & (MSG_TRUNC | MSG_CTRUNC)) valid = false;
        }
        close(pair[1]);
        if (!valid || matches != 1) { closeFd(); return false; }
        return true;
    }

    int take(uint64_t bytes, uint64_t &allocation) {
        struct stat status{};
        if (fd_ < 0 || fstat(fd_, &status) || status.st_size < static_cast<int64_t>(bytes) ||
            status.st_size > static_cast<int64_t>(bytes + 65536)) return -1;
        int result = fd_;
        allocation = static_cast<uint64_t>(status.st_size);
        fd_ = -1;
        return result;
    }

    bool verify(Layout layout, uint32_t phase, bool bgra, bool sparse) const {
        if (fd_ < 0 || !layout.valid(size_)) return false;
        auto *mapped = mmap(nullptr, layout.size(), PROT_READ, MAP_SHARED, fd_, 0);
        if (mapped == MAP_FAILED) return false;
        const auto *pixels = static_cast<const uint8_t *>(mapped);
        bool ok = sync(DMA_BUF_SYNC_START);
        if (ok) {
            for (uint32_t y = 0; y < layout.height && ok; ++y) {
                const uint8_t *row = pixels + layout.row(y);
                for (uint32_t i = 0; i < (sparse ? 4u : layout.width); ++i) {
                    uint32_t x = sparse ? edge(i,layout.width) : i;
                    auto expected = pattern(x,y,phase);
                    if (bgra) expected = swizzle(expected);
                    if (std::memcmp(row+4*x, &expected, sizeof(expected))) { ok = false; break; }
                }
            }
            if (!sync(DMA_BUF_SYNC_END)) ok = false;
        }
        return munmap(mapped, layout.size()) == 0 && ok;
    }
};
}
