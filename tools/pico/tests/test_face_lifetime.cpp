#include "questxr/pico_face_lifetime.h"
#include <cassert>
#include <cstdio>
using ddp::FaceTrackerLifetime;
using Stop=FaceTrackerLifetime::Stop;
int main() {
  auto handle=reinterpret_cast<XrFaceTrackerBD>(uintptr_t(0x100));
  int creations=0,destructions=0,tests=0;
  auto create=[&](XrFaceTrackerBD *out){ ++creations;*out=handle;return XR_SUCCESS;};
  auto destroy=[&](XrFaceTrackerBD in){++destructions;assert(in==handle);return XR_SUCCESS;};
  #define EXPECT(x) do{assert(x);++tests;}while(0)
  FaceTrackerLifetime n;
  EXPECT(n.stop(false,true,destroy)==Stop::None && destructions==0 && !n.canCreate());
  FaceTrackerLifetime live;
  EXPECT(live.create(create) && live.get()==handle);
  EXPECT(!live.create(create) && creations==1);
  EXPECT(live.stop(true,false,destroy)==Stop::Released && destructions==1 && !live.get() && live.canCreate());
  EXPECT(live.create(create) && creations==2);
  EXPECT(live.stop(true,true,destroy)==Stop::Released && destructions==2 && !live.get() && !live.canCreate());
  EXPECT(live.stop(false,true,destroy)==Stop::None && destructions==2);
  EXPECT(!live.create(create) && creations==2);
  FaceTrackerLifetime paused;
  EXPECT(paused.create(create));
  EXPECT(paused.stop(false,false,destroy)==Stop::ParentOwns && !paused.get() && !paused.canCreate());
  EXPECT(paused.stop(true,true,destroy)==Stop::None && destructions==2);
  FaceTrackerLifetime failClose;
  EXPECT(failClose.create(create));
  auto badDestroy=[&](XrFaceTrackerBD in){++destructions;assert(in==handle);return XR_ERROR_RUNTIME_FAILURE;};
  EXPECT(failClose.stop(true,false,badDestroy)==Stop::DestroyFailed && !failClose.get() && !failClose.canCreate());
  EXPECT(failClose.stop(true,true,destroy)==Stop::None && destructions==3);
  FaceTrackerLifetime failCreate;
  auto badCreate=[&](XrFaceTrackerBD *out){*out=handle;return XR_ERROR_RUNTIME_FAILURE;};
  EXPECT(!failCreate.create(badCreate) && !failCreate.get());
  EXPECT(failCreate.stop(true,true,destroy)==Stop::None && destructions==3);
  FaceTrackerLifetime pending;
  auto pendingCreate=[&](XrFaceTrackerBD *out){*out=handle;return XR_SESSION_LOSS_PENDING;};
  EXPECT(!pending.create(pendingCreate) && !pending.get() && !pending.canCreate());
  EXPECT(pending.stop(true,true,destroy)==Stop::None && destructions==3);
  FaceTrackerLifetime noHandle;
  EXPECT(!noHandle.create([](auto *) {return XR_SUCCESS;}) && noHandle.canCreate());
  std::printf("PASS %d face lifetime assertions\n", tests);
}
