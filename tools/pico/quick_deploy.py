"""Build the PICO debug APK, then install through the reserved device controller."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "io.github.droiddeckspace.pico"
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"


def build(gradle, extra):
    for name in ("runtime/linux-assets.zip", "runtime/android-arm64.zip",
                 "app/src/main/jniLibs/arm64-v8a/libdroiddeckstores.so"):
        if not (ROOT / name).is_file():
            raise SystemExit(f"{name} is missing. Run tools/build_local.sh first.")
    subprocess.run([os.path.normpath(gradle), "-PskipRust=true", ":app:assembleDebug", *extra],
                   cwd=ROOT, check=True)
    with ZipFile(APK) as apk:
        if any(name.lower().endswith((".apk", ".aab", ".apks", ".xapk")) for name in apk.namelist()):
            raise SystemExit("Nested application found in APK")
    print(APK, flush=True)


def install():
    if not all(os.environ.get(key) for key in ("ADB_SERIAL", "DD_LEASE")):
        raise SystemExit("Reserve a device with tools/droiddeckctl and export ADB_SERIAL and DD_LEASE first.")
    ctl = [sys.executable, str(ROOT / "tools/droiddeckctl")]
    env = dict(os.environ, DROIDDECK_PACKAGE=PACKAGE)
    state = subprocess.run(ctl + ["state"], env=env, cwd=ROOT, capture_output=True, check=False)
    if state.returncode:
        raise SystemExit("Cannot confirm idle state. For a first install use tools/droiddeckctl install on a reserved device.")
    result = json.loads(state.stdout)
    session = result.get("session") or {}
    if not result.get("ok") or session.get("running") or session.get("phase") != "IDLE":
        raise SystemExit("DroidDeck is busy. Wait for this session to end.")
    subprocess.run(ctl + ["install", str(APK)], env=env, cwd=ROOT, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-only", action="store_true")
    parser.add_argument("--gradle", default=str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")))
    parser.add_argument("extra", nargs=argparse.REMAINDER, help="Pass Gradle arguments after --")
    args = parser.parse_args()
    build(args.gradle, args.extra[1:] if args.extra[:1] == ["--"] else args.extra)
    if not args.build_only:
        install()


if __name__ == "__main__":
    main()
