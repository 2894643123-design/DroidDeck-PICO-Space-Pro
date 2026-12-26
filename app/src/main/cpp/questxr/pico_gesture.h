#pragma once
#include "pico_math.h"
#include "xr_skeleton.h"

namespace ddp {
constexpr int LeftJoint = 64, RightJoint = 128, PinchSeen = 256, GraspSeen = 512;

inline float length3(XrVector3f v) {
    return std::sqrt(v.x * v.x + v.y * v.y + v.z * v.z);
}

inline DroidDeckXrPoseV2 trackedPose(const XrPosef &p, XrSpaceLocationFlags flags) {
    return {{p.position.x,p.position.y,p.position.z},
            {p.orientation.x,p.orientation.y,p.orientation.z,p.orientation.w}, uint32_t(flags & 15)};
}

inline bool calculateHand(const XrHandJointLocationEXT *points, const XrHandTrackingAimStateFB *aim,
                          DroidDeckXrHandInputV2 &input, DroidDeckXrPoseV2 (&out)[26]) {
    static_assert(XR_HAND_JOINT_COUNT_EXT == 26);
    using namespace droiddeck::xr;
    if (aim && (aim->status & XR_HAND_TRACKING_AIM_SYSTEM_GESTURE_BIT_FB)) return false;
    for (int i=0;i<26;++i) {
        out[i] = trackedPose(points[i].pose,points[i].locationFlags);
        if (!poseValid(out[i])) return false;
    }
    if (!poseTracked(out[XR_HAND_JOINT_PALM_EXT]) || !poseTracked(out[XR_HAND_JOINT_WRIST_EXT])) return false;
    auto point = [&](int i) { return points[i].pose.position; };
    auto distance = [&](int a, int b) { return length3(minus(point(a),point(b))); };
    const float span = distance(XR_HAND_JOINT_INDEX_PROXIMAL_EXT,XR_HAND_JOINT_LITTLE_PROXIMAL_EXT);
    if (span < .024f || span > .135f) return false;
    input = {};
    input.source = DROIDDECK_XR_SOURCE_RUNTIME_ACTION;
    input.grip = out[XR_HAND_JOINT_PALM_EXT];
    input.aim = input.grip;
    input.pinch = std::clamp((.68f-distance(XR_HAND_JOINT_THUMB_TIP_EXT,XR_HAND_JOINT_INDEX_TIP_EXT)/span)/.43f,0.f,1.f);
    if (aim && (aim->status & XR_HAND_TRACKING_AIM_VALID_BIT_FB)) {
        auto pose = trackedPose(aim->aimPose,input.grip.flags);
        if (poseValid(pose)) input.aim = pose;
        if (std::isfinite(aim->pinchStrengthIndex)) input.pinch = std::clamp(aim->pinchStrengthIndex,0.f,1.f);
    }
    for (int tip : {XR_HAND_JOINT_MIDDLE_TIP_EXT,XR_HAND_JOINT_RING_TIP_EXT,XR_HAND_JOINT_LITTLE_TIP_EXT}) {
        const float extended = distance(tip-3,tip-2) + distance(tip-2,tip-1) + distance(tip-1,tip);
        if (extended < .018f || extended > .16f) return false;
        input.grasp += std::clamp((.90f-distance(tip,tip-3)/extended)/.42f,0.f,1.f)/3.f;
    }
    input.ready_bits = input.capability_bits = DROIDDECK_XR_PINCH | DROIDDECK_XR_GRASP;
    input.status_bits = DROIDDECK_XR_GRIP_ACTIVE | DROIDDECK_XR_AIM_ACTIVE |
                        DROIDDECK_XR_PINCH_ACTIVE | DROIDDECK_XR_GRASP_ACTIVE;
    return true;
}
}
