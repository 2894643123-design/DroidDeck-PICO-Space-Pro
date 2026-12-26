#pragma once
#include "pico_vrcft.h"
#include "pico_hands.h"
#include "pico_face_lifetime.h"
#include <pthread.h>
#include <arpa/inet.h>
#include <sys/socket.h>
#include <unistd.h>

namespace ddp {
class Tracking {
    static constexpr int Focus = 1, Eyes = 2, Face = 4, Body = 8, Extra = 16, Probe = 32, SteamVrEye = 256, LocalVrsEye = 2048;
    static constexpr int Legacy = 1024;
    static constexpr int VrChatVrs = 4096, VrChatGaze = 8192;
    static constexpr int EyeOutputs = Eyes | Focus | SteamVrEye | LocalVrsEye;
    bool vrChatScene_ = false;
    LegacyVrcft legacy_;
    int requested_ = 0, ready_ = 0, observed_ = 0, reported_ = -1;
    bool eyeExt_ = false, faceExt_ = false, bodyExt_ = false;
    int socket_ = -1;
    sockaddr_in address_{};
    XrInstance instance_ = XR_NULL_HANDLE;
    XrSession session_ = XR_NULL_HANDLE;
    XrSystemId system_ = XR_NULL_SYSTEM_ID;
    XrAction eyes_ = XR_NULL_HANDLE;
    XrSpace eyeSpace_ = XR_NULL_HANDLE;
    FaceTrackerLifetime face_;
    bool faceAllowed_ = false;
    pthread_t trackerThread_{};
    XrBodyTrackerBD body_ = XR_NULL_HANDLE;
    XrPosef gaze_{};
    bool validGaze_ = false, trackedGaze_ = false;
    uint32_t joints_ = 0;
    PFN_xrDestroyFaceTrackerBD closeFace_ = nullptr;
    PFN_xrGetFacialSimulationDataBD faceData_ = nullptr;
    PFN_xrDestroyBodyTrackerBD closeBody_ = nullptr;
    PFN_xrLocateBodyJointsBD locate_ = nullptr;
    XrTime nextOsc_ = 0, retry_ = 0;
    jmethodID report_ = nullptr;

    template<typename T> bool function(const char *name, T &address) {
        return XR_SUCCEEDED(xrGetInstanceProcAddr(instance_, name, reinterpret_cast<PFN_xrVoidFunction *>(&address))) && address;
    }

    bool sendPacket(const Osc &packet) const {
        if (localTest()) return false;
        return socket_ >= 0 && sendto(socket_, packet.data.data(), packet.size, MSG_DONTWAIT,
            reinterpret_cast<const sockaddr *>(&address_), sizeof address_) == ssize_t(packet.size);
    }

    bool query(void *next) const {
        XrSystemProperties p{XR_TYPE_SYSTEM_PROPERTIES, next};
        return XR_SUCCEEDED(xrGetSystemProperties(instance_, system_, &p));
    }

    void prepareEyes(XrActionSet actions) {
        XrSystemEyeGazeInteractionPropertiesEXT caps{XR_TYPE_SYSTEM_EYE_GAZE_INTERACTION_PROPERTIES_EXT};
        if (!eyeExt_ || !query(&caps) || !caps.supportsEyeGazeInteraction) return;
        XrActionCreateInfo action{XR_TYPE_ACTION_CREATE_INFO};
        std::strcpy(action.actionName, "pico_gaze");
        std::strcpy(action.localizedActionName, "Eye gaze");
        action.actionType = XR_ACTION_TYPE_POSE_INPUT;
        if (XR_FAILED(xrCreateAction(actions, &action, &eyes_))) return;
        XrActionSuggestedBinding binding{eyes_,XR_NULL_PATH};
        XrInteractionProfileSuggestedBinding suggest{XR_TYPE_INTERACTION_PROFILE_SUGGESTED_BINDING};
        if (XR_FAILED(xrStringToPath(instance_, "/user/eyes_ext/input/gaze_ext/pose", &binding.binding)) ||
            XR_FAILED(xrStringToPath(instance_, "/interaction_profiles/ext/eye_gaze_interaction", &suggest.interactionProfile))) return;
        suggest.countSuggestedBindings = 1; suggest.suggestedBindings = &binding;
        if (XR_FAILED(xrSuggestInteractionProfileBindings(instance_, &suggest))) return;
        XrActionSpaceCreateInfo info{XR_TYPE_ACTION_SPACE_CREATE_INFO};
        info.action = eyes_;
        info.poseInActionSpace.orientation.w = 1;
        if (XR_SUCCEEDED(xrCreateActionSpace(session_, &info, &eyeSpace_))) ready_ |= requested_ & (EyeOutputs | VrChatGaze);
    }

    void openTrackers() {
        if ((faceAllowed_ || localTest()) && faceExt_ && face_.canCreate() && faceData_ && closeFace_) {
            PFN_xrCreateFaceTrackerBD create = nullptr;
            XrFaceTrackerCreateInfoBD info{XR_TYPE_FACE_TRACKER_CREATE_INFO_BD};
            info.mode = XR_FACIAL_SIMULATION_MODE_DEFAULT_BD;
            if (function("xrCreateFaceTrackerBD",create) && face_.create([&](auto *tracker) { return create(session_, &info, tracker); }))
                ready_ |= Face;
        }
        if (bodyExt_ && !body_ && locate_ && closeBody_) {
            PFN_xrCreateBodyTrackerBD create = nullptr;
            if (!function("xrCreateBodyTrackerBD", create)) return;
            XrBodyTrackerCreateInfoBD info{XR_TYPE_BODY_TRACKER_CREATE_INFO_BD};
            if (requested_ & Extra) {
                info.jointSet = XR_BODY_JOINT_SET_FULL_BODY_JOINTS_BD;
                if (XR_SUCCEEDED(create(session_, &info, &body_))) {
                    joints_ = XR_BODY_JOINT_COUNT_BD;
                    ready_ |= Body | Extra;
                    return;
                }
            }
            info.jointSet = XR_BODY_JOINT_SET_BODY_WITHOUT_ARM_BD;
            if (XR_SUCCEEDED(create(session_, &info, &body_))) {
                joints_ = XR_BODY_JOINT_WITHOUT_ARM_COUNT_BD;
                ready_ |= Body;
            }
        }
    }

    bool sendFace(XrTime time) {
        float weights[XR_FACE_EXPRESSION_COUNT_BD]{};
        XrFacialSimulationDataGetInfoBD info{XR_TYPE_FACIAL_SIMULATION_DATA_GET_INFO_BD};
        info.time = time;
        XrFacialSimulationDataBD data{XR_TYPE_FACIAL_SIMULATION_DATA_BD};
        data.faceExpressionWeightCount = XR_FACE_EXPRESSION_COUNT_BD;
        data.faceExpressionWeights = weights;
        if (XR_FAILED(faceData_(face_.get(), &info, &data)) || (!data.isLowerFaceDataValid && !data.isUpperFaceDataValid)) return false;
        if (localTest()) { observed_ |= Face; return true; }
        const bool legacy=(requested_ & Legacy)!=0;
        const auto expressions=faceWeights(weights,data.isUpperFaceDataValid,data.isLowerFaceDataValid,!legacy && (requested_ & Eyes));
        if (legacy) {
            const bool sent=legacy_.face(expressions,data.isUpperFaceDataValid,data.isLowerFaceDataValid,
                [&](const Osc &packet){return sendPacket(packet);});
            if ((requested_ & Eyes) && data.isUpperFaceDataValid && !legacy_.hasLids())
                sendPacket(Osc::scalar("/tracking/eye/EyesClosedAmount",(expressions[8]+expressions[9])/510.f));
            if (sent) observed_|=Face;
        } else if (sendPacket(Osc::face(expressions))) observed_|=Face;
        return data.isLowerFaceDataValid;
    }

    void sendBody(XrSpace world, XrTime time) {
        XrBodyJointLocationBD locations[XR_BODY_JOINT_COUNT_BD]{};
        XrBodyJointsLocateInfoBD info{XR_TYPE_BODY_JOINTS_LOCATE_INFO_BD};
        info.baseSpace = world; info.time = time;
        XrBodyJointLocationsBD output{XR_TYPE_BODY_JOINT_LOCATIONS_BD};
        output.jointLocationCount = joints_; output.jointLocations = locations;
        if (XR_FAILED(locate_(body_, &info, &output))) return;
        constexpr int ids[] = {XR_BODY_JOINT_PELVIS_BD, XR_BODY_JOINT_LEFT_FOOT_BD, XR_BODY_JOINT_RIGHT_FOOT_BD,
            XR_BODY_JOINT_LEFT_KNEE_BD, XR_BODY_JOINT_RIGHT_KNEE_BD, XR_BODY_JOINT_SPINE3_BD,
            XR_BODY_JOINT_LEFT_ELBOW_BD, XR_BODY_JOINT_RIGHT_ELBOW_BD};
        int sent = 0;
        int count = !(requested_ & Extra) ? 3 : (joints_ == XR_BODY_JOINT_COUNT_BD ? 8 : 6);
        for (int i=0; i<count; ++i) {
            auto &joint = locations[ids[i]];
            const auto p = joint.pose.position;
            if (!valid(joint.locationFlags) || !finite(p) || !unitQuaternion(joint.pose.orientation)) continue;
            if (localTest() || (sendPacket(Osc::tracker(i+1, false, {p.x, p.y, -p.z})) &&
                sendPacket(Osc::tracker(i+1, true, unityAngles(joint.pose.orientation))))) sent |= 1 << i;
        }
        if ((sent & 7) == 7) observed_ |= Body;
        if (sent == 255) observed_ |= Extra;
    }

public:
    OpticalHands hands;
    bool localTest() const { return (requested_ & Probe) != 0; }
    bool faceOpen() const { return face_.get() != XR_NULL_HANDLE; }
    void allowFace(bool allowed) {
        if (allowed && !faceAllowed_) retry_ = 0;
        faceAllowed_ = allowed;
    }
    uint32_t maxLayers = 0;
    bool controllers = false, ultra = false;
    bool focusRequested() const { return (requested_ & Focus) != 0; }
    bool gazeValid() const { return validGaze_; }
    bool steamVrEyeReady() const { return (ready_ & SteamVrEye) && !localTest(); }
    bool localVrsEyeReady() const { return (ready_ & LocalVrsEye) && !localTest(); }
    bool steamVrEyeDirection(const XrSpaceLocation &head, XrVector3f &direction, bool &tracked) const {
        if ((!steamVrEyeReady() && !localVrsEyeReady()) || !validGaze_ || !unitQuaternion(head.pose.orientation)) return false;
        direction = rotate(inverse(head.pose.orientation), forward(gaze_.orientation));
        tracked = trackedGaze_ && (head.locationFlags & XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT);
        return finite(direction);
    }
    bool wantFocus() const { return (ready_ & Focus) != 0; }
    bool vrChatVrs() const { return (requested_ & VrChatVrs) != 0; }
    bool vrChatGaze() const { return (requested_ & VrChatGaze) != 0; }
    void setVrChatScene(bool active) { vrChatScene_ = active; }
    const XrPosef *vrChatPoint() const {
        return vrChatScene_ && (ready_ & VrChatGaze) && validGaze_ && trackedGaze_ ? &gaze_ : nullptr;
    }
    const XrPosef *point() const { return validGaze_ && wantFocus() ? &gaze_ : nullptr; }

    void preferences(JNIEnv *env, jclass cls, jobject activity) {
        auto options = env->GetMethodID(cls, "onPicoOptions", "()I");
        report_ = env->GetMethodID(cls, "onPicoCapabilities", "(III)V");
        verifyBridge(env);
        requested_ = env->CallIntMethod(activity,options);
        verifyBridge(env);
        if (requested_ & Legacy) {
            const auto method=env->GetMethodID(cls,"onPicoLegacyVrcftNames","()Ljava/lang/String;");
            verifyBridge(env);
            auto names=static_cast<jstring>(env->CallObjectMethod(activity,method));
            verifyBridge(env);
            if (names) {
                if (const char *text=env->GetStringUTFChars(names,nullptr)) {
                    legacy_.configure(text);
                    env->ReleaseStringUTFChars(names,text);
                }
                env->DeleteLocalRef(names);
                verifyBridge(env);
            }
            __android_log_print(ANDROID_LOG_INFO,"DroidDeckPico","Legacy VRCFT v2: %zu configured expressions",legacy_.size());
        }
    }

    void extensions(const std::vector<XrExtensionProperties> &all, std::vector<const char *> &enabled) {
        auto enable = [&](const char *name, bool wanted) {
            bool supported = std::any_of(all.begin(), all.end(), [&](auto &ext){ return !std::strcmp(name,ext.extensionName); });
            __android_log_print(ANDROID_LOG_INFO, "DroidDeckPico", "%s advertised=%d requested=%d", name, supported, wanted);
            if (supported && wanted) enabled.push_back(name);
            return supported && wanted;
        };
        controllers = enable(XR_BD_CONTROLLER_INTERACTION_EXTENSION_NAME, true);
        ultra = enable(XR_BD_ULTRA_CONTROLLER_INTERACTION_EXTENSION_NAME, true);
        eyeExt_ = enable(XR_EXT_EYE_GAZE_INTERACTION_EXTENSION_NAME, requested_ & (EyeOutputs | VrChatGaze));
        faceExt_ = enable(XR_BD_FACIAL_SIMULATION_EXTENSION_NAME, requested_ & Face);
        bodyExt_ = enable(XR_BD_BODY_TRACKING_EXTENSION_NAME, requested_ & Body);
        hands.extensions(requested_ & (LeftJoint | RightJoint),enable);
        for (const auto &ext : all) {
            const char *name = ext.extensionName;
            if (std::strstr(name,"face") || std::strstr(name,"expression") || std::strstr(name,"pico") ||
                std::strstr(name,"eye_") || std::strstr(name,"controller_interaction"))
                __android_log_print(ANDROID_LOG_INFO, "DroidDeckPico", "Runtime extension %s", name);
        }
    }

    void init(XrInstance instance, XrSystemId system, XrSession session, XrActionSet actions) {
        instance_ = instance; system_ = system; session_ = session; trackerThread_ = pthread_self();
        XrSystemProperties props{XR_TYPE_SYSTEM_PROPERTIES};
        if (XR_SUCCEEDED(xrGetSystemProperties(instance,system,&props))) maxLayers = props.graphicsProperties.maxLayerCount;
        prepareEyes(actions);
        hands.init(instance,system,session,ready_);
        if (!(requested_ & (Eyes | Face | Body))) return;
        if (!localTest()) {
            socket_ = socket(AF_INET, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
            if (socket_ < 0) { ready_ &= ~Eyes; return; }
            address_.sin_family = AF_INET;
            address_.sin_port = htons(9000);
            address_.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        }
        XrSystemBodyTrackingPropertiesBD bodyCaps{XR_TYPE_SYSTEM_BODY_TRACKING_PROPERTIES_BD};
        bodyExt_ = bodyExt_ && query(&bodyCaps) && bodyCaps.supportsBodyTracking &&
            function("xrDestroyBodyTrackerBD", closeBody_) && function("xrLocateBodyJointsBD",locate_);
        XrSystemFacialSimulationPropertiesBD faceCaps{XR_TYPE_SYSTEM_FACIAL_SIMULATION_PROPERTIES_BD};
        faceExt_ = faceExt_ && query(&faceCaps) && faceCaps.supportsFaceTracking &&
            function("xrDestroyFaceTrackerBD", closeFace_) && function("xrGetFacialSimulationDataBD",faceData_);
    }

    void update(XrSpace world, const XrSpaceLocation &head, XrTime time, bool focused) {
        validGaze_ = trackedGaze_ = false;
        hands.update(world,time,focused,ready_,observed_,localTest());
        if (!focused || !requested_) return;
        if (eyeSpace_ && ((requested_ & EyeOutputs) || vrChatScene_)) {
            XrActionStateGetInfo info{XR_TYPE_ACTION_STATE_GET_INFO};
            info.action = eyes_;
            XrActionStatePose active{XR_TYPE_ACTION_STATE_POSE};
            XrSpaceLocation location{XR_TYPE_SPACE_LOCATION};
            if (XR_SUCCEEDED(xrGetActionStatePose(session_, &info, &active)) && active.isActive &&
                XR_SUCCEEDED(xrLocateSpace(eyeSpace_,world,time,&location)) &&
                (location.locationFlags & XR_SPACE_LOCATION_ORIENTATION_VALID_BIT) &&
                unitQuaternion(location.pose.orientation)) {
                gaze_ = location.pose;
                if (!(location.locationFlags & XR_SPACE_LOCATION_POSITION_VALID_BIT)) gaze_.position = head.pose.position;
                validGaze_ = valid(head.locationFlags) && finite(gaze_.position);
                trackedGaze_ = (location.locationFlags & XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT) != 0;
            }
        }
        if ((!localTest() && socket_ < 0) || time < nextOsc_) return;
        nextOsc_ = time + ((requested_ & Legacy) ? 32000000LL : 16000000LL);
        if (time >= retry_) { openTrackers(); retry_ = time + 5000000000LL; }
        if ((ready_ & Eyes) && validGaze_) {
            const auto look=rotate(inverse(head.pose.orientation),forward(gaze_.orientation));
            const bool sent=localTest() || (((requested_ & Legacy) && legacy_.hasGaze()) ?
                legacy_.eyes(look,[&](const Osc &packet){return sendPacket(packet);}) : sendPacket(Osc::eyes(look)));
            if (sent) observed_|=Eyes;
        }
        const bool faceValid=face_.get() && sendFace(time);
        if (requested_ & Legacy) legacy_.active((ready_ & Eyes) && validGaze_,faceValid,
            [&](const Osc &packet){return sendPacket(packet);});
        if (body_) sendBody(world,time);
    }

    void report(JNIEnv *env, jobject activity, bool foveating) {
        if (foveating) observed_ |= Focus;
        const int code = ready_ | (observed_ << 16);
        if (reported_ == code || !report_) return;
        reported_ = code;
        env->CallVoidMethod(activity, report_, requested_, ready_, observed_);
        verifyBridge(env);
    }
    void stopFace(bool active, bool final) {
        if (face_.get() && !pthread_equal(pthread_self(), trackerThread_)) {
            __android_log_print(ANDROID_LOG_ERROR, "DroidDeckPico", "face teardown requested off XR thread");
            return;
        }
        const auto result = face_.stop(active && closeFace_, final, [&](auto tracker) { return closeFace_(tracker); });
        if (result == FaceTrackerLifetime::Stop::None) return;
        ready_ &= ~Face; observed_ &= ~Face;
        if (result == FaceTrackerLifetime::Stop::Released) retry_ = 0;
        __android_log_print(ANDROID_LOG_INFO, "DroidDeckPico", "face teardown result=%d final=%d", int(result), final);
    }

    void close() {
        hands.close();
        stopFace(false, true);
        if (body_) closeBody_(body_);
        if (eyeSpace_) xrDestroySpace(eyeSpace_);
        if (socket_ >= 0) {
            if (requested_ & Legacy) legacy_.active(false,false,[&](const Osc &packet){return sendPacket(packet);});
            ::close(socket_);
        }
    }
};
}
