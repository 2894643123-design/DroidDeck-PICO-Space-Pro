#pragma once
#include <openxr/openxr.h>

namespace ddp {
class FaceTrackerLifetime {
    XrFaceTrackerBD handle_ = XR_NULL_HANDLE;
    bool retired_ = false;
public:
    enum class Stop { None, Released, ParentOwns, DestroyFailed };
    XrFaceTrackerBD get() const { return handle_; }
    bool canCreate() const { return !handle_ && !retired_; }
    template<typename Create> bool create(Create create) {
        if (!canCreate()) return false;
        XrFaceTrackerBD candidate = XR_NULL_HANDLE;
        const XrResult result = create(&candidate);
        if (result != XR_SUCCESS) {
            if (XR_SUCCEEDED(result)) retired_ = true;
            return false;
        }
        handle_ = candidate;
        return handle_ != XR_NULL_HANDLE;
    }
    template<typename Destroy>
    Stop stop(bool safeToCall, bool final, Destroy destroy) {
        if (final) retired_ = true;
        auto old = handle_;
        handle_ = XR_NULL_HANDLE;
        if (!old) return Stop::None;
        if (!safeToCall) {
            retired_ = true;
            return Stop::ParentOwns;
        }
        if (destroy(old) == XR_SUCCESS) return Stop::Released;
        // Do not retry a vendor destruction with uncertain ownership; the session owns its children.
        retired_ = true;
        return Stop::DestroyFailed;
    }
};
}
