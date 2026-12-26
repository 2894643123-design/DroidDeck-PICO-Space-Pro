#pragma once
#include <GLES2/gl2ext.h>
#include "pico_stage.h"

namespace ddp {
inline void verifyBridge(JNIEnv *env) {
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        throw std::runtime_error("PICO activity callback failed");
    }
}

inline void linearClamp(GLenum target) {
    glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
}

class DepthStream {
    GLuint fbo_ = 0, input_ = 0, pbo_ = 0, map_ = 0;
    GLsync pending_ = nullptr;
    XrTime next_ = 0, last_ = 0, submitted_ = 0;
    jmethodID submit_ = nullptr, take_ = nullptr;
    bool failed_ = false;
    bool updated_ = false;
    DepthRefresh refresh_;
    static constexpr int edge = 256;
    static constexpr int bytes = edge * edge * 4;
public:
    void init(JNIEnv *env, jclass cls) {
        submit_ = env->GetMethodID(cls, "onPicoSubmit", "(Ljava/nio/ByteBuffer;)Z");
        take_ = env->GetMethodID(cls, "onPicoDepth", "()Ljava/nio/ByteBuffer;");
        verifyBridge(env);
        glGenTextures(1, &map_);
        glBindTexture(GL_TEXTURE_2D, map_);
        linearClamp(GL_TEXTURE_2D);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, edge, edge, 0, GL_RED, GL_UNSIGNED_BYTE, nullptr);
    }

    void prepare() {
        glGenTextures(1, &input_);
        glBindTexture(GL_TEXTURE_2D, input_);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, edge, edge, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glGenFramebuffers(1, &fbo_);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo_);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, input_, 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) failed_ = true;
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glGenBuffers(1, &pbo_);
        glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo_);
        glBufferData(GL_PIXEL_PACK_BUFFER, bytes, nullptr, GL_STREAM_READ);
        glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        if (glGetError() != GL_NO_ERROR) failed_ = true;
    }

    template<typename Draw>
    bool update(JNIEnv *env, jobject activity, XrTime now, bool enabled, bool changed, Draw draw) {
        updated_ = false;
        if (!enabled || failed_) {
            refresh_.reset();
            if (pending_) glDeleteSync(pending_);
            pending_ = nullptr;
            next_ = last_ = submitted_ = 0;
            return false;
        }
        if (!fbo_) prepare();
        if (failed_) return false;
        if (changed) refresh_.change(now);
        auto result = env->CallObjectMethod(activity, take_);
        verifyBridge(env);
        if (result) {
            void *pixels = env->GetDirectBufferAddress(result);
            if (pixels && env->GetDirectBufferCapacity(result) == edge * edge) {
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, map_);
                glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, edge, edge, GL_RED, GL_UNSIGNED_BYTE, pixels);
                last_ = now;
                updated_ = true;
            } else failed_ = true;
            env->DeleteLocalRef(result);
        }
        if (pending_) {
            GLenum state = glClientWaitSync(pending_, 0, 0);
            if (state == GL_WAIT_FAILED) failed_ = true;
            if (state == GL_ALREADY_SIGNALED || state == GL_CONDITION_SATISFIED) {
                glDeleteSync(pending_);
                pending_ = nullptr;
                glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo_);
                void *data = glMapBufferRange(GL_PIXEL_PACK_BUFFER, 0, bytes, GL_MAP_READ_BIT);
                if (data) {
                    if (now - submitted_ < 200000000LL) {
                        auto pixels = env->NewDirectByteBuffer(data, bytes);
                        if (pixels) {
                            if (!env->CallBooleanMethod(activity, submit_, pixels)) refresh_.needed = true;
                            env->DeleteLocalRef(pixels);
                        }
                    } else refresh_.needed = true;
                    glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
                } else failed_ = true;
                glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
                verifyBridge(env);
            }
        }
        // Decouple model throughput from refresh. Never wait on a PBO fence on this thread.
        if ((refresh_.needed || !last_) && !pending_ && now >= next_ && !failed_) {
            refresh_.needed = false;
            glBindFramebuffer(GL_FRAMEBUFFER, fbo_);
            glViewport(0,0,edge,edge);
            draw();
            glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo_);
            glReadPixels(0, 0, edge, edge, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
            pending_ = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            glFlush();
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            if (!pending_ || glGetError() != GL_NO_ERROR) failed_ = true;
            submitted_ = now;
            next_ = now + 83333333LL;
        }
        return !failed_ && refresh_.validMap(last_);
    }

    GLuint texture() const { return map_; }
    bool updated() const { return updated_; }
    bool failed() const { return failed_; }

    void close() {
        if (pending_) glDeleteSync(pending_);
        glDeleteFramebuffers(1, &fbo_);
        glDeleteTextures(1, &input_);
        glDeleteTextures(1, &map_);
        glDeleteBuffers(1, &pbo_);
    }
};

constexpr char kVertex[] = R"glsl(#version 300 es
out vec2 uv;
uniform vec4 crop;
void main() {
    vec2 p = vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));
    uv = crop.xy + p*crop.zw;
    gl_Position = vec4(p*2.0-1.0,0.0,1.0);
})glsl";

constexpr char kVideo[] = R"glsl(#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
out vec4 color;
uniform samplerExternalOES screen;
uniform sampler2D depthMap;
uniform mat4 transform;
uniform float shift;
uniform float plane;
uniform bool linearize;

float depthAt(vec2 p) {
    return texture(depthMap, vec2(p.x, 1.0-p.y)).r;
}
void main() {
    vec2 p = uv;
    if (abs(shift) > 0.000001) {
        float fade = smoothstep(0.0, 0.045, min(p.x,1.0-p.x));
        float d = depthAt(p);
        // Invert the depth displacement and favour foreground at depth discontinuities.
        vec2 first = p - vec2(shift * (d-plane) * fade, 0.0);
        float next = depthAt(first);
        float nearSide = depthAt(p-vec2(shift*(1.0-plane)*fade,0.0));
        float visible = mix(next, max(next,nearSide), smoothstep(0.10,0.38,nearSide-next));
        p.x = clamp(p.x - shift * (visible-plane) * fade, 0.0, 1.0);
    }
    vec3 rgb = texture(screen,(transform*vec4(p,0.0,1.0)).xy).rgb;
    if (linearize) rgb = mix(rgb/12.92,pow((rgb+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),rgb));
    color = vec4(rgb,1.0);
})glsl";

constexpr char kButtons[] = R"glsl(#version 300 es
precision highp float;
in vec2 uv;
out vec4 color;
uniform sampler2D buttons;
uniform vec4 cursor;
uniform bool linearize;
vec3 dotAt(vec3 rgb, vec2 p, vec2 tip, vec3 ink) {
    float r = length((p-tip)*vec2(textureSize(buttons,0)));
    return mix(mix(rgb,vec3(0.02),1.0-smoothstep(12.0,14.0,r)),ink,1.0-smoothstep(8.0,10.0,r));
}
void main() {
    vec2 p = vec2(uv.x,1.0-uv.y);
    vec3 rgb = texture(buttons,p).rgb;
    rgb = dotAt(rgb,p,cursor.xy,vec3(.24,1.0,.96));
    rgb = dotAt(rgb,p,cursor.zw,vec3(1.0,.83,.36));
    if (linearize) rgb = mix(rgb/12.92,pow((rgb+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),rgb));
    color = vec4(rgb,1.0);
})glsl";
}
