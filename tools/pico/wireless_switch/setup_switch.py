"""Space Pro first-time setup. Use only on your own headset over an authorized USB cable."""
import hashlib
from pathlib import Path
import re
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE.parent))
from process_budget import Controller, Refused, require

PACKAGE = 'io.github.droiddeckspace.wireless'
PERM = 'android.permission.WRITE_SECURE_SETTINGS'
APK = ROOT / 'Space-Pro-Wireless-Switch-1.0.apk'
USB = ROOT / 'NetworkConsent.jar'
APK_HASH = 'ac01805a279d1a3bda1e8cb62ece55c4a5f37de08e114c2f1bf149e2c4bef51a'
USB_HASH = 'c37218cf6018ca22fd1fd156d4079c834730318c403258bdcbb600f4f0708137'


def verify(file, digest):
    require(file.is_file() and hashlib.sha256(file.read_bytes()).hexdigest() == digest,
            "未找到配套文件或文件校验失败，请重新解压完整工具包。")


def execute(ctl, *args):
    ctl.guard()
    p = subprocess.run([sys.executable, str(ROOT / "tools/droiddeckctl"), *args], env=ctl.env,
                       cwd=ROOT, capture_output=True, timeout=90)
    require(p.returncode == 0, "设备操作失败，请检查 USB 授权与预约。")
    return p.stdout.decode("utf-8", errors="replace").strip()


def installed(ctl):
    result = ctl.shell('pm path ' + PACKAGE + ' || true')
    if not result:
        return False
    require(re.fullmatch(r'package:/data/app/[a-zA-Z0-9~/._+=-]+/io\.github\.droiddeckspace\.wireless-[a-zA-Z0-9~._+=-]+/base.apk', result),
            "已有安装的路径不匹配，未操作。")
    require(ctl.shell('sha256sum ' + result[8:]).startswith(APK_HASH + ' '), "已有同名应用内容不同，已停止。")
    return True


def network(ctl, confirm):
    verify(USB, USB_HASH)
    require(ctl.shell('getprop ro.build.version.sdk') == '36', "此网络设置仅适用于已验证的 Android 16 固件。")
    folder = ctl.shell("mktemp -d /data/local/tmp/switch-consent.XXXXXXXX")
    require(re.fullmatch(r"/data/local/tmp/switch-consent\.[a-zA-Z0-9]{8}", folder))
    dest = folder + "/NetworkConsent.jar"
    try:
        execute(ctl, "adb", "push", str(USB), dest)
        require(ctl.shell("chmod 400 " + dest + " && sha256sum " + dest).startswith(USB_HASH + ' '))
        command = "CLASSPATH=" + dest + " app_process /system/bin NetworkConsent "
        state = execute(ctl, "adb", "shell", command + "status")
        if state == 'LISTENING':
            print("加密调试已在监听，未更改网络信任。")
            return
        require(state == "OFF", "当前 Wi-Fi 或系统接口不可用，请先检查网络。")
        if not confirm:
            print("无线调试已关闭。")
            return
        require(ctl.shell('settings get global adb_wifi_enabled') in ('0', 'null'))
        require(execute(ctl, "adb", "shell", command + "trust-current") == "ALLOWED", "未确认监听，请检查系统开关。")
        require(execute(ctl, "adb", "shell", command + "status") == "LISTENING")
        print("当前接入点已设置为信任，加密调试已开启。")
    finally:
        ctl.shell("rm -f " + dest + " && rmdir " + folder, cleanup=True)


def main():
    print("仅用于自己的 B3110。请连接已授权的 USB 并退出游戏。")
    print("1  安装并授权独立开关（写安全设置的权限范围较大）")
    print("2  信任当前 Wi-Fi 并开启加密调试（仅限可信私人网络）")
    print("3  撤销开关的安全设置写入权限，不改变当前无线调试状态")
    print("4  只检查加密调试监听状态")
    choice = input("输入数字，其他键退出  ").strip()
    if choice not in ('1','2','3','4'):
        return
    if choice == '1':
        verify(APK, APK_HASH)
        if input("允许为此开关授予 WRITE_SECURE_SETTINGS？输入 YES 确认  ") != "YES":
            return
    if choice == '2':
        print("这会持续信任头显当前的 Wi-Fi 接入点，已授权主机可连接。新设备仍需配对。")
        if input("确认是自己的可信网络且不会切换，输入 TRUST  ") != "TRUST":
            return
    ctl = Controller()
    try:
        ctl.claim("Wireless switch")
        serial = ctl.env["ADB_SERIAL"]
        require(re.fullmatch('[a-zA-Z0-9_-]{5,80}', serial) and not serial.startswith("adb-"), "请使用 USB。")
        require(ctl.shell("getprop ro.product.model; getprop ro.adb.secure; settings get global adb_enabled; settings get global development_settings_enabled").splitlines() ==
                ["B3110", "1", "1", "1"], "请检查开发者模式和 USB 授权。")
        if choice in ('2','4'):
            network(ctl, choice == '2')
            return
        if choice == '1' and not installed(ctl):
            require("Success" in execute(ctl, "install", str(APK)))
        require(installed(ctl), "未找到匹配的开关。")
        grant = choice == "1"
        ctl.shell("pm " + ("grant " if grant else "revoke ") + PACKAGE + " " + PERM)
        info = ctl.shell("dumpsys package " + PACKAGE + " | grep -F " + PERM)
        require(PERM in info and (PERM + ": granted=true" in info) == grant)
        print("已授权。请在头显打开「无线调试开关」。" if grant else "已撤销授权。")
    finally:
        ctl.close()


if __name__ == "__main__":
    try:
        main()
    except (OSError, EOFError, Refused, subprocess.SubprocessError) as e:
        raise SystemExit(str(e) if isinstance(e, Refused) else "操作未完成，请检查 Python、ADB 和 USB 连接。")
