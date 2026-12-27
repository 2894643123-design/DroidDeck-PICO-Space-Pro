#pragma once
#include "egl_read.h"
#include "slot_reads.h"
#include <cinttypes>
#include <memory>
#include <chrono>

namespace ddp::bridge {

class ScopedGl {
    GLint active_{}, texture_{}, sampler_{}, framebuffer_{}, read_{}, program_{}, vao_{}, viewport_[4]{};
    GLint packBuffer_{},unpackBuffer_{};
    GLfloat clear_[4]{};
    GLboolean mask_[4]{};
    static constexpr GLenum switches_[] = {
        GL_BLEND, GL_DEPTH_TEST, GL_CULL_FACE, GL_SCISSOR_TEST, GL_DITHER, GL_STENCIL_TEST,
        GL_SAMPLE_COVERAGE, GL_SAMPLE_ALPHA_TO_COVERAGE, GL_RASTERIZER_DISCARD
    };
    static constexpr GLenum alignment_[] = {
        GL_PACK_ALIGNMENT, GL_UNPACK_ALIGNMENT, GL_PACK_ROW_LENGTH, GL_UNPACK_ROW_LENGTH,
        GL_PACK_SKIP_PIXELS, GL_PACK_SKIP_ROWS, GL_UNPACK_SKIP_PIXELS, GL_UNPACK_SKIP_ROWS
    };
    GLboolean enabled_[std::size(switches_)]{};
    GLint packing_[std::size(alignment_)]{};
public:
    ScopedGl() {
        glGetIntegerv(GL_ACTIVE_TEXTURE,&active_);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D,&texture_);
        glGetIntegerv(GL_SAMPLER_BINDING,&sampler_);
        glGetIntegerv(GL_CURRENT_PROGRAM,&program_);
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING,&vao_);
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING,&framebuffer_);
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING,&read_);
        glGetIntegerv(GL_VIEWPORT,viewport_);
        glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING,&packBuffer_);
        glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING,&unpackBuffer_);
        glGetFloatv(GL_COLOR_CLEAR_VALUE,clear_);
        glGetBooleanv(GL_COLOR_WRITEMASK,mask_);
        for (size_t i=0; i<std::size(switches_); ++i) {
            enabled_[i] = glIsEnabled(switches_[i]);
            glDisable(switches_[i]);
        }
        for (size_t i=0; i<std::size(alignment_); ++i) {
            glGetIntegerv(alignment_[i],&packing_[i]);
            glPixelStorei(alignment_[i],i<2 ? 1 : 0);
        }
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
        glBindSampler(0,0);
        glColorMask(GL_TRUE,GL_TRUE,GL_TRUE,GL_TRUE);
    }
    ~ScopedGl() {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,framebuffer_);
        glBindFramebuffer(GL_READ_FRAMEBUFFER,read_);
        glBindVertexArray(vao_);
        glUseProgram(program_);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,packBuffer_);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,unpackBuffer_);
        glBindSampler(0,sampler_);
        glBindTexture(GL_TEXTURE_2D,texture_);
        glActiveTexture(active_);
        glViewport(viewport_[0],viewport_[1],viewport_[2],viewport_[3]);
        glClearColor(clear_[0],clear_[1],clear_[2],clear_[3]);
        glColorMask(mask_[0],mask_[1],mask_[2],mask_[3]);
        for (size_t i=0; i<std::size(switches_); ++i) if (enabled_[i]) glEnable(switches_[i]);
        for (size_t i=0; i<std::size(alignment_); ++i) glPixelStorei(alignment_[i],packing_[i]);
        closed(glGetError()==GL_NO_ERROR, "restore-state");
    }
};

class ImagePool {
    Device dev_;
    Gl gl_;
    struct ReadGl {
        using Sync = GLsync;
        static uint64_t now() {
            return std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now().time_since_epoch()).count();
        }
        static bool insert(Sync &fence) {
            fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            return glGetError() == GL_NO_ERROR && fence;
        }
        static bool flush() { glFlush(); return glGetError() == GL_NO_ERROR; }
        static bool finish() { glFinish(); return glGetError() == GL_NO_ERROR; }
        static bool destroy(Sync fence) { glDeleteSync(fence); return glGetError() == GL_NO_ERROR; }
        static ReadResult wait(Sync fence, uint64_t budget) {
            const auto result = glClientWaitSync(fence, 0, budget);
            if (glGetError() != GL_NO_ERROR) return ReadResult::Error;
            if (result == GL_ALREADY_SIGNALED || result == GL_CONDITION_SATISFIED) return ReadResult::Signaled;
            return result == GL_TIMEOUT_EXPIRED ? ReadResult::Timeout : ReadResult::Error;
        }
    };
    SlotReads<ReadGl, 3> reads_;
    uint64_t vkCopies_{}, vkNs_{};
    struct Images {
        Layout layout{};
        std::array<Slot,3> source;
        std::array<Imported,3> targets;
        bool used[3]{};
    };
    std::unique_ptr<Images> pool_;
    static constexpr Layout tight_{198,89,198,0}, pitched_{198,89,256,64};

    bool current() const { return gl_.current(); }

    bool qualify(EGLDisplay display) {
        ScopedGl guard;
        REQUIRE(gl_.start(display,tight_.width,tight_.height), "preflight-context");
        REQUIRE(dev_.start(tight_.width,tight_.height), "preflight-vk");
        Slot slot;
        Imported tex;
        REQUIRE(slot.start(dev_,pitched_), "preflight-allocate");
        for (unsigned tick=0; tick<8; ++tick) {
            const auto &src = (tick & 4) ? pitched_ : tight_;
            const bool bgra = !!(tick & 1), srgb = !!(tick & 2);
            REQUIRE(slot.writeCpu(src,tick+1,bgra) && slot.copy(src), "preflight-copy");
            if (!tick) REQUIRE(tex.start(gl_,slot.pixels(),src.width,src.height), "preflight-import");
            Diff diff{};
            REQUIRE(gl_.check(tex.get(srgb),bgra,srgb,tick+1,diff), "preflight-colors");
        }
        return true;
    }

    bool prepare(Images &images) {
        ScopedGl guard;
        const auto &src = images.layout;
        for (unsigned i=0; i<images.source.size(); ++i) {
            auto &slot = images.source[i];
            auto &texture = images.targets[i];
            REQUIRE(slot.start(dev_,src), "allocate");
            const bool bgra = i==1;
            const unsigned phase = i+9;
            REQUIRE(slot.writeCpu(src,phase,bgra,true) && slot.copy(src), "exercise");
            REQUIRE(texture.start(gl_,slot.pixels(),src.width,src.height), "attach-image");
            for (bool srgb : {false,true})
                REQUIRE(gl_.checkEdges(texture.get(srgb),src,bgra,srgb,phase), "sample-edges");
        }
        return true;
    }

public:
    explicit ImagePool(int readMode = 0) : reads_(readMode) {}
    ~ImagePool() { clear(); }

    bool start(EGLDisplay display) {
        cleanupOk = true;
        REQUIRE(eglGetCurrentContext() && eglGetCurrentDisplay()==display, "active-context");
        const bool ok = qualify(display) && cleanupOk;
        __android_log_print(ANDROID_LOG_INFO,"DroidDeckXR","AHB preflight=%d",ok);
        return ok;
    }

    bool allocate(uint32_t width, uint32_t height, std::array<int,3> &fds, std::array<uint64_t,3> &sizes) {
        REQUIRE(current() && !pool_ && cleanupOk, "prepare-state");
        REQUIRE(width >= 4 && height >= 3 && uint64_t(width)*height*4 <= 64u*1024u*1024u, "geometry");
        auto begin = std::chrono::steady_clock::now();
        auto images = std::make_unique<Images>();
        images->layout = {width,height,width,0};
        REQUIRE(prepare(*images) && cleanupOk, "prepare");
        auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - begin).count();
        __android_log_print(ANDROID_LOG_INFO,"DroidDeckXR","AHB pool qualified size=%ux%u ms=%lld",
                            width,height,(long long)elapsed);
        REQUIRE(elapsed < 1700, "handshake-budget");
        for (unsigned i=0; i<fds.size(); ++i) {
            fds[i] = images->source[i].exportFd(sizes[i]);
            if (fds[i]<0) {
                for (int &fd : fds) { if (fd >= 0) close(fd); fd = -1; }
                return report("descriptor",__LINE__);
            }
        }
        pool_ = std::move(images);
        return true;
    }

    bool copy(uint32_t slot, bool bgra, bool srgb, GLuint &output) {
        REQUIRE(current() && pool_ && slot < 3 && cleanupOk, "frame-state");
        auto &images = *pool_;
        REQUIRE(glGetError() == GL_NO_ERROR && reads_.beforeWrite(slot, images.used[slot], true), "slot-read");
        const auto begin = reads_.profiling() ? ReadGl::now() : 0;
        REQUIRE(images.source[slot].copy(images.layout), "frame-copy");
        if (reads_.profiling()) {
            vkNs_ += ReadGl::now() - begin;
            ++vkCopies_;
        }
        const auto texture = images.targets[slot].get(srgb);
        REQUIRE(texture, "frame-image");
        glBindTexture(GL_TEXTURE_2D,texture);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_SWIZZLE_R,bgra ? GL_BLUE : GL_RED);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_SWIZZLE_B,bgra ? GL_RED : GL_BLUE);
        glBindTexture(GL_TEXTURE_2D,0);
        REQUIRE(glGetError()==GL_NO_ERROR, "frame-swizzle");
        images.used[slot] = true;
        output = texture;
        return true;
    }
    bool owns(GLuint texture) const {
        if (pool_ && texture) for (const auto &target : pool_->targets)
            if (texture == target.get(false) || texture == target.get(true)) return true;
        return false;
    }
    bool sampling(GLuint texture, bool complete) {
        if (!reads_.fenced() || !pool_ || !texture) return true;
        for (unsigned slot = 0; slot < pool_->targets.size(); ++slot) {
            const auto &image = pool_->targets[slot];
            if (image.get(false) != texture && image.get(true) != texture) continue;
            if (!current() || glGetError() != GL_NO_ERROR) return false;
            return complete ? reads_.end(slot, true) : reads_.begin(slot, true);
        }
        return true;
    }

    void reportReads() {
        if (!reads_.profiling()) return;
        const auto s = reads_.take();
        if (!vkCopies_ && !s.signals && !s.reuses && !s.errors) return;
        __android_log_print(ANDROID_LOG_INFO, "DroidDeckXR",
            "AHB reads mode=%s copies=%" PRIu64 " vkUs=%" PRIu64 " reuses=%" PRIu64
            " signals=%" PRIu64 " renewed=%" PRIu64 " markUs=%" PRIu64
            " waits=%" PRIu64 " delayed=%" PRIu64 " waitUs=%" PRIu64 " peakWaitUs=%" PRIu64
            " finishes=%" PRIu64 " finishUs=%" PRIu64 " misses=%" PRIu64
            " timeouts=%" PRIu64 " errors=%" PRIu64,
            reads_.failed() ? "fallback" : reads_.fenced() ? "slots" : "profile",
            vkCopies_, vkNs_ / 1000, s.reuses, s.signals, s.renewed, s.signalNs / 1000,
            s.waits, s.delayed, s.waitNs / 1000, s.peakWaitNs / 1000, s.finishes, s.finishNs / 1000,
            s.misses, s.timeouts, s.errors);
        vkCopies_ = vkNs_ = 0;
    }
    void clear() {
        if (!pool_) return;
        reportReads();
        closed(reads_.clear(current()), "slot-cleanup");
        pool_.reset();
    }
};
}
#undef VK_CHECK
#undef REQUIRE
