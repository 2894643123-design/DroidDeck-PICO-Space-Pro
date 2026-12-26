"""Cross-build the Linux ARM64 SteamVR driver with Zig 0.13 and Android's Vulkan headers."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "tools/vr/out/droiddeck/bin/linuxarm64/driver_droiddeck.so"
OBSERVER = "droiddeck-vrc-scene"


def build(zig, ndk, output=OUTPUT):
    headers = list(ndk.glob("toolchains/llvm/prebuilt/*/sysroot/usr/include/vulkan/vulkan_core.h"))
    if len(headers) != 1:
        raise ValueError("Set ANDROID_NDK_HOME to an NDK with Vulkan headers")
    output.parent.mkdir(parents=True, exist_ok=True)
    wayland = "tools/vr/third_party/wayland"
    generated = "app/src/main/cpp/waylandcomp/generated"
    target = ["-target", "aarch64-linux-gnu.2.28", "-fPIC", "-O2", "-I" + wayland]
    with tempfile.TemporaryDirectory(dir=output.parent) as stage:
        work = Path(stage)
        include = headers[0].parents[1]
        for sub in ("vulkan", "vk_video"):
            if (include / sub).is_dir():
                shutil.copytree(include / sub, work / sub)
        commands = [
            ["c++", "-std=c++17", "-fno-exceptions", "-fno-rtti", "-Wall", "-Wextra", "-Werror",
             "-s", "-pie", "tools/vr/src/vrc_scene.cpp", "-ldl", "-o", work / OBSERVER],
            ["cc", "-shared", "-Wl,-soname,libwayland-client.so.0", "tools/vr/src/wayland_client_stub.c",
             "-o", work / "libwayland-client.so"],
            ["cc", "-c", generated + "/xdg-shell-protocol.c", "-o", work / "xdg.o"],
            ["c++", "-std=c++17", "-shared", "-pthread", "-fvisibility=hidden", "-Wl,-z,defs",
             "-I" + str(work), "-I" + generated, "tools/vr/src/driver_droiddeck.cpp",
             "tools/vr/src/presenter.cpp", work / "xdg.o", "-L" + str(work), "-lwayland-client", "-ldl",
             "-o", work / output.name],
        ]
        for compiler, *args in commands:
            subprocess.run([zig, compiler, *target, *args], cwd=ROOT, check=True)
        (work / OBSERVER).replace(output.with_name(OBSERVER))
        (work / output.name).replace(output)
    print("Built", output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--zig", default="zig")
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME", "."))
    build(**vars(parser.parse_args()))
