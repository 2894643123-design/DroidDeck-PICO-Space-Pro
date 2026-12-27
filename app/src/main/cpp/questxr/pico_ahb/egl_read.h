#pragma once

#include "vk_ahb.h"
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl32.h>
#include <GLES2/gl2ext.h>

namespace ddp::bridge {
inline bool has(const char *all, const char *name) {
    if (!all || !name || !*name || std::strchr(name, ' ')) return false;
    const size_t size = std::strlen(name);
    for (const char *p = std::strstr(all, name); p; p = std::strstr(p + size, name))
        if ((p == all || p[-1] == ' ') && (!p[size] || p[size] == ' ')) return true;
    return false;
}
template<class Function> Function load(const char *name) {
    return reinterpret_cast<Function>(eglGetProcAddress(name));
}

class Gl {
    GLuint shader_{}, fbo_{}, framebufferTexture_{}, vao_{};
    GLint imageUniform_ = -1, directUniform_ = -1;
    GLuint plain_[2]{};
    std::vector<uint8_t> reference_, pixels_;
    std::vector<uint8_t> sample_;
    Layout result_{};

    bool program() {
        constexpr const char *vertex =
            "#version 300 es\n"
            "void main(){vec2 c=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));"
            "gl_Position=vec4(c*2.0-1.0,0.0,1.0);}";
        constexpr const char *fragment =
            "#version 300 es\nprecision highp float;precision highp int;uniform highp sampler2D sourceTex;"
            "uniform int directRead;"
            "out vec4 outputColor;"
            "void main(){ivec2 size=textureSize(sourceTex,0);"
            "if(directRead==2){ivec2 p=ivec2(gl_FragCoord.xy);int j=p.x&3;"
            "p.x=j==0?0:(j==1?size.x/2-1:(j==2?size.x/2:size.x-1));"
            "p.y=(p.y*(size.y-1))/88;outputColor=texelFetch(sourceTex,p,0);return;}"
            "if(directRead!=0){ivec2 p=ivec2(gl_FragCoord.xy);p.y=size.y-1-p.y;"
            "outputColor=texelFetch(sourceTex,p,0);return;}"
            "vec2 uv=gl_FragCoord.xy/vec2(size);"
            "outputColor=texture(sourceTex,vec2(uv.x,1.0-uv.y));}";
        shader_ = glCreateProgram();
        REQUIRE(shader_, "program");
        for (auto type : {GL_VERTEX_SHADER, GL_FRAGMENT_SHADER}) {
            auto source = type == GL_VERTEX_SHADER ? vertex : fragment;
            const auto id = glCreateShader(type);
            REQUIRE(id, "shader-object");
            glShaderSource(id, 1, &source, nullptr);
            glCompileShader(id);
            GLint success = 0;
            glGetShaderiv(id, GL_COMPILE_STATUS, &success);
            if (success) glAttachShader(shader_, id);
            glDeleteShader(id);
            REQUIRE(success && glGetError() == GL_NO_ERROR, "compile-shader");
        }
        glLinkProgram(shader_);
        GLint linked = 0;
        glGetProgramiv(shader_, GL_LINK_STATUS, &linked);
        REQUIRE(linked, "link-shader");
        imageUniform_ = glGetUniformLocation(shader_, "sourceTex");
        directUniform_ = glGetUniformLocation(shader_, "directRead");
        REQUIRE(imageUniform_ >= 0 && directUniform_ >= 0, "uniform");
        return true;
    }
public:
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext owner = EGL_NO_CONTEXT;
    bool current() const {
        return owner != EGL_NO_CONTEXT && owner == eglGetCurrentContext() && display == eglGetCurrentDisplay();
    }
    PFNEGLCREATEIMAGEKHRPROC create{};
    PFNEGLDESTROYIMAGEKHRPROC destroy{};
    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC nativeBuffer{};
    PFNGLEGLIMAGETARGETTEXSTORAGEEXTPROC storage{};
    PFNGLTEXTUREVIEWOESPROC view{};
    Gl() = default;
    Gl(const Gl &) = delete;
    Gl &operator=(const Gl &) = delete;

    bool start(EGLDisplay active, uint32_t w, uint32_t h) {
        REQUIRE(eglGetCurrentDisplay() == active && eglGetCurrentContext() != EGL_NO_CONTEXT, "current");
        display = active;
        owner = eglGetCurrentContext();
        const auto *egl = eglQueryString(display,EGL_EXTENSIONS);
        const auto *gl = reinterpret_cast<const char *>(glGetString(GL_EXTENSIONS));
        GLint major{},minor{},maxSize{};
        glGetIntegerv(GL_MAJOR_VERSION, &major);
        glGetIntegerv(GL_MINOR_VERSION, &minor);
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxSize);
        REQUIRE(major >= 3 && maxSize >= int(w) && maxSize >= int(h), "texture-size");
        REQUIRE(has(egl, "EGL_ANDROID_get_native_client_buffer") && has(egl,"EGL_ANDROID_image_native_buffer") &&
                (has(egl,"EGL_KHR_image_base") || has(egl,"EGL_KHR_image")) &&
                has(gl,"GL_OES_EGL_image"), "EGL-native-image");
        create = load<PFNEGLCREATEIMAGEKHRPROC>("eglCreateImageKHR");
        destroy = load<PFNEGLDESTROYIMAGEKHRPROC>("eglDestroyImageKHR");
        nativeBuffer = load<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>("eglGetNativeClientBufferANDROID");
        REQUIRE(create && destroy && nativeBuffer, "EGL-entry");
        if (has(gl,"GL_EXT_EGL_image_storage"))
            storage = load<PFNGLEGLIMAGETARGETTEXSTORAGEEXTPROC>("glEGLImageTargetTexStorageEXT");
        if (has(gl,"GL_OES_texture_view")) view = load<PFNGLTEXTUREVIEWOESPROC>("glTextureViewOES");
        if (!view && has(gl,"GL_EXT_texture_view")) view = load<PFNGLTEXTUREVIEWOESPROC>("glTextureViewEXT");
        REQUIRE(storage && view, "immutable-texture");
        REQUIRE(program(), "program-validation");
        result_ = {w,h,w,0};
        sample_.resize(result_.size());
        reference_.resize(result_.size());
        pixels_.resize(result_.size());
        glGenTextures(2,plain_);
        for (int i = 0; i < 2; ++i) {
            glBindTexture(GL_TEXTURE_2D, plain_[i]);
            glTexStorage2D(GL_TEXTURE_2D,1,i ? GL_SRGB8_ALPHA8 : GL_RGBA8,w,h);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAX_LEVEL,0);
        }
        glGenVertexArrays(1,&vao_);
        glBindVertexArray(vao_);
        glGenTextures(1,&framebufferTexture_);
        glBindTexture(GL_TEXTURE_2D,framebufferTexture_);
        glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
        glGenFramebuffers(1,&fbo_);
        glBindFramebuffer(GL_FRAMEBUFFER,fbo_);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,framebufferTexture_,0);
        REQUIRE(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE, "readback-target");
        GLint encoding{};
        glGetFramebufferAttachmentParameteriv(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,
            GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING,&encoding);
        REQUIRE(encoding == GL_LINEAR, "linear-readback");
        for (auto component : {GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE,GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE,
                               GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE,GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE}) {
            GLint bits{};
            glGetFramebufferAttachmentParameteriv(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,component,&bits);
            REQUIRE(bits == 8, "readback-precision");
        }
        glDisable(GL_BLEND);
        glDisable(GL_DITHER);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_SAMPLE_COVERAGE);
        glDisable(GL_SAMPLE_ALPHA_TO_COVERAGE);
        glPixelStorei(GL_UNPACK_ALIGNMENT,1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
        glPixelStorei(GL_PACK_ALIGNMENT,1);
        glPixelStorei(GL_PACK_ROW_LENGTH,0);
        glViewport(0,0,w,h);
        REQUIRE(glGetError() == GL_NO_ERROR, "readback-setup");
        return true;
    }

    bool read(GLuint source, bool bgra, int direct, std::vector<uint8_t> &out) {
        REQUIRE(source != 0, "source-name");
        glBindVertexArray(vao_);
        glViewport(0,0,result_.width,result_.height);
        glBindFramebuffer(GL_FRAMEBUFFER,fbo_);
        glClearColor(0,0,0,0);
        glClear(GL_COLOR_BUFFER_BIT);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,source);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_SWIZZLE_R,bgra ? GL_BLUE : GL_RED);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_SWIZZLE_B,bgra ? GL_RED : GL_BLUE);
        glUseProgram(shader_);
        glUniform1i(imageUniform_,0);
        glUniform1i(directUniform_,direct);
        glDrawArrays(GL_TRIANGLES,0,3);
        glReadPixels(0,0,result_.width,result_.height,GL_RGBA,GL_UNSIGNED_BYTE,out.data());
        glBindTexture(GL_TEXTURE_2D,0);
        glFinish();
        REQUIRE(glGetError() == GL_NO_ERROR, "sample");
        return true;
    }

    bool check(GLuint source, bool bgra, bool srgb, uint32_t phase, Diff &diff) {
        REQUIRE(source && write(pixels_.data(),pixels_.size(),result_,phase,false), "expected-pixels");
        const auto baseline = plain_[srgb?1:0];
        glBindTexture(GL_TEXTURE_2D,baseline);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,result_.width,result_.height,GL_RGBA,GL_UNSIGNED_BYTE,pixels_.data());
        REQUIRE(glGetError()==GL_NO_ERROR, "baseline-upload");
        REQUIRE(read(baseline,false,true,reference_) && read(source,bgra,true,sample_), "texel-fetch");
        diff = compare(sample_.data(),sample_.size(),result_,phase,srgb);
        const auto ref = compare(reference_.data(),reference_.size(),result_,phase,srgb);
        REQUIRE(diff.ok() && ref.ok() && sample_ == reference_, "texel-reference");
        REQUIRE(read(baseline,false,0,reference_) && read(source,bgra,0,sample_), "linear-draw");
        REQUIRE(sample_ == reference_, "linear-reference");
        return true;
    }

    bool checkEdges(GLuint source, Layout input, bool bgra, bool srgb, uint32_t phase) {
        REQUIRE(read(source,bgra,2,sample_) && result_.height == 89, "edge-sample");
        for (uint32_t y = 0; y < result_.height; ++y) {
            for (uint32_t x = 0; x < result_.width; ++x) {
                auto expected = pattern(edge(x,input.width),y*(input.height-1)/88,phase);
                if (srgb) expected = decode(expected);
                Color actual{};
                std::memcpy(&actual,sample_.data() + result_.row(y) + x*4,4);
                int rgb = std::max({std::abs(expected.r-actual.r),std::abs(expected.g-actual.g),
                                    std::abs(expected.b-actual.b)});
                REQUIRE(rgb <= (srgb ? 2 : 0) && expected.a == actual.a, "edge-data");
            }
        }
        return true;
    }

    ~Gl() {
        if (display != EGL_NO_DISPLAY) {
            if (!current()) { closed(false, "lost-gl-owner"); return; }
            glFinish();
            if (vao_) glDeleteVertexArrays(1,&vao_);
            if (fbo_) glDeleteFramebuffers(1,&fbo_);
            if (framebufferTexture_) glDeleteTextures(1,&framebufferTexture_);
            glDeleteTextures(2,plain_);
            if (shader_) glDeleteProgram(shader_);
            glFinish();
            closed(glGetError() == GL_NO_ERROR,"release-gl");
        }
    }
};

class Imported {
    Gl *gl_{};
    EGLImageKHR image_ = EGL_NO_IMAGE_KHR;
    GLuint raw_{}, srgb_{};

    static void setup(GLuint name) {
        glBindTexture(GL_TEXTURE_2D,name);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_BASE_LEVEL,0);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAX_LEVEL,0);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    }

public:
    Imported() = default;
    Imported(const Imported &) = delete;
    Imported &operator=(const Imported &) = delete;

    bool start(Gl &gl, AHardwareBuffer *rgba, uint32_t w, uint32_t h) {
        REQUIRE(!gl_ && rgba, "image-state");
        gl_ = &gl;
        REQUIRE(w && h, "image-shape");
        const auto native = gl.nativeBuffer(rgba);
        REQUIRE(native, "native-buffer");
        const EGLint preserve[] = {EGL_IMAGE_PRESERVED_KHR,EGL_TRUE,EGL_NONE};
        image_ = gl.create(gl.display,EGL_NO_CONTEXT,EGL_NATIVE_BUFFER_ANDROID,native,preserve);
        REQUIRE(image_ != EGL_NO_IMAGE_KHR, "create-image");
        glGenTextures(1,&raw_);
        glGenTextures(1,&srgb_);
        REQUIRE(raw_ && srgb_, "texture-names");
        glBindTexture(GL_TEXTURE_2D,raw_);
        gl.storage(GL_TEXTURE_2D,image_,nullptr);
        REQUIRE(glGetError() == GL_NO_ERROR, "image-storage");
        gl.view(srgb_,GL_TEXTURE_2D,raw_,GL_SRGB8_ALPHA8,0,1,0,1);
        REQUIRE(glGetError() == GL_NO_ERROR, "srgb-view");
        setup(raw_);
        setup(srgb_);
        glBindTexture(GL_TEXTURE_2D,0);
        REQUIRE(glGetError() == GL_NO_ERROR, "image-parameters");
        return true;
    }

    GLuint get(bool srgb) const { return srgb ? srgb_ : raw_; }

    ~Imported() {
        if (!gl_) return;
        if (gl_->current()) {
            glFinish();
            if (srgb_) glDeleteTextures(1,&srgb_);
            if (raw_) glDeleteTextures(1,&raw_);
            glFinish();
            closed(glGetError() == GL_NO_ERROR, "release-textures");
        } else closed(false, "lost-texture-owner");
        if (image_ != EGL_NO_IMAGE_KHR) closed(gl_->destroy(gl_->display,image_),"destroy-image");
    }
};
}
