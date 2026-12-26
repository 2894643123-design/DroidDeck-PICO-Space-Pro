"""Reproduce the runtime archives using the GPL DroidDeck release, never a user's installation."""
import argparse
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[2]
APK_SHA256 = "38be3107adcc49b2d1f56bba95582eff8d938bbbb9db34405c4030175766019c"
MAVEN_OR_BUILT = {
    "libdroiddeckstores.so", "libdroiddeckwayland.so",
    "libc++_shared.so", "libdroiddeckxr.so", "libopenxr_loader.so",
    "libimage_processing_util_jni.so", "libsurface_util_jni.so", "libjingle_peerconnection_so.so",
    "libzstd-jni-1.5.7-4.so", "libspake2.so",
}


DRIVER_ROOT = "linuxfs/usr/local/lib/droiddeck-vr/droiddeck/"
DRIVER_ENTRY = DRIVER_ROOT + "bin/linuxarm64/driver_droiddeck.so"
OBSERVER_ENTRY = "linuxfs/usr/local/bin/droiddeck-vrc-scene"


def arm64_library(path):
    data = path.read_bytes()
    if data[:6] != b"\x7fELF\x02\x01" or data[16:20] != b"\x03\x00\xb7\x00":
        raise ValueError(f"Expected an ARM64 shared library at {path}")
    return data


def prepare(apk: Path, driver: Path):
    if hashlib.sha256(apk.read_bytes()).hexdigest() != APK_SHA256:
        raise ValueError("Expected the standard DroidDeck-main-4f76beb.apk")
    out = ROOT / "runtime"
    out.mkdir(exist_ok=True)
    with TemporaryDirectory(dir=out) as temporary:
        stage = Path(temporary)
        build_archives(apk, driver, stage)
        for item in ("android-arm64.zip", "linux-assets.zip", "SHA256SUMS"):
            (stage / item).replace(out / item)


def build_archives(apk, driver, out):
    driver_bytes = arm64_library(driver)
    observer = arm64_library(driver.with_name("droiddeck-vrc-scene"))
    if not all(symbol in observer for symbol in (
            b"vrc-scene.json", b"VR_InitInternal2", b"VR_GetGenericInterface", b"IVRApplications_",
            b"monotonicNs", b"runSubmits", b"vrc-perf.json")):
        raise ValueError("Invalid VRChat scene observer")
    if b"HmdDriverFactory" not in driver_bytes:
        raise ValueError("SteamVR driver export missing")
    models = ROOT / "tools/vr/driver_droiddeck/resources/rendermodels"
    store_path = "arm64-v8a/libdroiddeckstores.so"
    rebuilt = arm64_library(ROOT / "app/src/main/jniLibs" / store_path)
    if hashlib.sha256(rebuilt).hexdigest() == "e452d05d4cb8bb51c73461d79c815051de8c8f68b2c9c1b437ce5d91fe679724":
        raise ValueError("Build the PICO store library with the bundled store client credentials removed")
    inventory = [f"{hashlib.sha256(rebuilt).hexdigest()}  lib/{store_path}\n"]

    wayland_path = "arm64-v8a/libdroiddeckwayland.so"
    wayland = arm64_library(ROOT / "app/src/main/jniLibs" / wayland_path)
    if hashlib.sha256(wayland).hexdigest() == "1d69be3ced4e6fe2772332a32547a49af549231ffb0e560bf80cc6268830a716":
        raise ValueError("Build the PICO Wayland library from source before packaging")
    inventory.append(f"{hashlib.sha256(wayland).hexdigest()}  lib/{wayland_path}\n")

    def add(target, relative, name, data):
        entry = ZipInfo(relative)
        entry.create_system = 3
        entry.external_attr = (0o100755 if relative == OBSERVER_ENTRY else 0o100644) << 16
        target.writestr(entry, data, compress_type=ZIP_DEFLATED, compresslevel=9)
        inventory.append(f"{hashlib.sha256(data).hexdigest()}  {name}\n")

    with ZipFile(apk) as source, ZipFile(out / "android-arm64.zip", "w") as libs, \
            ZipFile(out / "linux-assets.zip", "w") as assets:
        for name in sorted(source.namelist()):
            if name.endswith("/") or ".." in name.split("/") or "\\" in name:
                continue
            if name.startswith("lib/arm64-v8a/"):
                target = libs
                relative = name.removeprefix("lib/")
                if relative.split("/")[-1] in MAVEN_OR_BUILT:
                    continue
                if (ROOT / "app/src/main/jniLibs" / relative).exists():
                    continue
            elif name.startswith("assets/") and not name.startswith("assets/dexopt/"):
                if name == "assets/shortcuts.apk":
                    continue
                if name.lower().endswith((".apk", ".apks", ".xapk", ".aab")):
                    raise ValueError("Unexpected nested Android package in runtime")
                target = assets
                relative = name.removeprefix("assets/")
                if (ROOT / "app/src/main/assets" / relative).is_file():
                    continue
            else:
                continue
            data = driver_bytes if relative == DRIVER_ENTRY else source.read(name)
            add(target, relative, name, data)
        if DRIVER_ENTRY not in assets.namelist():
            raise ValueError("SteamVR driver entry missing")
        if OBSERVER_ENTRY in assets.namelist():
            raise ValueError("Conflicting VRChat scene observer")
        add(assets, OBSERVER_ENTRY, "assets/" + OBSERVER_ENTRY, observer)
        for side in ("left", "right"):
            folder = models / f"droiddeck_pico_ultra_{side}"
            if not (folder / (folder.name + ".json")).is_file():
                raise ValueError("Missing PICO controller model")
            for model in sorted(folder.iterdir()):
                if model.suffix not in {".mtl", ".obj", ".json", ".png"}:
                    continue
                relative = DRIVER_ROOT + "resources/rendermodels/" + model.relative_to(models).as_posix()
                add(assets, relative, "assets/" + relative, model.read_bytes())
    (out / "SHA256SUMS").write_text("".join(inventory), encoding="utf-8", newline="\n")
    print(f"Verified {len(inventory)} files from {APK_SHA256}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--driver", type=Path, required=True)
    args = parser.parse_args()
    prepare(args.apk, args.driver)
