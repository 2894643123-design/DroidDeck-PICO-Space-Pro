#pragma once
#include "pico_focus.h"
#include "pico_peripheral_extent.h"

namespace ddp {
inline void release(Eye &eye) {
    if (eye.swapchain) xrDestroySwapchain(eye.swapchain);
    eye = {};
}

inline void allocate(XrSession session, Eye &eye, int width, int height, int64_t format) {
    XrSwapchainCreateInfo info{XR_TYPE_SWAPCHAIN_CREATE_INFO};
    info.usageFlags = XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT;
    info.format = format;
    info.sampleCount = info.faceCount = info.arraySize = info.mipCount = 1;
    info.width = eye.width = width;
    info.height = eye.height = height;
    check(xrCreateSwapchain(session, &info, &eye.swapchain), "PICO swapchain");
    uint32_t count = 0;
    check(xrEnumerateSwapchainImages(eye.swapchain, 0, &count, nullptr), "PICO image count");
    eye.images.resize(count, {XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR});
    check(xrEnumerateSwapchainImages(eye.swapchain, count, &count,
        reinterpret_cast<XrSwapchainImageBaseHeader *>(eye.images.data())), "PICO images");
}

inline bool allocateOuter(XrSession session, Eye &outer, const Eye &screen, int64_t format, int divisor = 2) {
    try {
        allocate(session, outer, peripheralExtent(screen.width, divisor), peripheralExtent(screen.height, divisor), format);
        return true;
    } catch (const std::exception &) {
        release(outer);
        return false;
    }
}

template<class Render> void paint(Eye &target, Render render) {
    uint32_t image = 0;
    XrSwapchainImageAcquireInfo acquire{XR_TYPE_SWAPCHAIN_IMAGE_ACQUIRE_INFO};
    check(xrAcquireSwapchainImage(target.swapchain, &acquire, &image), "PICO acquire");
    XrSwapchainImageWaitInfo wait{XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
    wait.timeout = XR_INFINITE_DURATION;
    check(xrWaitSwapchainImage(target.swapchain, &wait), "PICO wait");
    XrSwapchainImageReleaseInfo done{XR_TYPE_SWAPCHAIN_IMAGE_RELEASE_INFO};
    try { render(image); }
    catch (...) { xrReleaseSwapchainImage(target.swapchain, &done); throw; }
    check(xrReleaseSwapchainImage(target.swapchain, &done), "PICO release");
}
}
