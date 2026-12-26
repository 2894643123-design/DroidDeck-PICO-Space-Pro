"""Populate a PICO source checkout from pinned local inputs and rebuild its native components."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import NamedTemporaryFile
from urllib.request import urlopen

import build_vr_driver
import build_wayland
from prepare_runtime import APK_SHA256, ROOT, arm64_library, prepare

DROIDDECK = "4f76bebd72deab5d926300f49c492ab68e75b979"
MOONLIGHT = "c5f4d08ada037f067820322160ed6cac21f7974f"
PINS = ROOT / "tools/pico/upstream-inputs.json"
APK = ROOT / ".work/DroidDeck-main-4f76beb.apk"
NETWORK_INPUTS = {
    build_wayland.ARCHIVE: (build_wayland.SHA256, build_wayland.URL),
    ".work/clash-lib-v0.3.22/libmihomo-android-v0.3.22.aar": (
        "f283d6e79a329a53e65f3cfafe78df6cf52129e0e366689b8a194e18ed2f627c",
        "https://github.com/oviron/libmihomo-android/releases/download/v0.3.22/libmihomo-android-v0.3.22.aar"),
    ".work/clash-candidate/snakeyaml-2.6.jar": (
        "c8f7a98e7394adda02f6317249710e4d1b4c7a25aa8c7eace0c2eea52eb8bf85",
        "https://repo.maven.apache.org/maven2/org/yaml/snakeyaml/2.6/snakeyaml-2.6.jar"),
}


def verify(data, expected, label):
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f"SHA-256 mismatch: {label}")


def save(path, data):
    path.parent.mkdir(exist_ok=True, parents=True)
    with NamedTemporaryFile(dir=path.parent, delete=False) as target:
        temporary = Path(target.name)
        target.write(data)
    try:
        temporary.replace(path)
    finally:
        temporary.unlink(missing_ok=True)


def source_blob(repo, revision, name):
    return subprocess.check_output(["git", "-C", str(repo), "show", f"{revision}:{name}"])


def component_inputs():
    yield from NETWORK_INPUTS.items()
    packs = json.loads((ROOT / "runtime/packs.json").read_text(encoding="utf-8"))
    for name in ("directaudio", "proot"):
        sha = packs[name]["sha256"]
        tag = f"pack-{name}-{sha[:16]}"
        yield f"app/src/main/assets/packs/{name}.tar.zst", (
            sha, f"https://github.com/Droid-Deck/DroidDeck-Components/releases/download/{tag}/{name}.tar.zst")


def inputs(args):
    paths = json.loads(PINS.read_text(encoding="utf-8"))
    for name, pin in paths.items():
        path = ROOT / name
        if path.exists():
            verify(path.read_bytes(), pin, name)
        else:
            repo, rev = (args.moonlight, MOONLIGHT) if name.endswith(".tflite") else (args.upstream, DROIDDECK)
            data = source_blob(repo, rev, name)
            verify(data, pin, name)
            save(path, data)
    for name, (pin, url) in component_inputs():
        path = ROOT / name
        if path.exists():
            verify(path.read_bytes(), pin, name)
        elif args.fetch_components:
            with urlopen(url, timeout=90) as response:
                if not response.geturl().startswith("https://"):
                    raise ValueError("Insecure component redirect")
                data = response.read(128 * 1024 * 1024)
            verify(data, pin, name)
            save(path, data)
        else:
            raise FileNotFoundError(f"Supply {name} or use --fetch-components")
    verify(args.apk.read_bytes(), APK_SHA256, args.apk)
    print(f"Verified {len(paths)} source assets, 5 component inputs and the base APK.", flush=True)


def build_stores(ndk, offline):
    suffix = ".exe" if os.name == "nt" else ""
    dirs = list(ndk.glob(f"toolchains/llvm/prebuilt/*/bin/clang{suffix}"))
    if len(dirs) != 1:
        raise ValueError("ANDROID_NDK_HOME must point at the Android NDK")
    clang = dirs[0].resolve()
    target = "aarch64-linux-android"
    api = target + "26"
    out = ROOT / "build/pico/stores"
    flags = ["-Clink-arg=--target=" + api, f"--remap-path-prefix={Path.home()}=/home/builder",
             f"--remap-path-prefix={ROOT}=/droiddeck"]
    env = dict(os.environ, CARGO_TARGET_DIR=str(out), CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=str(clang),
               CC_aarch64_linux_android=str(clang), AR_aarch64_linux_android=str(clang.with_name("llvm-ar" + suffix)),
               CFLAGS_aarch64_linux_android="--target=" + api,
               CARGO_ENCODED_RUSTFLAGS="\x1f".join(flags))
    subprocess.run(["cargo", "build", "--release", "--locked", "--target", target,
                    *(["--offline"] if offline else [])],
                   cwd=ROOT / "app/src/main/rust/stores", env=env, check=True)
    library = arm64_library(out / target / "release/libdroiddeckstores.so")
    save(ROOT / "app/src/main/jniLibs/arm64-v8a/libdroiddeckstores.so", library)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, default=APK)
    parser.add_argument("--upstream", type=Path, default=ROOT / ".work/upstream")
    parser.add_argument("--moonlight", type=Path, default=ROOT / ".work/moonlight")
    parser.add_argument("--fetch-components", action="store_true", help="Allow 5 pinned dependency downloads")
    parser.add_argument("--offline", action="store_true", help="Require a populated Cargo cache")
    parser.add_argument("--inputs-only", action="store_true")
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME", "."))
    parser.add_argument("--cmake-bin", type=Path)
    parser.add_argument("--zig", default="zig")
    args = parser.parse_args()
    if args.offline and args.fetch_components:
        parser.error("--offline excludes --fetch-components")
    inputs(args)
    if args.inputs_only:
        return
    build_stores(args.ndk, args.offline)
    save(ROOT / "app/src/main/jniLibs/arm64-v8a/libdroiddeckwayland.so", build_wayland.build(args.ndk, args.cmake_bin))
    build_vr_driver.build(args.zig, args.ndk)
    models = ROOT / "tools/vr/driver_droiddeck/resources/rendermodels"
    subprocess.run([sys.executable, ROOT / "tools/vr/make_pico_ultra_preview.py", models, "--verify-only"], check=True)
    prepare(args.apk, build_vr_driver.OUTPUT)
    print("Runtime staged. Run tools/quick_deploy.sh --build-only to assemble the APK.")


if __name__ == "__main__":
    main()
