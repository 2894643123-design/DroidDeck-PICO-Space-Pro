# DroidDeck 空间版 · PICO Space Pro

[0.1.45 玩家使用指南](docs/PICO-0.1.45-Guide.md) · [实机兼容性](#实机兼容性) · [第一次启动](#第一次启动) · [本机配对与自动 64](docs/PICO-process-budget.md) · [本地构建](docs/BUILD-PICO.md) · [参与贡献](CONTRIBUTING.md)

这是 [DroidDeck](https://github.com/Droid-Deck/DroidDeck) 的非官方实验移植，面向 PICO Space Pro。它在 Android 应用内运行 Linux 用户空间，用 Steam 管理游戏，并通过 Proton 尝试运行 Windows 游戏。保留头显原有系统，常规安装和游戏都可在头显上完成，无需电脑、Root 或无线调试。

**本仓库提供源码。** 请按 [PICO 构建与验证](docs/BUILD-PICO.md) 准备固定版本的本地输入。Steam 客户端、SteamVR、VRChat、其他游戏和个人离线包均由使用者自行获取。本项目与 PICO、Valve、VRChat 及网易 UU 无官方合作关系。

## 实机兼容性

当前源码版本为 **0.1.45**。以下记录来自一台 PICO Space Pro（B3110）。每行标明了实际测到的阶段，游戏更新、Proton 版本和头显系统都可能影响结果。

| 游戏与 Steam 编号 | 入口与设置 | 实测结果 |
| --- | --- | --- |
| 饿殍：明末千里行 · `2593370` | 0.1.45，普通窗口，沿用原有 Proton 设置 | **进入中文主菜单**。游戏版本 1.43，画面 1920×1080，能正常退出。未测试读档或后续剧情。 |
| Beat Saber · `620980` | 0.1.44，SteamVR，临时 64 | **启动后退出，尚未确认进入主菜单**。一次触发 SteamVR 图形恢复，另一次降低合成输出后进入 OpenXR 前台，随后退回 SteamVR。 |
| VRChat · `438100` | 前期版本，SteamVR，轻量输出，渲染比例 45%，临时 64 | **进入默认地图**。一次连续 34.35 秒的记录中，应用向 SteamVR 提交了 1,142 帧，约 33.2 帧/秒。多人场景和长时间稳定性仍待验证。[如何读帧率](docs/PICO-VRChat-timing.md) |

**Beat Saber 已知问题**　降低合成输出到 2592×1200 后仍会退出。日志出现过 `vkerror=-4` 和图形同步错误，根因尚未确认。0.1.45 佩戴复测时，头显在启动游戏前报告 [Android 热状态 3 级](https://developer.android.com/reference/android/os/PowerManager#THERMAL_STATUS_SEVERE)，因此提前结束该轮。这个记录无法解释前两次退出。遇到明显发热或系统温度提示，请保存进度、结束 Steam 会话，待设备降温后再试。

**自动 64 的范围**　0.1.45 已验证本机配对后启动 Steam 时从系统默认 32 临时调到 64，完整退出后恢复到 32。它缓解子进程被系统回收的问题，无法保证游戏兼容性或帧率。其他头显需要各自配对。使用系统原值也可以启动。

## 第一次启动

1. 打开「组件安装」。联网安装可选「一键补齐组件和 Steam」。已有离线包时，在「自主导入」里点「选择本地安装包」，直接选择原始 ZIP，也可以从文件管理器分享给空间版。
2. 等校验、解压和应用自动重启完成。检查 Linux、通用 ARM64 Proton 和 Steam 客户端三项状态。全新环境安装双版本 Proton 后，VRChat 一项应显示「已指定 11-14.8」。二合一包只含 Linux 与 x86_64 Proton，还需另行补齐 ARM64 和 Steam。详见[离线包说明](docs/BUILD-PICO.md#离线包)。
3. 先用「普通窗口」完成 Steam 登录和下载。空间版及运行组件的自动更新默认关闭。Steam 客户端和游戏仍可能要求联网或更新。
4. 玩平面游戏时选「双手柄大屏」。体验 PC 版 VRChat 时，先在 Steam 安装原版 VRChat，结束普通窗口的 Steam 会话。回到空间版，点「SteamVR」，再从 Steam 库启动 VRChat 并选择 VR 模式。首次启动 SteamVR 仍需从 Valve 下载约 571 MB 的 ARM64 组件。

## 下载 Steam 客户端

在「组件安装 → 联网安装」选择线路。Space Pro 默认使用「自动择优」，会比较 Steam 默认、Akamai 和 Fastly 三条 HTTPS 线路。安装 Linux 后可点「检测下载线路」查看本次取样速度，每条线路取样 256 KiB。测速不改变选择，不安装客户端。离线导入不测速。

自动模式下，如果某条线路中断，备用线路续传并通过分包校验后，后续分包会优先用这条备用线路。已经在传输的分包不会被中断。下次安装会重新比较线路。手动模式仍优先尝试你选择的线路，失败后也能换线。

短时测速受缓存、网络和并行请求影响，实际下载速度可能不同。三条线路都不可用时，可在当前网络与自己的加速网络分别测试，或使用个人离线包。需要自行准备 ZIP 时可用[个人导入包助手](tools/pico/README-import.md)。

此选项仅控制空间版获取 Steam 客户端安装包的步骤。它不会修改系统 DNS、代理、[Steam 游戏下载地区](https://help.steampowered.com/zh-cn/faqs/view/5ac5-8056-e88f-f3ff)或 Steam 自带更新器。游戏地区可以保留「中国 ‧ 南京」。客户端节点由 CDN 调度，不能保证落在南京。

## 选择显示和输入方式

| 想做什么 | 在哪里操作 |
| --- | --- |
| 逛 Steam 主页，玩平面游戏 | 在「双手柄大屏」里用左摇杆或方向键导航，A 确认，B 返回。游戏获得焦点后切换到虚拟 Xbox 手柄。下方面板提供补键和模式切换。 |
| 登录、下载或多任务 | 「普通窗口」使用系统指针。顶部可以打开补键。退出大屏和结束游戏会话是两个独立操作。 |
| 调节立体深度 | 在「空间与手柄」开启「2D 转 3D」，再进入双手柄大屏。可在下方面板调节深度。单图深度估计可能产生重影，尤其在文字、遮挡边缘和快速移动处。 |
| 单独调试某款游戏 | 结束会话后，在「已安装组件」选择「按游戏选择 Proton」，按名称或 Steam 编号查找。可切回跟随默认值。切换前先确认存档已保存。 |
| 校准 Quest 手柄 | PICO Space Pro 用户可在「空间与手柄 → SteamVR · 手柄对齐」点「PSP 预设」直接保存。已在 SteamVR 中时，同时按住两个摇杆约一秒，松开后在[校准面板](docs/PICO-Quest-alignment.md)选「PSP 预设」，按 A 保存或按 B 取消。左右手可以分开微调。 |
| 检查按键 | 在「空间与手柄」选择「打开手柄自检」。 |

## VR 画面和追踪

- **注视清晰区**在头显合成时保留视线附近的细节。大屏有独立的宽范围选项。SteamVR 可调每眼建议分辨率、注视范围和外围采样尺寸。应用能否采纳分辨率建议取决于渲染路径。
- **VRChat 性能**优先用游戏渲染比例调节。之前的硬件 VRS 只影响头显合成，实测未能确认游戏提交频率提升，已移除该实验功能和专用眼动通道。原有注视清晰区、SteamVR 眼动共享、手部和 OSC 选项独立保留。
- **眼动、表情、手部和身体追踪**按需开启。首次使用按系统提示授权。先用「追踪自检」检查有效数据，再启用需要的数据通道。系统识别到设备后仍需验证当前游戏能否使用它。
- **VRChat 的 OSC**需在游戏内另行开启。相关开关向本机 OSC 端口发送所选数据。若使用腿环，先在 PICO 系统配对、校准，再在 VRChat 内校准全身。向 SteamVR 共享视线及手指关节另有独立开关。接收数据的应用按各自设置处理和分享数据。

## 帧率与稳定性

PICO Space Pro（B3110）未指定选项时，默认使用「1280×1200 + 轻量输出」、VRChat 游戏渲染比例 45% 和「PSP 预设」。之前手动选过的设置继续生效，包括关闭手柄修正和跟随 SteamVR。旧版 VRS 设置不再生效。更高分辨率能改善文字清晰度，也会提高渲染开销。

- 「SteamVR 每眼游戏渲染建议」可以降低游戏请求的像素数。原设置默认保留，部分游戏会自行选择尺寸。B3110 的「1280×1200 + 轻量输出」还会把每眼输出宽高各减半，降低传输和合成负载，文字也会变软。它把本次 SteamVR 的全局渲染比例暂设为 100%，退出后还原。在 SteamVR 内自行更改的值会保留。
- 「VRChat 游戏渲染比例」作用于 VRChat 的 VR 模式。调整后重新启动 SteamVR。「显示 VRChat 提交帧率」默认关闭，打开后会额外运行一个观察程序。测量时同时参考重投影和超时。90 Hz 头显刷新率、游戏提交频率、实际新显示的画面数可能不同。统计方式见[测量说明](docs/PICO-VRChat-timing.md)。
- 「组件安装 → 子进程与稳定性 → SteamVR 精简启动」在 Space Pro 默认开启。从 DD 直接启动 SteamVR 或 VRChat 会使用一个 Xwayland，跳过 Steam 视频采集、内置拼音和额外的启动器调度程序。保留语音、游戏声音和默认的 SteamVR 菜单。想用 Steam 录制、远程畅玩或拼音时可关闭精简启动，并检查「空间与手柄」里的单项设置。更改后需结束整个 Steam 会话再启动。
- Space Pro 首页默认选择「自动 64」。点「配对这台头显」，按[本机配对说明](docs/PICO-process-budget.md)完成一次无线调试授权。之后启动 Steam 时 DD 会核验系统状态，符合条件时临时把全机子进程上限调至 64，保留监控。退出整个 Steam 会话时恢复原值。未配对或未授权时沿用系统值，仍可启动。只在可信 Wi-Fi 上使用调试功能。
- Space Pro 的经典音频输出在 Steam 会话优先请求 48 kHz，减少与 VRChat 的采样率转换。初始化失败时回到原参数。设备调度、负载和输出设备也会影响杂音。

## 联网与兼容性

「网络」提供手机 UU 主机加速配合路由器插件或加速盒的指引。设备识别、可选游戏与连接状态以 UU 端为准。另有[实验性 Mihomo 支持](docs/PICO-Clash-preview.md)，只处理本应用流量，连接需要 Android VPN 授权。请勿分享订阅链接、令牌和网络配置。

游戏兼容性取决于处理器架构、图形接口、显卡驱动、Proton 版本、反作弊支持和可用内存。Steam 主页、安装程序或启动器能显示，只能说明对应步骤成功。报告问题时请提供空间版版本、游戏编号、Proton 版本、显示模式和去除个人信息后的报错。避免附上登录资料、游戏存档、原始追踪数据和含私人信息的截图。

本分支已移除 EA、GOG、Epic 的内置登录凭据，这些商店的登录可能不可用。使用 SteamGridDB 时需自行配置密钥。

## 参与贡献

仓库公开，欢迎直接 [Fork](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro/fork)，从自己的分支向 `main` [提交 Pull Request](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro/compare)。也欢迎[反馈游戏兼容性](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro/issues/new)。可以只贡献一条有复现步骤的实测记录，或修正文档。代码、测试和截图要求见[贡献指南](CONTRIBUTING.md)。

## 来源与授权

- 上游 [DroidDeck 历史版本](https://github.com/Droid-Deck/DroidDeck/tree/4f76bebd72deab5d926300f49c492ab68e75b979) 和[设备控制工具来源](https://github.com/Droid-Deck/DroidDeck/tree/c2753306b7a872e3724db74f8d1c141e4a9479d4/tools)。保留[上游原文及完整致谢](README.upstream.md)和 [GNU GPL 第 3 版](LICENSE)。上游原文中的产品功能和下载说明适用于上游版本。
- 大屏的 ZipDepth 模型来自 [Gilleece/moonlight-android-xr](https://github.com/Gilleece/moonlight-android-xr/tree/c5f4d08ada037f067820322160ed6cac21f7974f)，保留 [Fabio Tosi 的 MIT 许可](app/src/main/assets/licenses/zipdepth_LICENSE.txt)。
- [Valve OpenVR SDK 2.15.6](https://github.com/ValveSoftware/openvr/releases/tag/v2.15.6) 提供 [openvr.h 和 openvr_driver.h](https://github.com/ValveSoftware/openvr/tree/v2.15.6/headers)。仓库保留 [Valve 的许可声明](tools/vr/src/OPENVR_LICENSE)。
- [ZeroFG 固定版本](https://github.com/hy300leosquizz-ctrl/ZeroFG/tree/1e4b887c535d68d94051a9603026d04f60994e0b) 用于构建 Wayland 合成器的插帧支持。另见 [Mihomo、Android JNI 桥及 SnakeYAML](docs/PICO-Clash-preview.md) 的版本、来源与校验值。其他依赖保留各自许可。发布二进制前，请一并核对对应源码、构建材料和第三方声明。
