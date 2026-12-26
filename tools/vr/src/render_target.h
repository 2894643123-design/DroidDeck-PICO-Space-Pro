#ifndef DROIDDECK_RENDER_TARGET_H
#define DROIDDECK_RENDER_TARGET_H

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <string_view>

namespace droiddeck {

struct RenderTargetSize { uint32_t width, height; };

// Kept separate from the physical output/viewport and independent of tracking input mode.
enum class PicoRenderPreset { Native, Balanced, Performance, Low };

inline PicoRenderPreset PicoRenderToken(std::string_view token) {
    if (token == "1920x1800\n") return PicoRenderPreset::Balanced;
    if (token == "1600x1500\n") return PicoRenderPreset::Performance;
    if (token == "1280x1200\n") return PicoRenderPreset::Low;
    return PicoRenderPreset::Native;
}

inline const char *PicoRenderPresetLabel(PicoRenderPreset preset) {
    switch (preset) {
        case PicoRenderPreset::Balanced: return "PICO 1920x1800 preset";
        case PicoRenderPreset::Performance: return "PICO 1600x1500 preset";
        case PicoRenderPreset::Low: return "PICO 1280x1200 preset";
        default: return "XR native recommendation";
    }
}

inline RenderTargetSize XrRenderTarget(uint32_t width, uint32_t height, PicoRenderPreset preset) {
    switch (preset) {
        case PicoRenderPreset::Balanced:
            return {std::min(width, 1920u), std::min(height, 1800u)};
        case PicoRenderPreset::Performance:
            return {std::min(width, 1600u), std::min(height, 1500u)};
        case PicoRenderPreset::Low:
            return {std::min(width, 1280u), std::min(height, 1200u)};
        default:
            return {width, height};
    }
}

inline RenderTargetSize RenderTarget(float aspect, uint32_t selectedHeight, uint32_t panelHeight) {
    uint32_t height = selectedHeight > 0 ? std::min(selectedHeight, 8192u) : 720u;
    if (panelHeight > 0) height = std::min(height, panelHeight);
    if (!std::isfinite(aspect) || aspect <= 0.0f) aspect = 1.0f;
    const float width = std::clamp(height * aspect, 1.0f, 8192.0f);
    return {static_cast<uint32_t>(std::lround(width)), height};
}

}
#endif
