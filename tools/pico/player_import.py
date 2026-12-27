"""Interactive entry point for personal Space Pro imports."""
from pathlib import Path
import sys
from zipfile import BadZipFile

import offline_bundle
import private_steam

OPTIONS = {
    "1": ("四合一 · Linux、双 Proton 和 Steam，约 2.23 GB", "--fetch-runtime"),
    "2": ("仅 Steam 客户端，约 685 MB", "--client-only"),
    "3": ("三合一 · Linux 和双 Proton，约 1.54 GB", "--runtime-only"),
    "4": ("只测三条 Steam 线路，每条 256 KiB", "--probe"),
}


def main():
    folder = Path(__file__).resolve().parent
    if folder.parts[-2:] == ("tools", "pico") and (folder.parents[1] / "app/build.gradle").is_file():
        folder = folder.parents[1]
    dest = folder / "dist"
    cache = folder / ".work/valve-private"
    print("DroidDeck 空间版 · 个人导入包助手\n")
    print("直接从上游 GitHub 和 Valve 获取文件，已有校验通过的文件自动复用。")
    print("四合一首次运行请预留 7 GB。仅供本人安装，不要公开分享生成的客户端包。")
    print("无需 Steam 密码、验证码或管理员权限。\n")
    for key, (label, _) in OPTIONS.items():
        print(key, label)
    print("0 退出")
    value = input("\n请选择数字并按回车  ").strip()
    if not value or value == "0":
        return
    if value not in OPTIONS:
        raise ValueError("请输入菜单中的数字。")
    choice = OPTIONS[value][1]
    try:
        private_steam.main(["--personal", choice, "--folder", str(dest), "--cache", str(cache)])
    except RuntimeError:
        if choice != "--runtime-only":
            print("若固定版本已更新，可选 3 生成三合一，然后在头显的「组件安装」里联网安装 Steam。")
        raise
    if choice == "--probe":
        print("以上为电脑网络的短时测速，头显会在自己的网络上重新选线。")
        return
    if choice == "--runtime-only":
        output = dest / offline_bundle.TRIPLE
    else:
        name = private_steam.CLIENT if choice == "--client-only" else private_steam.FULL
        output = dest / "PRIVATE" / name
    print(f"\n校验通过，请将此 ZIP 原样复制到头显 Download 目录\n{output}")
    print("打开「组件安装 → 自主导入」，选择 ZIP，等待应用自动重启。")
    if choice == "--runtime-only":
        print("三合一不包含 Steam。重启后可联网补齐，或导入个人 Steam ZIP。")


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, ValueError, BadZipFile, EOFError) as exc:
        sys.exit(f"未完成。请先保留缓存，检查网络和剩余磁盘空间。\n{exc}")
    except KeyboardInterrupt:
        sys.exit("已取消。重新运行时会尝试续传。")
