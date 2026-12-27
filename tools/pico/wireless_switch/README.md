# 无线调试开关 1.0

仅用于自己的 PICO Space Pro B3110。当前固件的原生 Wi-Fi 确认窗口可能缺失。授权一次后，在已信任的接入点打开「无线调试开关」，按「开启无线调试」。需要配对时点「打开系统开发者选项」，再点「无线调试」文字。系统开关状态与实际连接端口分开，端口以头显系统页为准。

## 首次使用

1. 在头显启用开发者模式和 USB 调试，连接自己信任的电脑并在头显确认。结束 Steam 会话。电脑需 Python 3.10 以上和 [Android SDK 平台工具](https://developer.android.com/tools/releases/platform-tools?hl=zh-cn)，将 platform-tools 放到工具包根目录或让 adb 可通过 PATH 找到。
2. 解压工具包，Windows 双击根目录 Setup.cmd。其他平台从解压目录执行 `python3 tools/pico/wireless_switch/setup_switch.py`。选 1，确认授权。本工具使用独立签名，仅申请网络状态和安全设置写入权限。后者能修改多种安全设置，只有信任此安装包时才授权。工具只在按键后写入无线调试开关，不申请联网权限、不开后台服务、不更改开发者模式、配对密钥或进程限制。
3. 在已信任 Wi-Fi 下直接从头显开启。若系统确认窗口无法打开，先确认是自家网络。如果无线调试已关，可在电脑重新运行 Setup.cmd，选 2，按提示单独允许当前接入点。此项限 Android 16 的 B3110，经已授权 USB 调用系统调试服务。没有信任其他网络，不开放 5555。请勿在公共网络使用。选 4 可检查调试服务。整个过程不需要把配对码发给任何人。
4. 结束后可在头显关闭无线调试。要撤销工具的写入权限选 3，或卸载这个小应用。撤销权限不会自动关掉已开启的调试，也不删除已信任的网络。换网、重启后开关可能自动关闭。普通 DD 游戏无需安装此工具。

## 开发

独立应用源码在 src。USB 辅助程序单独在 usb，未打入 APK。使用 JDK 17+，Android SDK 35 和 Build Tools 35.0.0，指定 JAVA_HOME、ANDROID_HOME 和私有环境变量 SWITCH_KS_PASS，运行 `python build.py --keystore 私有签名文件 --alias switch --out Space-Pro-Wireless-Switch-1.0.apk --usb NetworkConsent.jar`。自行重建需核实并更新 setup_switch.py 所固定的两个 SHA-256，不能沿用其他签名更新已有安装。源代码和许可证一并提供。
