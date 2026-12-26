#pragma once
#include "pico_math.h"

namespace ddp {

// UVs here use the GLES lower-left origin. The UI hit-test uses the upper-left.
struct FocusRange { float width, height; };
// Fractions of the eye projection, not fixed angles or vendor-native settings.
constexpr FocusRange picoFocusRange(int preset) {
    switch (preset) {
        case 1: return {.29f, .33f};
        case 2: return {.50f, .50f};
        default: return {.33f, .31f};
    }
}
struct Crop {
    float x = 0, y = 0, w = 1, h = 1;
    bool enabled() const { return w < 1; }
    static Crop at(float u, float v, float width, float height) {
        if (!(u >= 0 && u <= 1 && v >= 0 && v <= 1 &&
              width > 0 && width < 1 && height > 0 && height < 1)) return {};
        return {std::clamp(u - width * .5f, 0.f, 1 - width),
                std::clamp(v - height * .5f, 0.f, 1 - height), width, height};
    }

    static Crop forScreen(const Panel &panel, const XrPosef &gaze, int widthPercent) {
        const auto p = panel.hit(gaze);
        const float fraction = std::clamp(widthPercent, 60, 82) / 100.f;
        return at(p.x, 1 - p.y, fraction, fraction + .06f);
    }

    static Crop forEye(const XrView &eye, const XrPosef &gaze, FocusRange size = {.44f, .44f}) {
        auto d = rotate(inverse(eye.pose.orientation), forward(gaze.orientation));
        if (d.z > -.01f) return {};
        const auto &f = eye.fov;
        const float l = std::tan(f.angleLeft), r = std::tan(f.angleRight);
        const float b = std::tan(f.angleDown), t = std::tan(f.angleUp);
        return at((-d.x / d.z - l) / (r - l), (-d.y / d.z - b) / (t - b), size.width, size.height);
    }

    Panel subPanel(Panel original) const {
        auto shift = rotate(original.pose.orientation,
            {(x + w * .5f - .5f) * original.size.width, (y + h * .5f - .5f) * original.size.height, 0});
        original.pose.position.x += shift.x;
        original.pose.position.y += shift.y;
        original.pose.position.z += shift.z;
        original.size.width *= w;
        original.size.height *= h;
        return original;
    }

    XrFovf subFov(XrFovf original) const {
        const float l = std::tan(original.angleLeft), r = std::tan(original.angleRight);
        const float b = std::tan(original.angleDown), t = std::tan(original.angleUp);
        return {std::atan(l + x * (r-l)), std::atan(l + (x+w) * (r-l)),
                std::atan(b + (y+h) * (t-b)), std::atan(b + y * (t-b))};
    }
    XrExtent2Df angularDegrees(XrFovf original) const {
        const auto clipped = subFov(original);
        constexpr float degrees = 57.295779513f;
        return {(clipped.angleRight - clipped.angleLeft) * degrees,
                (clipped.angleUp - clipped.angleDown) * degrees};
    }

    XrExtent2Di pixels(int width, int height) const {
        return {std::max(1, int(std::round(width * w))), std::max(1, int(std::round(height * h)))};
    }
};
}
