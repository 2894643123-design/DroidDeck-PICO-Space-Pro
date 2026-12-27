# 在本地构建 DroidDeck 空间版

本文针对 `io.github.droiddeckspace.pico` 的 Android ARM64 调试包。所有命令都从仓库根目录执行，示例使用 Bash 或 Windows 的 Git Bash。初次构建无需头显、Steam 登录、游戏文件或发布签名。安装前请先完成[设备预约](device-reservations.md)。

## 工具和版本

| 工具 | 本分支使用方式 |
| --- | --- |
| JDK 17、Gradle 8.14.3 | 设置 `JAVA_HOME`，优先使用仓库内的 Gradle Wrapper。 |
| Android SDK | 安装 Android 35 平台、Build Tools 35.0.0、CMake 3.22.1（含 Ninja） 和 NDK 27.2.12479018。设备验证还需要 Platform Tools。 |
| Rust、Cargo | 需要 `aarch64-linux-android` 标准库，使用仓库内的 `Cargo.lock`。原生商店库目标为 Android API 26。 |
| Zig 0.13.0 | 为 Linux ARM64 构建 SteamVR 驱动和独立的 VRChat 场景观察程序，使用 Android NDK 中的 Vulkan 头文件。 |
| Git、Python 3.12、Bash | Python 负责校验、预处理和构建调度。Git 必须能读取下述指定提交的对象。 |

Android 构建版本以 [app/build.gradle](../app/build.gradle) 为准。上游 `tools/ci/toolchains.env` 的 NDK 版本与这里不同。设置 `ANDROID_HOME` 指向已安装的 SDK，再执行以下命令。Windows 上若解释器名为 `python`，请将第一行换成 `export PYTHON=python`。

```bash
export PYTHON=python3
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
rustup target add aarch64-linux-android
"$PYTHON" --version
java -version
cargo --version
zig version
```

## 准备固定输入

准备两个**仅用来读取 Git 对象**的仓库。下面的命令用于全新目录。如果已有完整克隆，可以给构建脚本传 `--upstream` 和 `--moonlight` 指定其位置。脚本用 `git show` 读取固定提交，无需切换现有工作区的分支。

```bash
mkdir -p .work
git init -q .work/upstream
git -C .work/upstream fetch --depth=1 https://github.com/Droid-Deck/DroidDeck.git 4f76bebd72deab5d926300f49c492ab68e75b979
git init -q .work/moonlight
git -C .work/moonlight fetch --depth=1 https://github.com/Gilleece/moonlight-android-xr.git c5f4d08ada037f067820322160ed6cac21f7974f
```

从 [DroidDeck-CI 的 main-4f76beb 构建](https://github.com/Droid-Deck/DroidDeck-CI/releases/tag/main-4f76beb) 取得标准版 `DroidDeck-main-4f76beb.apk`，放入 `.work/`。已有副本时，也可传 `--apk` 指定位置。该文件用于提取本地构建需要的库和运行时资源，无需安装。脚本要求 SHA-256 等于以下值。

```text
38be3107adcc49b2d1f56bba95582eff8d938bbbb9db34405c4030175766019c
```

[固定输入列表](../tools/pico/upstream-inputs.json)包含 22 项资产。ZipDepth 模型来自 Moonlight XR，其余资产来自 DroidDeck。除此之外还需五项固定组件。

- [PRoot 和 DirectAudio](../runtime/packs.json) 提供 Linux 用户空间和音频支持。
- [libmihomo-android 和 SnakeYAML](PICO-Clash-preview.md) 用于网络配置。
- [ZeroFG](https://github.com/hy300leosquizz-ctrl/ZeroFG/tree/1e4b887c535d68d94051a9603026d04f60994e0b) 用于重建完整 Wayland 合成器。对应的[上游归档](https://codeload.github.com/hy300leosquizz-ctrl/ZeroFG/tar.gz/1e4b887c535d68d94051a9603026d04f60994e0b)放在 `.work/zerofg-1e4b887.tar.gz`，SHA-256 为 `a7431054a0e3d9333b984c805c7008fcfe2d5bf156404b5cd5d542498f990f2a`。

允许联网准备这五个组件时执行以下命令。

```bash
sh tools/build_local.sh --fetch-components --inputs-only
```

这一步会写入缺失资产并核对各项 SHA-256。也可预先按 [build_local.py](../tools/pico/build_local.py) 指定的路径放置五个组件，再用 `sh tools/build_local.sh --inputs-only` 复核。校验失败时先核对提交、变体、文件大小和下载完整性。若上游已移除旧包，需要同一哈希的本地副本。替换版本时需要同步审查代码、锁定值和兼容性。

## 准备运行时并编译

```bash
sh tools/build_local.sh
sh tools/quick_deploy.sh --build-only
```

1. [运行时脚本](../tools/pico/build_local.py)调用 Cargo 重建去除内置商店凭据的库，再用 [CMake 和 Ninja](../tools/pico/build_wayland.py) 重建 Wayland 合成器及插帧支持。脚本默认从 SDK 的 `cmake/3.22.1/bin` 找到这两个程序，也可以向 `tools/build_local.sh` 传入 `--cmake-bin` 指定工具目录。随后 [Zig 脚本](../tools/pico/build_vr_driver.py)编译 SteamVR 驱动与 `droiddeck-vrc-scene`，构建流程还会验证左右手柄模型。
2. [打包脚本](../tools/pico/prepare_runtime.py)从已验证的基包提取所需资源，替换驱动，加入场景观察程序和 PICO 控制器模型，剔除内嵌的快捷方式 APK，生成 `runtime/android-arm64.zip`、`runtime/linux-assets.zip` 和 `runtime/SHA256SUMS`。清单对应归档内的各项文件及重建的商店库、Wayland 合成器。
3. [快速构建脚本](../tools/pico/quick_deploy.py)调用 Gradle 的 `:app:assembleDebug`，检查 APK 中是否又出现内嵌应用。输出为 `app/build/outputs/apk/debug/app-debug.apk`。`--build-only` 不会访问设备。

日常修改 Kotlin、Compose、由 Gradle 编译的原生源码或 `tools/linuxfs/overlay/` 下的脚本后，只需重复快速构建。修改 Rust 商店库、Wayland 合成器及 JNI 回调、SteamVR 驱动、场景观察程序、控制器资源或固定输入后，重新准备运行时。部分原生库仍从基包取用。调试前请在 CMake 目标、运行时打包脚本和成品 APK 三处确认改动对应的库确实参与构建。

已经准备好 Git 对象、固定输入和全部 Cargo、Gradle 缓存时，可使用下面的离线命令。运行时脚本的 `--offline` 传给 Cargo，并排除 `--fetch-components`。Gradle 需要单独指定 `--offline`。第一次使用 Wrapper 还需要 Gradle 分发包。

```bash
sh tools/build_local.sh --offline
sh tools/quick_deploy.sh --build-only -- --offline
```

Windows 上如需使用已安装的 Gradle，可用 `--gradle` 指定 `gradle.bat` 的位置，放在单独的 `--` 分隔符之前。避免将个人目录、额外的 Gradle 初始化脚本、签名或缓存写入源码。

## 验证

```bash
./gradlew -PskipRust=true :app:testDebugUnitTest --tests '*Pico*Test'
./gradlew -PskipRust=true :app:testReleaseUnitTest --tests '*SteamClientPrefetchTest' --tests '*LinuxNetworkLinkComponentTest' --tests '*GuestNameProtocolTest' --tests '*ProtonDefault*Test'
"$PYTHON" -m unittest discover -s tools/tests -p 'test_pico_game*.py'
"$PYTHON" -m unittest discover -s tools/tests -p 'test_pico_session*.py'
"$PYTHON" -m unittest discover -s tools/tests -p 'test_steamvr_pico*.py'
"$PYTHON" -m unittest discover -s tools/tests -p 'test_steamvr_settings*.py'
"$PYTHON" -m unittest discover -s tools/tests -p 'test_steam_client_route.py'
"$PYTHON" -m unittest discover -s tools/tests -p 'test_steamvr_install.py'
```

以上是有针对性的测试。会话测试需要 Bash。Windows 主机可以把 `DD_TEST_BASH` 指向 Git for Windows 附带的 `bash.exe`，避免意外选择 WSL 启动器。Robolectric 首次执行时还可能下载 Android 测试运行时。修改范围涉及其他模块时请按 [AGENTS.md](../AGENTS.md) 补充对应测试。

客户端线路测试使用模拟的 HTTPS 返回值，不访问 Steam。可用 `PICO_TEST_BASH` 指定 Bash。SteamVR 安装锁测试需要带有 `flock` 的 POSIX 环境。

设备验证请参考[预约说明](device-reservations.md)和[控制工具](agent-control.md)。先构建，设置 `DROIDDECK_PACKAGE`，再列出设备。只选择空闲、已获授权且兼容的头显。按预约说明将返回的 `deviceSerial` 和 `lease` 分别放入当前终端的 `ADB_SERIAL` 和 `DD_LEASE`，不要写入仓库或在日志里展示。

```bash
export DROIDDECK_PACKAGE=io.github.droiddeckspace.pico
"$PYTHON" tools/droiddeckctl devices
```

已持有有效预约后，首次安装用 `"$PYTHON" tools/droiddeckctl install app/build/outputs/apk/debug/app-debug.apk`。后续迭代可用 `sh tools/quick_deploy.sh`，它会检查设备上的会话是否空闲。覆盖升级需要签名一致，应保留原有调试密钥。遇到签名冲突先核实签名和包名，不要清除应用数据。验证结束后立即执行 `"$PYTHON" tools/droiddeckctl release`。若收到交接请求，完成当前操作后立即释放。

建议分开验证普通窗口 → 双手柄大屏 → 返回原窗口、Steam 主页导航、实际游戏画面和 SteamVR 退出。

### Space Pro 首次安装和客户端线路

1. 在无历史数据的 B3110 测试包里，检查「空间与手柄」中的 PSP 预设、45% 和轻量输出。验证应用不会代替用户同意眼动、面捕或手部授权。
2. 导入 Linux 与双版本 Proton 的三合一包。自动重开后，确认「VRChat · x86_64」已指定 11-14.8，Steam 仍然待安装。
3. 首次打开 Steam **之前**，在「组件安装 → 联网安装」点「检测下载线路」。确认普通 Android 网络下能拿到 Steam 的 ARM64 清单和至少一个完整的 256 KiB 范围样本，测速前后线路选择和安装状态一致。重新启动过 Steam 的环境可能已具备名称解析服务，无法覆盖这次冷启动检查。
4. 选择联网安装或导入自己的客户端 ZIP。联网时确认已下载的 MB 数随数据增长，网络失败后能继续。离线时检查 34 个分包的解压进度。不要将源码仓库或应用商店用作 Steam 客户端分发渠道。
5. 应用重开后，选择「普通窗口」。检查 Steam 登录界面和首帧，再结束会话。未获许可时勿登录，也不要上传登录画面、二维码或诊断日志。

### Space Pro 子进程上限与无线调试

1. 在未配对的 B3110 确认首页显示「自动 64 · 尚未配对」。检查普通窗口仍可启动，未更改全机设置。确认[头显配对和恢复步骤](PICO-process-budget.md)与实机相符。调试开关、系统网络授权和 DD 本机配对需分别验证。
2. 只在已获机主许可的环境验证自动 64。读取原始配置、监控开关及实际值，选择自动模式。进入普通窗口、大屏或 SteamVR，确认启动时核验 64，在会话内切换显示方式时没有重复写入。完整退出后核对实际值及原始配置。另测「系统原值」和「仅下次 64」。
3. 用单元测试模拟写入失败、外部更改、掉线和冷启动恢复。不要在个人设备上为制造故障而中断用户游戏。禁止提交任何配对码、密钥、账号信息或个人实机录像。

### Space Pro 精简启动、VRChat 和音频的验收

1. 在 B3110 上确认系统原值和实际子进程上限，保留监控。直接从 DD 冷启动 SteamVR，核对单个 Xwayland、默认菜单、监视器、语音设备和声音输出。确认未启动视频采集、Steam 内置拼音、额外的启动器调度程序及默认关闭的帧率观察程序。
2. 在同一会话从 Steam 启动 VRChat 的 VR 模式，核对当前进程与新生成的场景和纹理记录。区分系统活跃应用子进程、属于 DD 的记录和退出后的僵尸记录。检查系统清理事件与日志时段。验证游戏退出后菜单、手柄和退出功能仍可用。首屏验证不涵盖多人房间和长时间使用。
3. 关闭精简开关，结束会话并用普通窗口和双手柄大屏分别启动。确认手动单项设置没有被覆盖。在经典音频路径核对实际创建的输出与游戏输入采样率、缓冲和重采样状态。采样率相同无法单独证明听感改善。
4. 需要额外计时时，按[测量说明](PICO-VRChat-timing.md)独立开启。[观察程序](../tools/vr/src/vrc_scene.cpp)使用 [OpenVR SDK 2.15.6](https://github.com/ValveSoftware/openvr/tree/v2.15.6/headers) 的后台接口和已安装 SteamVR 的 `libopenvr_api.so`。头文件许可见 [OPENVR_LICENSE](../tools/vr/src/OPENVR_LICENSE)。默认运行不依赖该程序。旧的合成 VRS 实验和额外眼动通道已移除。

## 离线包

这些包供应用首次配置或补齐运行组件，与上面的编译输入分开。将需要的原包放在 `dist/`，保留原始文件名和内容。

| 文件 | 来源 | 用途 |
| --- | --- | --- |
| `ubuntu-r1-rc7.tar.zst` | [DroidDeck-Components](https://github.com/Droid-Deck/DroidDeck-Components/releases/tag/ubuntu-r1-rc7) | Linux 用户空间 |
| `DroidDeck-Proton-11-14.8-x86_64.tar.gz` | [DroidDeck-Proton 11-14.8](https://github.com/Droid-Deck/DroidDeck-Proton/releases/tag/DroidDeck-Proton-11-14.8) | VRChat 对应的 x86_64 版本 |
| `DroidDeck-Proton-11-19.5-aarch64.tar.gz` | [DroidDeck-Proton 11-19.5](https://github.com/Droid-Deck/DroidDeck-Proton/releases/tag/DroidDeck-Proton-11-19.5) | 通用 ARM64 版本 |

```bash
"$PYTHON" tools/pico/offline_bundle.py dist
"$PYTHON" tools/pico/offline_bundle.py dist --full
```

第一条使用表格前两项，第二条使用全部三项。[合包脚本](../tools/pico/offline_bundle.py)会核对大小和哈希，按原样写入 ZIP，读回验证，并输出 `.sha256`。无需预先解压。应用只接受指定原包和配套布局，任意目录备份、改过文件的压缩包或额外嵌套的压缩包会被拒绝。全新安装时将指定的 x86_64 版本用于 VRChat，可使用「恢复 VRChat 原有设置」撤回。已有 Steam 环境或个人配置时优先保留原选择。

头显可自行联网安装。仅在需要自己制作离线包时才需要下列主机工具。Windows 可使用[个人导入包助手](../tools/pico/README-import.md)。如需为本人准备 Steam 客户端缓存，确认有权使用后，可在安装了 curl 的主机上执行下面的命令。

```bash
"$PYTHON" tools/pico/private_steam.py --personal
```

[个人缓存脚本](../tools/pico/private_steam.py)从 Valve 获取锁定的 Linux ARM64 客户端清单及分片，默认使用 `.work/valve-private/` 作缓存，在 `dist/PRIVATE/` 生成个人 Steam ZIP 和四合一 ZIP。可在 `--personal` 后按需添加一个模式参数。下表前 3 项均可另加 `--offline`，仅使用已核验的本地文件，缺少输入会停止。

| 参数 | 作用 |
| --- | --- |
| `--fetch-runtime` | 从 GitHub 获取缺少的指定原包，生成个人四合一 |
| `--client-only` | 只生成个人客户端 ZIP，无需 Linux 和 Proton 原包 |
| `--runtime-only` | 只生成 Linux 与双 Proton 三合一，不获取 Steam |
| `--probe` | 自动线路下比较三个 256 KiB 样本，不生成安装包 |

清单版本变化或校验失败时脚本会停止。登录、游戏授权和必要更新仍依赖相应在线服务。

**个人 Steam 包、通用构建产物及运行缓存均留在本地。** 公开源代码时请排除 `.work/`、`dist/`、签名密钥、网络订阅、应用数据、调试日志和未经授权的实机素材。二进制分发需另行核对各组件的许可、对应源码和构建材料。
