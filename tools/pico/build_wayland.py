"""Build the complete PICO Wayland compositor against the Android NDK."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tarfile
from tempfile import TemporaryDirectory

from prepare_runtime import ROOT, arm64_library

COMMIT = "1e4b887c535d68d94051a9603026d04f60994e0b"
ARCHIVE = ".work/zerofg-1e4b887.tar.gz"
SHA256 = "a7431054a0e3d9333b984c805c7008fcfe2d5bf156404b5cd5d542498f990f2a"
URL = f"https://codeload.github.com/hy300leosquizz-ctrl/ZeroFG/tar.gz/{COMMIT}"


def extract_zerofg(archive, target):
    if hashlib.sha256(archive.read_bytes()).hexdigest() != SHA256:
        raise ValueError("ZeroFG archive hash mismatch")
    with tarfile.open(archive, "r:gz") as source:
        if source.pax_headers.get("comment") != COMMIT:
            raise ValueError("Unexpected ZeroFG commit")
        for entry in source:
            if entry.isdir():
                continue
            root, _, rel = entry.name.partition("/")
            if (not entry.isfile() or root != f"ZeroFG-{COMMIT}" or not rel or "\\" in rel or ":" in rel
                    or any(part in ("", ".", "..") for part in rel.split("/"))):
                raise ValueError(f"Unexpected ZeroFG entry: {entry.name}")
            path = target / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            payload = source.extractfile(entry).read()
            if not path.is_file() or path.read_bytes() != payload:
                path.write_bytes(payload)


def build(ndk, cmake_bin=None):
    ndk = ndk.resolve()
    suffix = ".exe" if os.name == "nt" else ""
    tools = cmake_bin.resolve() if cmake_bin else ndk.parents[1] / "cmake/3.22.1/bin"
    cmake = tools / ("cmake" + suffix)
    ninja = tools / ("ninja" + suffix)
    if not cmake.is_file() or not ninja.is_file():
        raise FileNotFoundError("Install the SDK's CMake 3.22.1 or pass --cmake-bin")
    strip, = ndk.glob(f"toolchains/llvm/prebuilt/*/bin/llvm-strip{suffix}")
    out = ROOT / "build/pico/wayland"
    zerofg = out / "zerofg-src"
    extract_zerofg(ROOT / ARCHIVE, zerofg)
    subprocess.run([cmake, "-S", ROOT / "app/src/main/cpp", "-B", out, "-G", "Ninja",
                    f"-DCMAKE_MAKE_PROGRAM={ninja.as_posix()}",
                    f"-DCMAKE_TOOLCHAIN_FILE={ndk.as_posix()}/build/cmake/android.toolchain.cmake",
                    "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-26", "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release", "-DDROIDDECK_PICO_WAYLAND_ONLY=ON",
                    "-DFETCHCONTENT_FULLY_DISCONNECTED=ON", f"-DFETCHCONTENT_SOURCE_DIR_ZEROFG={zerofg.as_posix()}",
                    f"-DPython3_EXECUTABLE={Path(sys.executable).as_posix()}"], check=True)
    subprocess.run([cmake, "--build", out, "--target", "droiddeckwayland", "--parallel",
                    os.environ.get("CMAKE_BUILD_PARALLEL_LEVEL", "3")], check=True)
    with TemporaryDirectory(dir=out) as stage:
        library = "libdroiddeckwayland.so"
        stripped = Path(stage) / library
        subprocess.run([strip, "--strip-unneeded", "-o", stripped, out / "waylandcomp" / library], check=True)
        data = arm64_library(stripped)
        if any(name not in data for name in (b"WaylandCompositor_nativeVsync", b"WaylandCompositor_nativeSetPicoSteamVr",
                                            b"WaylandCompositor_gameFrameCount", b"WaylandCompositor_recentFrameIntervalMs",
                                            b"LsfgNative_nativeBuildCache", b"ZeroFG")):
            raise ValueError("Missing Wayland or frame generation support")
        return data
