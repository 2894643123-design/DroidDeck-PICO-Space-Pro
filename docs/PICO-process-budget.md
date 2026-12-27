# Space Pro 精简启动与子进程诊断

## 在头显上直接玩

1. 用「普通窗口」登录 Steam，安装要玩的游戏。下载完成后在空间版结束 Steam 会话。
2. B3110 默认启用「组件安装 → 子进程与稳定性 → SteamVR 精简启动」。保持系统原值，回首页点「SteamVR」。等 SteamVR 菜单就绪，再在 Steam 库启动 VRChat，选虚拟现实模式。无需电脑、Root 或无线调试。
3. 从 DD 直接启动 SteamVR 或 VRChat 才会应用精简设置。VRChat 快捷入口本身不保证选择 VR 模式。普通窗口或大屏运行中途切换到 VR 不会重建已启动的显示和声音服务。
4. 想恢复 Steam 录制、远程畅玩、内置拼音，或遇到焦点、显示问题，可关闭精简启动，再检查「空间与手柄 → Steam Linux 精简」里独立的单个 Xwayland、视频采集开关。完整退出 Steam 后重开。

精简启动只影响这一轮 DD 会话。它用一个 Xwayland，省掉 Steam 的画面采集服务、内置拼音助手和额外的启动器调度程序。语音、普通游戏声音、SteamVR 监视器和默认仪表板保留。打开 VRChat 提交帧率统计时，会增加一个观察程序，日常使用可保持关闭。

Android 的[进程管理逻辑](https://android.googlesource.com/platform/frameworks/base/+/master/services/core/java/com/android/server/am/PhantomProcessList.java)按全机活跃应用子进程计数。Linux 的进程列表、Android 跟踪的应用子进程以及每个进程的线程数含义不同。其他应用也会占用名额。一次进程快照不能证明整个启动过程都没有超限。请同时检查系统是否记录了 `Trimming phantom processes`，以及被清理的服务和当时的游戏状态。

## 高级诊断

常规使用可跳过本节。系统无线调试变灰、打开后立刻关闭或者无法弹出授权窗口时，请保留系统原值。DD 的精简启动无需配对，也不会自行改变系统配置。若系统日志确认正在清理 Steam 或游戏，可在支持配对的系统上尝试一次「临时 64」。这项对照无法修复 GPU、网络或游戏兼容性问题。

**默认沿用系统设置。** 临时值会影响头显上的所有应用，期间可能增加内存压力和耗电。只在能读回原始配置为未设置或 32、系统实际采用 32 且进程监控没有关闭时才允许切换。工具保留监控，无需 Root。请选择一种方式操作和恢复。

## 头显操作

1. 结束 Steam 会话，等安装任务完成。进入「管理组件与更新 → 子进程与稳定性」，展开「高级诊断 · 临时调整上限」，选择「临时 64」。
2. 需要头显支持本机无线调试。按弹窗输入连接端口，首次连接按系统提示在本机配对。配对码仅在自己的设备上使用，不要发给他人。无法配对时可返回精简启动。
3. 显示「下次 Steam 临时 64」表示核验成功，启动下一次 Steam 会话时才尝试切换。启动前可选「系统原值」取消。
4. 结束整个 Steam 会话后检查状态。若显示「待恢复原值」，重新连接本机无线调试，点击「连接并恢复原值」。确认恢复前请保留应用和数据。

## 已有 USB 诊断环境时的可选对照与恢复

准备好 Python、Android 平台工具和本仓库的 [DroidDeck 控制工具](agent-control.md)，连接已授权的 B3110。脚本使用[预约机制](device-reservations.md)，拒绝接管其他人的会话。请在仓库根目录运行。

```sh
python tools/pico/process_budget.py status
python tools/pico/process_budget.py next-session
```

收到「已核验上限为 64」后，三分钟内从头显启动 Steam。保持终端打开并连接 USB。正常退出 Steam 后，脚本会恢复并核验原值。未启动会话自动超时，按 Ctrl+C 也会尝试恢复。断线或电脑关机后，重新连接同一台头显，在原电脑、原用户下执行以下命令。

```sh
python tools/pico/process_budget.py restore
python tools/pico/process_budget.py status
```

USB 恢复记录保存在当前用户的 `~/.droiddeck/pico-budget`。它和应用内部的恢复记录相互独立。原本未设置的设备恢复时会删除临时配置，原本显式指定 32 的设备则写回 32。若外部操作把 64 改成其他值，工具保留该值。重连后看到“配置 null，有效上限 32，监控正常，无本机恢复记录”即表示原来使用系统默认值的设备已恢复。
