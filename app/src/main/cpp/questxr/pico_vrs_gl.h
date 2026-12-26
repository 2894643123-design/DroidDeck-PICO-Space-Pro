#pragma once
#include "pico_vrs.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <cstring>

namespace ddp::vrs {
class ShadingRate {
    using SetRate = void (GL_APIENTRY *)(GLenum);
    static constexpr GLenum fine = 0x96A6, coarse = 0x96A9;
    SetRate set_ = nullptr;

    static bool has(const char *name) {
        GLint count = 0;
        glGetIntegerv(GL_NUM_EXTENSIONS, &count);
        for (GLint i = 0; i < count; ++i) {
            const auto *ext = reinterpret_cast<const char *>(glGetStringi(GL_EXTENSIONS, i));
            if (ext && !std::strcmp(name, ext)) return true;
        }
        return false;
    }

    // Exercise the actual stereo sampling program against a synthetic target. No game or eye image is read.
    bool probe(SetRate rate, const char *api) {
        Tile reference{}, reduced{}, mixed{}, restored{};
        const auto read = [](Tile &tile) {
            glReadPixels(0, 0, side, side, GL_RGBA, GL_UNSIGNED_BYTE, tile.data());
        };
        rate(fine);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        read(reference);
        rate(coarse);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        read(reduced);
        rate(fine);
        glEnable(GL_SCISSOR_TEST);
        glScissor(8,8,16,16);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glDisable(GL_SCISSOR_TEST);
        read(mixed);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        read(restored);
        const GLenum error = glGetError();
        const auto p = compare(reference, reduced, mixed, restored);
        const bool ok = error == GL_NO_ERROR && p.verified();
        __android_log_print(ANDROID_LOG_INFO, "DroidDeckPico",
            "VRS probe api=%s fine=%d coarse=%d kept=%d changed=%d restored=%d error=%u pass=%d",
            api,p.fineEdges,p.coarseEdges,p.kept,p.changed,p.restored,error,ok);
        if (ok) set_ = rate;
        return ok;
    }
public:
    bool verified() const { return set_ != nullptr; }

    void initialize(GLuint program, GLuint vao) {
        const bool ext = has("GL_EXT_fragment_shading_rate"), qcom = has("GL_QCOM_shading_rate");
        if ((!ext && !qcom) || glGetError() != GL_NO_ERROR) return;
        GLint previousFbo, previousVao, previousProgram, unit, texture, viewport[4], box[4];
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &previousFbo);
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &previousVao);
        glGetIntegerv(GL_CURRENT_PROGRAM, &previousProgram);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &unit);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetIntegerv(GL_SCISSOR_BOX, box);
        const auto dither = glIsEnabled(GL_DITHER), scissor = glIsEnabled(GL_SCISSOR_TEST);
        glDisable(GL_DITHER);
        glDisable(GL_SCISSOR_TEST);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &texture);

        GLuint target = 0, images[2]{};
        glGenFramebuffers(1, &target);
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        glGenTextures(2, images);
        glBindTexture(GL_TEXTURE_2D, images[0]);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_SRGB8_ALPHA8, side, side);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, images[0], 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
            std::array<uint8_t, side * 2 * side * 4> input{};
            for (int y = 0; y < side; ++y) for (int x = 0; x < side * 2; ++x) {
                const int p = 4 * (y * 2 * side + x);
                input[p] = 3 + (x % side) * 8;
                input[p + 1] = 3 + y * 8;
                input[p + 3] = 255;
            }
            glBindTexture(GL_TEXTURE_2D, images[1]);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 2*side, side, 0, GL_RGBA, GL_UNSIGNED_BYTE, input.data());
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glViewport(0, 0, side, side);
            glUseProgram(program);
            glBindVertexArray(vao);
            glUniform1i(glGetUniformLocation(program,"source"),0);
            glUniform1f(glGetUniformLocation(program,"eye"),0.f);
            glUniform4f(glGetUniformLocation(program,"crop"),0,0,1,1);
            if (ext) {
                const auto rate = reinterpret_cast<SetRate>(eglGetProcAddress("glShadingRateEXT"));
                if (rate) probe(rate, "EXT");
            }
            if (!verified() && qcom) {
                const auto rate = reinterpret_cast<SetRate>(eglGetProcAddress("glShadingRateQCOM"));
                if (rate) probe(rate, "QCOM");
            }
        }
        glBindFramebuffer(GL_FRAMEBUFFER, previousFbo);
        glDeleteFramebuffers(1, &target);
        glBindTexture(GL_TEXTURE_2D, texture);
        glDeleteTextures(2, images);
        glActiveTexture(unit);
        glBindVertexArray(previousVao);
        glUseProgram(previousProgram);
        glViewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        glScissor(box[0],box[1],box[2],box[3]);
        if (scissor) glEnable(GL_SCISSOR_TEST);
        if (dither) glEnable(GL_DITHER);
        if (glGetError() != GL_NO_ERROR) set_ = nullptr;
    }

    bool draw(Region center) {
        if (!verified() || !center.usable()) return false;
        set_(coarse);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        set_(fine);
        glEnable(GL_SCISSOR_TEST);
        glScissor(center.x,center.y,center.width,center.height);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glDisable(GL_SCISSOR_TEST);
        if (glGetError() == GL_NO_ERROR) return true;
        set_(fine);
        set_ = nullptr;
        __android_log_print(ANDROID_LOG_WARN,"DroidDeckPico","VRS draw disabled after GL error");
        return false;
    }
};
}
