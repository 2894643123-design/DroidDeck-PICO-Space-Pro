# 参与 DroidDeck 空间版

欢迎提交代码、文档、翻译和实机兼容性记录。你可以直接 [Fork 仓库](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro/fork)，也可以先[报告游戏问题](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro/issues/new?template=game-compatibility.md)。没有头显也可以修正文档、补单元测试或提供可复现的构建问题。

## 提交 Pull Request

1. 在自己的 Fork 中，从最新的 `main` 新建分支。一次改动尽量只解决一个问题。
2. 写明复现步骤、改动效果和验证范围。只改文档时，核对链接、命令和界面名称即可。
3. 推送到自己的分支，打开[对比页面](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro/compare)，选择跨 Fork 比较。将目标设为本仓库的 `main`，来源设为你的分支。
4. 在 PR 中列出已运行的测试和仍待确认的部分。界面改动请直接附上相关显示模式的截图或短视频，提交前检查画面里有无私人信息。

## 构建与验证

按[本地构建说明](docs/BUILD-PICO.md)准备固定输入和运行时。已准备好运行时后，可以在 Bash 中快速构建调试包，无需连接头显。

```bash
sh tools/quick_deploy.sh --build-only
```

按改动范围选择测试。例如改动子进程控制时，可以运行以下测试。

```bash
./gradlew -PskipRust=true :app:testDebugUnitTest --tests '*PicoProcessBudgetTest'
python3 -m unittest discover -s tools/tests -p 'test_pico_process_budget.py'
```

涉及运行时、预加载库或 SteamVR 驱动时，按构建说明重新准备对应组件。涉及字符串或资源时，运行 `./gradlew :app:lintVitalRelease`。共享设备请先读[预约规则](docs/device-reservations.md)和[设备控制说明](docs/agent-control.md)，测试结束后及时释放设备。

## 怎样报告一款游戏

给出游戏名和 Steam 编号、头显型号、系统版本、DD 和 Proton 版本，以及普通窗口、双手柄大屏或 SteamVR 入口。写清实际到达哪一步，例如已进入标题菜单、进入地图后退出，或仅看到 Steam 显示「运行中」。

若报告帧率，请注明场景、采样时长、游戏渲染比例、头显输出和[统计口径](docs/PICO-VRChat-timing.md)。若报告进程回收，请注明[本次生效的上限](docs/PICO-process-budget.md)，不要只写首页偏好。没有测量的项目可直接写「未测」。

## 公开前检查

- 不要上传 Steam 客户端、游戏文件、私人离线包、存档、订阅地址、签名材料、无线调试密钥、配对码或设备原始日志。诊断信息只保留必要的错误和上下文。
- 截图前收起系统设置和通知，避开昵称、二维码、账号资料，以及眼动、面捕和身体追踪原始数据。
- 保留 [GPL-3.0](LICENSE) 和原作者署名。引入第三方代码、模型或资源时，请说明来源、固定版本和许可证。
