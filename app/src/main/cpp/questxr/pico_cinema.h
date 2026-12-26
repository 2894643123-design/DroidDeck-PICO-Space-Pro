#pragma once
#include "pico_images.h"
#include "pico_stereo.h"

namespace ddp {
class Cinema {
    static constexpr int kWidth = 1728, kHeight = 428;
    JNIEnv *env_ = nullptr;
    jobject activity_ = nullptr;
    XrSession session_ = XR_NULL_HANDLE;
    XrSpace world_ = XR_NULL_HANDLE;
    jmethodID frame_ = nullptr, bitmap_ = nullptr, destroy_ = nullptr;
    jfloatArray samples_ = nullptr, matrix_ = nullptr;
    GLfloat transform_[16]{};
    GLuint vao_ = 0, fbo_ = 0, source_ = 0, buttons_ = 0, video_ = 0, bar_ = 0;
    DepthStream depth_;
    Eye full_[2], outer_[2], controls_;
    int64_t format_ = 0;
    uint32_t layers_ = 0;
    CinemaStage stage_;
    bool haveSource_ = false, stereo_ = false, foveated_ = false;
    bool noStereo_ = false, noFocus_ = false, controlsDirty_ = true, screenDirty_ = true;
    int size_ = 1;
    Panel screen_, barPose_;
    XrVector2f cursors_[2]{{-1,-1},{-1,-1}};
    int lastMode_ = -1;
    Crop lastCrop_;

    template<typename Shader> GLuint program(Shader shader, const char *fragment) {
        GLuint vs = shader(GL_VERTEX_SHADER, kVertex);
        GLuint fs = shader(GL_FRAGMENT_SHADER, fragment);
        GLuint p = glCreateProgram();
        glAttachShader(p, vs); glAttachShader(p, fs);
        glLinkProgram(p); glDeleteShader(vs); glDeleteShader(fs);
        GLint linked = 0;
        glGetProgramiv(p, GL_LINK_STATUS, &linked);
        if (!linked) { glDeleteProgram(p); throw std::runtime_error("PICO shader link failed"); }
        return p;
    }

    void adjust() {
        stage_.layout(screen_, barPose_, size_, float(full_[0].width) / full_[0].height, float(kWidth) / kHeight);
    }

    void updateButtons() {
        jobject bitmap = env_->CallObjectMethod(activity_, bitmap_);
        verifyBridge(env_);
        AndroidBitmapInfo info{};
        void *pixels = nullptr;
        if (!bitmap || AndroidBitmap_getInfo(env_, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
            info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width != kWidth || info.height != kHeight ||
            AndroidBitmap_lockPixels(env_, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS)
            throw std::runtime_error("PICO control texture unavailable");
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, buttons_);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, info.stride / 4);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, kWidth, kHeight, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        AndroidBitmap_unlockPixels(env_, bitmap);
        env_->DeleteLocalRef(bitmap);
        controlsDirty_ = true;
    }

    void drawVideo(Crop crop, float shift, float plane, bool capture) {
        glUseProgram(video_);
        glBindVertexArray(vao_);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, source_);
        glUniform1i(glGetUniformLocation(video_, "screen"), 0);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, depth_.texture());
        glUniform1i(glGetUniformLocation(video_, "depthMap"), 1);
        glActiveTexture(GL_TEXTURE0);
        glUniformMatrix4fv(glGetUniformLocation(video_, "transform"), 1, GL_FALSE, transform_);
        glUniform4f(glGetUniformLocation(video_, "crop"), crop.x, crop.y, crop.w, crop.h);
        glUniform1f(glGetUniformLocation(video_, "shift"), shift);
        glUniform1f(glGetUniformLocation(video_, "plane"), plane);
        glUniform1i(glGetUniformLocation(video_, "linearize"), !capture && format_ == GL_SRGB8_ALPHA8);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    void draw(Eye &eye, Crop crop, float shift, float plane, bool bar) {
        paint(eye, [&](uint32_t image) {
            glBindFramebuffer(GL_FRAMEBUFFER, fbo_);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, eye.images[image].image, 0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                throw std::runtime_error("PICO framebuffer unavailable");
            const auto extent = crop.pixels(eye.width, eye.height);
            glViewport(0, 0, extent.width, extent.height);
            if (bar) {
                glUseProgram(bar_);
                glBindVertexArray(vao_);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, buttons_);
                glUniform1i(glGetUniformLocation(bar_, "buttons"), 0);
                glUniform4f(glGetUniformLocation(bar_, "crop"), 0,0,1,1);
                glUniform4f(glGetUniformLocation(bar_, "cursor"), cursors_[0].x, cursors_[0].y, cursors_[1].x, cursors_[1].y);
                glUniform1i(glGetUniformLocation(bar_, "linearize"), format_ == GL_SRGB8_ALPHA8);
                glDrawArrays(GL_TRIANGLES, 0, 3);
            } else if (haveSource_) drawVideo(crop, shift, plane, false);
            else { glClearColor(.01f,.02f,.04f,1); glClear(GL_COLOR_BUFFER_BIT); }
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            if (glGetError() != GL_NO_ERROR) throw std::runtime_error("PICO quad render failed");
            glFlush();
        });
    }

    bool prepareEyes(bool wish3d) {
        if (!wish3d || noStereo_) return false;
        if (full_[1].swapchain) return true;
        try {
            allocate(session_, full_[1], full_[0].width, full_[0].height, format_);
        } catch (const std::exception &) {
            release(full_[1]);
            noStereo_ = true;
            return false;
        }
        return true;
    }

    bool prepareOuter(int views) {
        if (noFocus_ || layers_ < uint32_t(views * 2 + 1)) return false;
        for (int i=0; i<views; ++i) if (!outer_[i].swapchain && !allocateOuter(session_, outer_[i], full_[i], format_)) {
            noFocus_ = true;
            return false;
        }
        return true;
    }

public:
    bool enabled = false;
    bool foveated() const { return foveated_; }
    bool stereo() const { return stereo_; }

    template<typename Shader>
    void init(JNIEnv *env, jobject activity, XrInstance instance, XrSystemId system,
              XrSession session, XrSpace world, Shader shader) {
        env_ = env; activity_ = activity; session_ = session; world_ = world;
        XrSystemProperties props{XR_TYPE_SYSTEM_PROPERTIES};
        check(xrGetSystemProperties(instance, system, &props), "PICO display limits");
        layers_ = props.graphicsProperties.maxLayerCount;
        if (layers_ < 2) throw std::runtime_error("PICO requires at least two composition layers");
        if (layers_ < 3) noStereo_ = true;
        auto cls = env->GetObjectClass(activity);
        auto create = env->GetMethodID(cls, "onPicoCreate", "(I)J");
        frame_ = env->GetMethodID(cls, "onPicoFrame", "([F[FZI)I");
        bitmap_ = env->GetMethodID(cls, "onPicoBitmap", "()Landroid/graphics/Bitmap;");
        destroy_ = env->GetMethodID(cls, "onPicoDestroy", "()V");
        verifyBridge(env);
        depth_.init(env, cls);
        env->DeleteLocalRef(cls);
        samples_ = env->NewFloatArray(16);
        matrix_ = env->NewFloatArray(16);
        verifyBridge(env);
        video_ = program(shader, kVideo);
        bar_ = program(shader, kButtons);
        glGenVertexArrays(1, &vao_);
        glGenFramebuffers(1, &fbo_);
        glGenTextures(1, &buttons_);
        glBindTexture(GL_TEXTURE_2D, buttons_);
        linearClamp(GL_TEXTURE_2D);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, kWidth, kHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glGenTextures(1, &source_);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, source_);
        linearClamp(GL_TEXTURE_EXTERNAL_OES);
        const auto resolution = uint64_t(env->CallLongMethod(activity, create, jint(source_)));
        verifyBridge(env);
        int width = int(resolution >> 32), height = int(resolution & 0xffffffffu);
        if (width < 1 || height < 1) throw std::runtime_error("PICO game size unavailable");
        auto cap = props.graphicsProperties;
        float scale = std::min({1.f, float(cap.maxSwapchainImageWidth)/width, float(cap.maxSwapchainImageHeight)/height});
        uint32_t count = 0;
        check(xrEnumerateSwapchainFormats(session, 0, &count, nullptr), "PICO format count");
        std::vector<int64_t> formats(count);
        check(xrEnumerateSwapchainFormats(session, count, &count, formats.data()), "PICO formats");
        for (auto value : formats) {
            if (value == GL_SRGB8_ALPHA8 || (!format_ && value == GL_RGBA8)) format_ = value;
        }
        if (!format_) throw std::runtime_error("PICO RGBA swapchain unavailable");
        allocate(session, full_[0], int(width * scale), int(height * scale), format_);
        allocate(session, controls_, kWidth, kHeight, format_);
        adjust();
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);
    }

    bool frame(const XrFrameState &frame, bool focused, const XrSpaceLocation &head,
               XrSpace aim[2], const bool active[2], const DroidDeckXrHand hands[2], const XrPosef *gaze) {
        const XrTime time = frame.predictedDisplayTime;
        stage_.update(time, focused, head);
        adjust();
        float input[16]{};
        for (int i = 0; i < 2; ++i) {
            XrSpaceLocation ray{XR_TYPE_SPACE_LOCATION};
            const bool tracked = focused && stage_.visible && aim[i] &&
                XR_SUCCEEDED(xrLocateSpace(aim[i], world_, time, &ray)) && valid(ray.locationFlags);
            XrVector2f p = tracked ? barPose_.hit(ray.pose) : XrVector2f{-1,-1};
            if (std::abs(cursors_[i].x - p.x) * kWidth > .4f || std::abs(cursors_[i].y - p.y) * kHeight > .4f) {
                cursors_[i] = p;
                controlsDirty_ = true;
            }
            float *sample = input + 8*i;
            sample[0] = focused && (active[i] || tracked) ? 1.f : 0.f;
            sample[1] = float(hands[i].buttons);
            sample[2] = hands[i].stick[0]; sample[3] = hands[i].stick[1];
            sample[4] = hands[i].trigger; sample[5] = hands[i].squeeze;
            sample[6] = p.x; sample[7] = p.y;
        }
        env_->SetFloatArrayRegion(samples_, 0, 16, input);
        const int status = (stereo_ ? 1 : 0) | (foveated_ ? 2 : 0) | ((depth_.failed() || noStereo_) ? 4 : 0);
        int flags = env_->CallIntMethod(activity_, frame_, samples_, matrix_, jboolean(focused), status);
        verifyBridge(env_);
        size_ = std::clamp(flags & 7, 0, 4);
        if (flags & 8) stage_.update(time, focused, head, true);
        adjust();
        if (flags & 16) {
            haveSource_ = true;
            screenDirty_ = true;
            env_->GetFloatArrayRegion(matrix_, 0, 16, transform_);
        }
        if (flags & 32) updateButtons();
        const bool estimate = haveSource_ && focused && frame.shouldRender && (flags & 128) && !noStereo_;
        const bool estimated = depth_.update(env_, activity_, time, estimate, flags & 16,
            [&]() { drawVideo({}, 0, 0, true); });
        if (depth_.updated()) screenDirty_ = true;
        bool priorStereo = stereo_;
        stereo_ = prepareEyes(estimated);
        int views = stereo_ ? 2 : 1;
        Crop crop;
        if (haveSource_ && focused && gaze && prepareOuter(views))
            crop = Crop::forScreen(screen_, *gaze, (flags >> 20) & 127);
        foveated_ = crop.enabled();
        const int mode = flags >> 7;
        if (mode != lastMode_ || priorStereo != stereo_ || lastCrop_.w != crop.w ||
            std::abs(lastCrop_.x-crop.x) > .003f || std::abs(lastCrop_.y-crop.y) > .003f) screenDirty_ = true;
        if (!screenDirty_) crop = lastCrop_;
        XrCompositionLayerQuad quads[5]{};
        const XrCompositionLayerBaseHeader *items[5]{};
        uint32_t used = 0;
        auto add = [&](Eye &target, Panel panel, XrEyeVisibility side, Crop rect) {
            auto &q = quads[used];
            q.type = XR_TYPE_COMPOSITION_LAYER_QUAD;
            q.space = world_; q.eyeVisibility = side;
            q.pose = panel.pose; q.size = panel.size;
            q.subImage.swapchain = target.swapchain;
            q.subImage.imageRect.extent = rect.pixels(target.width, target.height);
            items[used++] = reinterpret_cast<const XrCompositionLayerBaseHeader *>(&q);
        };
        if (frame.shouldRender && stage_.visible) {
            // Each eye has its own near/far displacement. The toolbar always stays at screen depth.
            const float strength = float((flags >> 8) & 15) * .00165f;
            const float plane = float((flags >> 12) & 127) * .01f;
            for (int i=0; i<views; ++i) {
                const auto side = stereo_ ? (i ? XR_EYE_VISIBILITY_RIGHT : XR_EYE_VISIBILITY_LEFT) : XR_EYE_VISIBILITY_BOTH;
                const float shift = stereo_ ? (i ? -strength : strength) : 0.f;
                if (foveated_) {
                    if (screenDirty_) draw(outer_[i], {}, shift, plane, false);
                    add(outer_[i], screen_, side, {});
                }
                if (screenDirty_) draw(full_[i], crop, shift, plane, false);
                add(full_[i], crop.subPanel(screen_), side, crop);
            }
            if (controlsDirty_) draw(controls_, {}, 0, 0, true);
            add(controls_, barPose_, XR_EYE_VISIBILITY_BOTH, {});
            screenDirty_ = controlsDirty_ = false;
            lastMode_ = mode;
            lastCrop_ = crop;
        }
        XrFrameEndInfo end{XR_TYPE_FRAME_END_INFO};
        end.displayTime = time; end.environmentBlendMode = XR_ENVIRONMENT_BLEND_MODE_OPAQUE;
        end.layerCount = used; end.layers = items;
        check(xrEndFrame(session_, &end), "PICO end frame");
        return (flags & 64) != 0;
    }

    void close() {
        if (!env_) return;
        if (destroy_) {
            env_->CallVoidMethod(activity_, destroy_);
            if (env_->ExceptionCheck()) env_->ExceptionClear();
        }
        if (samples_) env_->DeleteLocalRef(samples_);
        if (matrix_) env_->DeleteLocalRef(matrix_);
        for (auto &eye : full_) release(eye);
        for (auto &eye : outer_) release(eye);
        release(controls_);
        depth_.close();
        glDeleteTextures(1, &source_); glDeleteTextures(1, &buttons_);
        glDeleteFramebuffers(1, &fbo_); glDeleteVertexArrays(1, &vao_);
        glDeleteProgram(video_); glDeleteProgram(bar_);
    }
};
}
