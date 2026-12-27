# Space Pro 个人导入包助手

在电脑上生成能由 DroidDeck 空间版读取的 ZIP。工具只含开源脚本和说明。首次获取时从 Valve 及 Droid-Deck 在 GitHub 的发布页下载，完成后逐项校验 SHA-256 并回读 ZIP。无需 Root、Steam 密码、验证码或管理员权限。

## Windows

1. 安装 Python 3.10 或更新版本并准备 curl。把工具 ZIP 完整解压到可写目录。首次制作四合一请预留 7 GB。
2. 双击「Space-Pro-Import.cmd」，按数字选择，再按回车。macOS 和 Linux 可在解压目录执行 `python3 player_import.py`。
3. 把助手提示的组件 ZIP 原样复制到头显 Download 目录。不要再解压里面的文件，也不要导入工具 ZIP。
4. 在空间版打开「组件安装 → 自主导入」，选择组件 ZIP，等待校验、安装和应用自动重启。

| 数字 | 内容 | 使用情况 |
| --- | --- | --- |
| 1 | 个人四合一，约 2.23 GB | 新机安装 Linux、通用 ARM64 Proton、VRChat 对应的 x86_64 Proton 和个人 Steam 客户端。 |
| 2 | 个人 Steam 单包，约 685 MB | 已安装 Linux 和 Proton，只缺 Steam。 |
| 3 | 三合一，约 1.54 GB | 从 GitHub 获取 Linux 和两种 Proton。若 Valve 已更新清单，可先导入此包，再在头显联网安装 Steam。 |
| 4 | 电脑测速 | 每条 Steam 线路取样 256 KiB，不下载完整分包。 |

## 下载中断

在同一目录重新选择相同操作。保留 `.work` 和 `dist` 里的缓存及未完成文件。客户端最多并行获取四个分包，先处理体积大的分包。测速默认优先完整 HTTP 206 响应中速度最高的线路。备用线路上的分包完成并通过校验后，新任务可沿用这条线路。测速不改系统或 Steam 游戏下载地区。游戏可以保留「中国 ‧ 南京」，客户端无法保证连接到南京。

固定版本为 1793740892，共 34 个分包。若清单或原包更新，工具会停止。不要手改校验值。遇到同名文件校验失败时先核对原文件，必要时改用新的空目录。个人包保存在 `dist/PRIVATE`，不要公开上传该目录、缓存、账号或游戏文件。Steam 登录、购买授权和必要更新仍需要相应的在线服务。SteamVR 首次使用需另行安装。

[项目源码和许可](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro) · [构建与离线说明](https://github.com/2894643123-design/DroidDeck-PICO-Space-Pro/blob/main/docs/BUILD-PICO.md)
