#include "pico_focus.h"
#include "pico_stage.h"
#include "pico_gesture.h"
#include "pico_osc.h"
#include <cassert>
#include <cstdio>
#include <limits>

using namespace ddp;
static bool nearValue(float x, float y) { return std::abs(x-y) < .0001f; }

static void viewChecks() {
    Panel panel;
    XrPosef gaze{{0,0,0,1},{0,1.6f,0}};
    auto center = panel.hit(gaze);
    assert(nearValue(center.x,.5f) && nearValue(center.y,.5f));
    auto big = Crop::forScreen(panel,gaze,72);
    assert(nearValue(big.w,.72f) && nearValue(big.h,.78f));
    assert(nearValue(big.subPanel(panel).pose.position.x,0));
    XrView view{XR_TYPE_VIEW};
    view.pose = gaze;
    view.fov = {-.8f,.8f,.8f,-.8f};
    auto vr = Crop::forEye(view,gaze);
    assert(vr.enabled() && nearValue(vr.w,.44f) && big.w > vr.w);
    const auto fov = vr.subFov(view.fov);
    assert(nearValue(fov.angleLeft,-fov.angleRight));
    assert(vr.pixels(2048,2048).width == 901);
    gaze.orientation = {0,1,0,0};
    assert(!Crop::forEye(view,gaze).enabled());
    assert(!Crop::forScreen(panel,gaze,82).enabled());
    assert(!Crop::at(NAN,.4f,.2f,.2f).enabled());
    assert(nearValue(Crop::at(1,0,.72f,.78f).x,.28f));
}

static void cinemaChecks() {
    CinemaStage stage;
    XrSpaceLocation head{XR_TYPE_SPACE_LOCATION};
    head.locationFlags = XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_VALID_BIT;
    head.pose = {{0,0,0,1},{0,1.4f,0}};
    stage.update(1,false,head);
    assert(!stage.visible);
    stage.update(2,true,head);
    assert(stage.visible && !stage.settled);
    head.pose.orientation = {0,-.70710678f,0,.70710678f};
    stage.update(400000003,true,head);
    assert(stage.settled);
    Panel screen, bar;
    stage.layout(screen,bar,1,16.f/9,1728.f/428);
    assert(nearValue(screen.pose.position.x,2.f) && nearValue(screen.pose.position.z,0));
    assert(nearValue(screen.pose.position.y + screen.size.height*.5f - 1.4f,
        1.4f - (bar.pose.position.y-bar.size.height*.5f)));
    assert(screen.size.width < 2.4f && screen.hit(head.pose).x > .49f);
    head.pose.orientation = {.38268343f,0,0,.92387953f};
    stage.update(500000000,true,head);
    stage.layout(screen,bar,1,16.f/9,1728.f/428);
    assert(nearValue(screen.pose.position.x,2.f));
    stage.update(600000000,true,head,true);
    stage.layout(screen,bar,1,16.f/9,1728.f/428);
    assert(nearValue(screen.hit(head.pose).x,.5f));
    assert(bar.pose.position.z < screen.pose.position.z);
    DepthRefresh refresh;
    refresh.change(10);
    assert(refresh.needed && !refresh.validMap(0));
    refresh.needed = false;
    assert(refresh.validMap(17));
    refresh.change(400000020);
    assert(refresh.needed && !refresh.validMap(17));
    assert(refresh.validMap(400000021));
    refresh.reset();
    assert(refresh.needed);
}

static void oscChecks() {
    float values[52]{};
    values[12] = 1.1f; values[5] = std::nanf(""); values[15] = .5f; values[51] = .9f;
    auto gated = faceWeights(values,true,false,false);
    assert(!gated[0] && gated[8] == 255 && !gated[9] && !gated[86]);
    auto complete = faceWeights(values,true,true,true);
    assert(complete[0] == 128 && complete[86] == 230);
    auto face = Osc::face(complete);
    assert(face.size == 132 && face.data[27] == 102 && face.data[28] == 128 && face.data[131] == 0);
    auto eye = Osc::eyes({0,0,-1});
    assert(eye.size == 44 && !std::strcmp((char*)eye.data.data(),"/tracking/eye/CenterPitchYaw"));
    auto feet = Osc::tracker(2,false,{1,0,-1});
    assert(feet.size % 4 == 0 && feet.data[feet.size-12] == 0x3f && feet.data[feet.size-11] == 0x80);
    assert(!std::strcmp((char*)feet.data.data(),"/tracking/trackers/2/position"));
    auto angles = unityAngles({0,.70710678f,0,.70710678f});
    assert(nearValue(angles.y,-90.f));
}

static void handChecks() {
    using namespace droiddeck::xr;
    XrHandJointLocationEXT points[26]{};
    for (auto &point : points) {
        point.locationFlags = 15;
        point.pose.orientation.w = 1;
    }
    for (int i=0;i<4;++i)
        for (int j=0;j<4;++j) points[7+i*5+j].pose.position = {.02f*i,0,-.02f*(j+1)};
    points[XR_HAND_JOINT_THUMB_TIP_EXT].pose.position = {-.06f,0,-.02f};
    auto frame = droiddeck_xr_input_v2_neutral(11,7);
    DroidDeckXrSkeleton bones{};
    auto &left = frame.hands[0];
    assert(calculateHand(points,nullptr,left,bones.joints[0]));
    assert(left.pinch == 0 && left.grasp == 0);
    bones.session_generation = 11; bones.origin_epoch = 7; bones.active[0] = 1;
    frame.sample_monotonic_ns = bones.sample_monotonic_ns = 3000;
    frame.flags = DROIDDECK_XR_INPUT_HAND_MODE | DROIDDECK_XR_INPUT_FOCUSED;
    assert(skeletonFresh(bones,frame,0,4000));
    assert(!skeletonFresh(bones,frame,1,4000));
    assert(!skeletonFresh(bones,frame,0,100004000));
    SteamVrHandBridge bridge;
    assert(!bridge.update(frame,0,4000).active);
    assert(bridge.update(frame,0,4000).active);
    points[5].pose.position = points[10].pose.position;
    for (int tip : {15,20,25}) {
        points[tip-1].pose.position = points[tip-2].pose.position;
        points[tip-1].pose.position.y = .02f;
        points[tip].pose.position = points[tip-3].pose.position;
        points[tip].pose.position.y = .01f;
    }
    assert(calculateHand(points,nullptr,left,bones.joints[0]));
    auto closed = bridge.update(frame,0,4000);
    assert(closed.triggerDown && closed.graspDown);
    frame.flags = 0;
    assert(!bridge.update(frame,0,4000).triggerDown && !skeletonFresh(bones,frame,0,4000));
    XrHandTrackingAimStateFB system{XR_TYPE_HAND_TRACKING_AIM_STATE_FB};
    system.status = XR_HAND_TRACKING_AIM_SYSTEM_GESTURE_BIT_FB;
    assert(!calculateHand(points,&system,left,bones.joints[0]));
    points[5].pose.position.x = NAN;
    assert(!calculateHand(points,nullptr,left,bones.joints[0]));
}

int main() {
    viewChecks();
    cinemaChecks();
    oscChecks();
    handChecks();
    std::puts("PASS: focused cinema, tilted recenter, static depth refresh, gaze, OSC, hands, SteamVR skeleton/trigger release");
}
