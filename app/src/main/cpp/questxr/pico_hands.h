#pragma once
#include "pico_gesture.h"
#include "xr_atomic_file.h"

namespace ddp {
class OpticalHands {
    bool supported_ = false, aim_ = false, optical_ = false, channel_ = false;
    XrHandTrackerEXT tracker_[2]{};
    PFN_xrCreateHandTrackerEXT create_ = nullptr;
    PFN_xrDestroyHandTrackerEXT destroy_ = nullptr;
    PFN_xrLocateHandJointsEXT locate_ = nullptr;
    XrSession session_ = XR_NULL_HANDLE;
    XrAtomicFile<DroidDeckXrSkeleton> joints_;
    XrAtomicFile<DroidDeckXrInputV2> actions_;
    uint64_t generation_ = 0, epoch_ = 1;
    XrTime retry_ = 0, lastValid_ = 0;
    bool usingHands_ = false;
    int acquired_ = 0;

    void open(int &ready) {
        for (int side=0;side<2;++side) {
            if (!tracker_[side]) {
                XrHandTrackerCreateInfoEXT info{XR_TYPE_HAND_TRACKER_CREATE_INFO_EXT};
                info.hand = side ? XR_HAND_RIGHT_EXT : XR_HAND_LEFT_EXT;
                info.handJointSet = XR_HAND_JOINT_SET_DEFAULT_EXT;
                XrHandTrackingDataSourceEXT type = XR_HAND_TRACKING_DATA_SOURCE_UNOBSTRUCTED_EXT;
                XrHandTrackingDataSourceInfoEXT source{XR_TYPE_HAND_TRACKING_DATA_SOURCE_INFO_EXT};
                source.requestedDataSourceCount = 1; source.requestedDataSources = &type;
                if (optical_) info.next = &source;
                if (XR_FAILED(create_(session_,&info,&tracker_[side]))) tracker_[side] = XR_NULL_HANDLE;
            }
            if (tracker_[side]) ready |= (side ? RightJoint : LeftJoint) | PinchSeen | GraspSeen;
        }
    }

    void write(DroidDeckXrInputV2 &input, DroidDeckXrSkeleton &bones) {
        if (!channel_) return;
        input.session_generation = bones.session_generation = generation_;
        input.origin_epoch = bones.origin_epoch = epoch_;
        input.sample_monotonic_ns = bones.sample_monotonic_ns = xr_monotonic_ns();
        if (usingHands_) input.flags |= DROIDDECK_XR_INPUT_HAND_MODE;
        joints_.write(bones);
        actions_.write(input);
    }

public:
    template<typename Enable> void extensions(bool wanted, Enable enable) {
        supported_ = enable(XR_EXT_HAND_TRACKING_EXTENSION_NAME, wanted);
        aim_ = enable(XR_FB_HAND_TRACKING_AIM_EXTENSION_NAME,supported_);
        optical_ = enable(XR_EXT_HAND_TRACKING_DATA_SOURCE_EXTENSION_NAME,supported_);
    }

    void init(XrInstance instance, XrSystemId id, XrSession session, int &ready) {
        if (!supported_) return;
        XrSystemHandTrackingPropertiesEXT caps{XR_TYPE_SYSTEM_HAND_TRACKING_PROPERTIES_EXT};
        XrSystemProperties props{XR_TYPE_SYSTEM_PROPERTIES,&caps};
        auto fn = [&](const char *name,auto &f) {
            return XR_SUCCEEDED(xrGetInstanceProcAddr(instance,name,reinterpret_cast<PFN_xrVoidFunction *>(&f))) && f;
        };
        if (XR_FAILED(xrGetSystemProperties(instance,id,&props)) || !caps.supportsHandTracking ||
            !fn("xrCreateHandTrackerEXT",create_) || !fn("xrDestroyHandTrackerEXT",destroy_) ||
            !fn("xrLocateHandJointsEXT",locate_)) { supported_ = false; return; }
        session_ = session;
        open(ready);
    }

    void bind(const std::string &dir) {
        if (!supported_) return;
        channel_ = joints_.openWriter(dir + "/" DROIDDECK_XR_SKELETON_FILE) &&
            actions_.openWriter(dir + "/" DROIDDECK_XR_INPUT_V2_FILE);
        generation_ = xr_monotonic_ns();
        neutral();
    }

    bool activeChannel() const { return channel_; }
    bool usingHands() const { return channel_ && usingHands_; }
    void neutral() {
        ++epoch_;
        acquired_ = 0; lastValid_ = 0; usingHands_ = false;
        auto empty = droiddeck_xr_input_v2_neutral(generation_,epoch_);
        DroidDeckXrSkeleton skeleton{};
        write(empty,skeleton);
    }

    void update(XrSpace world, XrTime time, bool focused, int &ready, int &observed, bool test) {
        if (!supported_) return;
        if (!focused) { if (channel_ && (usingHands_ || acquired_)) neutral(); return; }
        if (retry_ <= time) { open(ready); retry_ = time + 5000000000LL; }
        auto input = droiddeck_xr_input_v2_neutral(generation_,epoch_);
        DroidDeckXrSkeleton bones{};
        input.flags = DROIDDECK_XR_INPUT_FOCUSED;
        bool acquired = false;
        for (int i=0;i<2;++i) {
            if (!tracker_[i]) continue;
            XrHandJointsLocateInfoEXT info{XR_TYPE_HAND_JOINTS_LOCATE_INFO_EXT};
            info.baseSpace = world; info.time = time;
            XrHandJointLocationEXT points[XR_HAND_JOINT_COUNT_EXT]{};
            XrHandTrackingAimStateFB aim{XR_TYPE_HAND_TRACKING_AIM_STATE_FB};
            XrHandTrackingDataSourceStateEXT source{XR_TYPE_HAND_TRACKING_DATA_SOURCE_STATE_EXT};
            XrHandJointLocationsEXT locations{XR_TYPE_HAND_JOINT_LOCATIONS_EXT};
            if (optical_) locations.next = &source;
            if (aim_) { aim.next = locations.next; locations.next = &aim; }
            locations.jointCount = XR_HAND_JOINT_COUNT_EXT;
            locations.jointLocations = points;
            if (XR_FAILED(locate_(tracker_[i],&info,&locations)) || !locations.isActive ||
                locations.jointCount != XR_HAND_JOINT_COUNT_EXT) continue;
            if (optical_ && (!source.isActive || source.dataSource != XR_HAND_TRACKING_DATA_SOURCE_UNOBSTRUCTED_EXT)) continue;
            auto &hand = input.hands[i];
            if (!calculateHand(points,aim_ ? &aim : nullptr,hand,bones.joints[i])) {
                hand = {};
                for (auto &joint : bones.joints[i]) joint = {};
                continue;
            }
            acquired = true;
            bones.active[i] = 1;
            observed |= i ? RightJoint : LeftJoint;
            if (hand.pinch >= .70f) observed |= PinchSeen;
            if (hand.grasp >= .70f) observed |= GraspSeen;
        }
        if (test || !channel_) return;
        acquired_ = acquired ? std::min(acquired_+1,3) : 0;
        if (acquired) lastValid_ = time;
        const bool next = acquired_ >= 3 || (usingHands_ && time-lastValid_ <= 350000000LL);
        if (next != usingHands_) {
            usingHands_ = next;
            ++epoch_;
            bones = {};
            input = droiddeck_xr_input_v2_neutral(generation_,epoch_);
        } else if (!usingHands_) {
            bones = {};
            for (auto &hand : input.hands) hand = {};
        }
        write(input,bones);
    }

    void close() {
        neutral();
        actions_.close(); joints_.close(); channel_ = false;
        for (auto &tracker : tracker_) {
            if (tracker) destroy_(tracker);
            tracker = XR_NULL_HANDLE;
        }
    }
};
}
