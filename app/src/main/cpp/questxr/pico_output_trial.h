#pragma once
#include "xr_frame.h"
#include <exception>

namespace ddp {

// Tracking publishes one side-by-side mode for both eyes before SteamVR starts.
template<class View, class Allocate, class Release>
bool tryLowOutput(const View *views, Allocate allocate, Release release) {
    const auto width = views[0].recommendedImageRectWidth;
    const auto height = views[0].recommendedImageRectHeight;
    if (width != views[1].recommendedImageRectWidth || height != views[1].recommendedImageRectHeight ||
        !width || !height || width > 8192 || height > 8192 || width % 32 || height % 32 ||
        uint64_t(width) * height * 2 > DROIDDECK_XR_FRAME_MAX_BYTES) return false;
    try {
        for (int eye = 0; eye < 2; ++eye) allocate(eye, width / 2, height / 2);
    } catch (const std::exception &) {
        for (int eye = 0; eye < 2; ++eye) release(eye);
        return false;
    }
    return true;
}

}
