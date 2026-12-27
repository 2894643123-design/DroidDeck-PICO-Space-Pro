# B3110 的临时子进程上限

安卓会限制应用派生的子进程。DroidDeck 在同一个会话中可能同时运行 Steam 网页进程、Wine、SteamVR 和游戏。若系统日志出现 `Trimming phantom processes`，并且涉及当前游戏或 Steam，可以试一次「临时 64」。此项不能解决所有闪退，也不增加 GPU 算力。

**默认沿用系统设置。** 临时值会影响头显上的所有应用，期间可能增加内存压力和耗电。只在能读回原始配置为未设置或 32、系统实际采用 32 且进程监控没有关闭时才允许切换。工具保留监控，无需 Root。请选择一种方式操作和恢复。

## 头显操作

1. 结束 Steam 会话，等安装任务完成。进入「管理组件与更新 → 子进程与稳定性」，选择「临时 64」。
2. 需要头显支持本机无线调试。按弹窗输入连接端口，首次连接按系统提示在本机配对。配对码仅在自己的设备上使用，不要发给他人。没有无线调试入口时可选下面的 USB 方式。
3. 显示「下次 Steam 临时 64」表示核验成功，启动下一次 Steam 会话时才尝试切换。启动前可选「系统原值」取消。
4. 结束整个 Steam 会话后检查状态。若显示「待恢复原值」，重新连接本机无线调试，点击「连接并恢复原值」。确认恢复前请保留应用和数据。

## 从电脑通过 USB 操作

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
