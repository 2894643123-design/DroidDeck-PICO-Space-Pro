#pragma once
#include "pico_grip_controls.h"
#include "pico_ahb/image_pool.h"

namespace ddp {
class GripHud {
    using Offset = droiddeck::pico::ControllerAlignment;
    static constexpr int width = 1440, height = 720;
    static constexpr int redraw = 1, preview = 2, saved = 4, cancel = 8;
    int mode_ = 0;
    JNIEnv *env_ = nullptr;
    jobject activity_ = nullptr;
    jmethodID start_{}, frame_{}, values_{}, bitmap_{}, finish_{};
    bool open_ = false, paused_ = false, visible_ = false;
    GripControls controls_;
    Offset original_[2]{};
    Eye target_;
    GLuint framebuffer_ = 0, texture_ = 0, program_ = 0;
    Panel panel_{{{0,0,0,1},{0,.245f,-1.25f}},{1.16f,.58f}};
    XrVector2f cursor_[2]{{-1,-1},{-1,-1}};

    static constexpr char fragment[] = R"glsl(#version 300 es
precision highp float;
in vec2 uv;
out vec4 color;
uniform sampler2D buttons;
uniform vec4 cursor;
vec4 pointer(vec4 c, vec2 p, vec2 tip, vec3 tint) {
    float r = length((p-tip)*vec2(textureSize(buttons,0)));
    vec4 rim = mix(c,vec4(0.015,0.025,0.04,1.0),1.0-smoothstep(12.0,14.0,r));
    return mix(rim,vec4(tint,1.0),1.0-smoothstep(7.5,9.0,r));
}
void main() {
    vec2 p=vec2(uv.x,1.0-uv.y);
    vec4 c=texture(buttons,p);
    vec3 rgb=c.rgb/max(c.a,0.001);
    rgb=mix(rgb/12.92,pow((rgb+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),rgb));
    color=pointer(pointer(vec4(rgb*c.a,c.a),p,cursor.xy,vec3(.18,1.0,.92)),p,cursor.zw,vec3(1.0,.75,.12));
})glsl";

    void releasePanel() {
        visible_ = false;
        if (open_ && finish_) {
            env_->CallVoidMethod(activity_,finish_);
            if (env_->ExceptionCheck()) env_->ExceptionClear();
        }
        open_ = paused_ = false;
        controls_.close();
        release(target_);
        if (texture_) glDeleteTextures(1,&texture_);
        if (framebuffer_) glDeleteFramebuffers(1,&framebuffer_);
        if (program_) glDeleteProgram(program_);
        texture_ = framebuffer_ = program_ = 0;
    }

    template<typename Shader>
    void start(XrSession session, Shader shader) {
        open_ = true;
        mode_ = 1;
        env_->CallVoidMethod(activity_,start_);
        verifyBridge(env_);
        bridge::ScopedGl scope;
        allocate(session,target_,width,height,GL_SRGB8_ALPHA8);
        program_ = glCreateProgram();
        auto attach = [&](GLenum type, const char *source) {
            GLuint unit = shader(type,source);
            glAttachShader(program_,unit);
            glDeleteShader(unit);
        };
        attach(GL_VERTEX_SHADER,kVertex);
        attach(GL_FRAGMENT_SHADER,fragment);
        glLinkProgram(program_);
        GLint linked{};
        glGetProgramiv(program_,GL_LINK_STATUS,&linked);
        if (!linked) throw std::runtime_error("panel shader");
        glGenFramebuffers(1,&framebuffer_);
        glGenTextures(1,&texture_);
        glBindTexture(GL_TEXTURE_2D,texture_);
        linearClamp(GL_TEXTURE_2D);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,width,height,0,GL_RGBA,GL_UNSIGNED_BYTE,nullptr);
        if (glGetError() != GL_NO_ERROR) throw std::runtime_error("panel allocation");
    }

    void upload() {
        jobject image = env_->CallObjectMethod(activity_,bitmap_);
        verifyBridge(env_);
        AndroidBitmapInfo info{};
        void *pixels = nullptr;
        if (!image || AndroidBitmap_getInfo(env_,image,&info) != ANDROID_BITMAP_RESULT_SUCCESS ||
            info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width != width || info.height != height ||
            AndroidBitmap_lockPixels(env_,image,&pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
            if (image) env_->DeleteLocalRef(image);
            throw std::runtime_error("panel pixels");
        }
        glPixelStorei(GL_UNPACK_ROW_LENGTH,info.stride/4);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
        AndroidBitmap_unlockPixels(env_,image);
        env_->DeleteLocalRef(image);
    }

    void draw(GLuint vao, bool refresh) {
        bridge::ScopedGl scope;
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,texture_);
        if (refresh) upload();
        paint(target_,[&](uint32_t slot) {
            glBindFramebuffer(GL_FRAMEBUFFER,framebuffer_);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,target_.images[slot].image,0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                throw std::runtime_error("panel framebuffer");
            glViewport(0,0,width,height);
            glUseProgram(program_);
            glBindVertexArray(vao);
            glUniform1i(glGetUniformLocation(program_,"buttons"),0);
            glUniform4f(glGetUniformLocation(program_,"crop"),0,0,1,1);
            glUniform4f(glGetUniformLocation(program_,"cursor"),cursor_[0].x,cursor_[0].y,cursor_[1].x,cursor_[1].y);
            glDrawArrays(GL_TRIANGLES,0,3);
            glFlush();
            if (glGetError() != GL_NO_ERROR) throw std::runtime_error("panel draw");
        });
    }

    void readOffsets(Offset *offsets) {
        auto data = static_cast<jintArray>(env_->CallObjectMethod(activity_,values_));
        verifyBridge(env_);
        if (!data || env_->GetArrayLength(data) != 12) {
            if (data) env_->DeleteLocalRef(data);
            throw std::runtime_error("panel values");
        }
        jint result[12];
        env_->GetIntArrayRegion(data,0,12,result);
        env_->DeleteLocalRef(data);
        verifyBridge(env_);
        for (int hand=0;hand<2;++hand)
            std::copy_n(result + 6*hand,6,offsets[hand].local);
    }

public:
    void init(JNIEnv *env, jobject activity, jclass cls) {
        env_ = env;
        activity_ = activity;
        auto method = [&](const char *name, const char *sig) {
            auto id = env->GetMethodID(cls,name,sig);
            verifyBridge(env);
            return id;
        };
        try {
            mode_ = env->CallIntMethod(activity,method("onPicoGripMode","()I"));
            verifyBridge(env);
            if (!mode_) return;
            start_ = method("onPicoGripStart","()V");
            frame_ = method("onPicoGripTick","(JIFFFFFFF)I");
            values_ = method("onPicoGripValues","()[I");
            bitmap_ = method("onPicoGripBitmap","()Landroid/graphics/Bitmap;");
            finish_ = method("onPicoGripFinish","()V");
        } catch (const std::exception &) {
            mode_ = 0;
            __android_log_print(ANDROID_LOG_WARN,"DroidDeckPico","Grip panel callbacks unavailable");
        }
    }

    template<typename Shader>
    void tick(XrSession session, XrSpace view, XrTime time, bool focused, bool sourceReady, XrSpace aims[2],
              const bool active[2], DroidDeckXrHand input[2], Offset offsets[2], GLuint vao, Shader shader) {
        visible_ = false;
        if (!mode_) return;
        const bool fresh = focused && (active[0] || active[1]);
        const bool first = !open_;
        if (first && !controls_.begin(time,fresh,mode_ == 2 && sourceReady,active,input)) return;
        DroidDeckXrHand local[2]{};
        for (int i=0;i<2;++i) {
            if (fresh && active[i]) local[i] = input[i];
            input[i] = {};
        }
        try {
            if (first) {
                std::copy_n(offsets,2,original_);
                start(session,shader);
            }
            if (!fresh) {
                if (!paused_) {
                    env_->CallIntMethod(activity_,frame_,jlong(0),jint(-1),0.,0.,0.,-1.,-1.,-1.,-1.);
                    verifyBridge(env_);
                }
                paused_ = true;
                return;
            }
            bool moved = false;
            for (int i=0;i<2;++i) {
                XrSpaceLocation aim{XR_TYPE_SPACE_LOCATION};
                const bool tracked = active[i] && aims[i] && XR_SUCCEEDED(xrLocateSpace(aims[i],view,time,&aim))
                    && valid(aim.locationFlags);
                const auto p = tracked ? panel_.hit(aim.pose) : XrVector2f{-1,-1};
                if (std::abs(p.x-cursor_[i].x)*width > .75f || std::abs(p.y-cursor_[i].y)*height > .75f) {
                    cursor_[i] = p;
                    moved = true;
                }
            }
            int state = env_->CallIntMethod(activity_,frame_,jlong(time/1000000),jint(controls_.buttons(local)),
                local[0].stick[0],local[0].stick[1],local[1].stick[0],
                cursor_[0].x,cursor_[0].y,cursor_[1].x,cursor_[1].y);
            verifyBridge(env_);
            if (state & (saved|cancel)) {
                if (state & cancel) std::copy_n(original_,2,offsets);
                __android_log_print(ANDROID_LOG_INFO,"DroidDeckPico","Grip panel %s",state & saved ? "saved" : "cancelled");
                releasePanel();
                return;
            }
            if (state & preview) readOffsets(offsets);
            const bool refresh = first || paused_ || (state & redraw);
            if (refresh || moved) draw(vao,refresh);
            if (first) __android_log_print(ANDROID_LOG_INFO,"DroidDeckPico","Grip panel ready 1440x720");
            visible_ = true;
            paused_ = false;
        } catch (const std::exception &error) {
            if (env_->ExceptionCheck()) env_->ExceptionClear();
            std::copy_n(original_,2,offsets);
            releasePanel();
            __android_log_print(ANDROID_LOG_WARN,"DroidDeckPico","Grip panel unavailable: %s",error.what());
        }
    }

    void append(std::vector<XrCompositionLayerQuad> &layers, XrSpace view) const {
        if (!visible_) return;
        XrCompositionLayerQuad quad{XR_TYPE_COMPOSITION_LAYER_QUAD};
        quad.layerFlags = XR_COMPOSITION_LAYER_BLEND_TEXTURE_SOURCE_ALPHA_BIT;
        quad.space = view;
        quad.pose = panel_.pose;
        quad.size = panel_.size;
        quad.eyeVisibility = XR_EYE_VISIBILITY_BOTH;
        quad.subImage.swapchain = target_.swapchain;
        quad.subImage.imageRect.extent = {width,height};
        layers.push_back(quad);
    }

    void close() {
        if (open_) releasePanel();
    }
};
}
