"""Build the small, separately signed Space Pro wireless debugging switch."""
import argparse
from pathlib import Path
import os
import subprocess
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
PACKAGE = "io.github.droiddeckspace.wireless"
TOOLS = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME", ""))
JAVA = Path(os.environ.get("JAVA_HOME", "")) / "bin"
SDK = TOOLS / "platforms/android-35/android.jar"
BUILD = TOOLS / "build-tools/35.0.0"
EXE = ".exe" if os.name == "nt" else ""
SOURCES = sorted((HERE / "src").rglob("*.java"))


def run(*command):
    subprocess.run(list(map(str, command)), check=True)


def build_usb(destination):
    if destination.exists():
        raise SystemExit("Choose a new USB output file.")
    destination.parent.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(prefix="space-pro-usb-") as temp:
        out = Path(temp)
        run(JAVA / ("javac" + EXE), "-encoding", "UTF-8", "--release", "11", "-cp", SDK, "-d", out,
            HERE / "usb/NetworkConsent.java")
        run(JAVA / ("java" + EXE), "-cp", BUILD / "lib/d8.jar", "com.android.tools.r8.D8",
            "--release", "--min-api", "30", "--lib", SDK, "--output", destination, out / "NetworkConsent.class")


def build(destination, keystore, alias):
    if not SDK.is_file() or not (JAVA / ("java" + EXE)).is_file():
        raise SystemExit("Set JAVA_HOME and ANDROID_HOME to JDK 17+ and Android SDK 35.")
    destination.parent.mkdir(exist_ok=True, parents=True)
    if destination.exists():
        raise SystemExit("Choose a new output file.")
    with tempfile.TemporaryDirectory(prefix="space-pro-") as temp:
        folder = Path(temp)
        out = folder / "classes"
        out.mkdir()
        run(JAVA / ("javac" + EXE), "-encoding", "UTF-8", "--release", "11", "-cp", SDK, "-d", out, *SOURCES)
        test = HERE / "tests/SwitchPolicyTest.java"
        run(JAVA / ("javac" + EXE), "--release", "11", "-cp", out, "-d", folder, test)
        run(JAVA / ("java" + EXE), "-ea", "-cp", os.pathsep.join(map(str, [folder, out])), PACKAGE + ".SwitchPolicyTest")
        run(JAVA / ("java" + EXE), "-cp", BUILD / "lib/d8.jar", "com.android.tools.r8.D8",
            "--release", "--min-api", "30", "--lib", SDK, "--output", folder,
            *sorted(out.rglob("*.class")))
        apk = folder / "app.apk"
        run(BUILD / ("aapt2" + EXE), "link", "-I", SDK, "--manifest", HERE / "AndroidManifest.xml", "-o", apk)
        with zipfile.ZipFile(apk, "a", compression=zipfile.ZIP_DEFLATED) as z:
            z.write(folder / "classes.dex", "classes.dex")
        aligned = folder / "aligned.apk"
        run(BUILD / ("zipalign" + EXE), "-p", "4", apk, aligned)
        signer = [JAVA / ("java" + EXE), "-jar", BUILD / "lib/apksigner.jar"]
        candidate = folder / "signed.apk"
        run(*signer, "sign", "--ks", keystore, "--ks-key-alias", alias, "--ks-pass", "env:SWITCH_KS_PASS",
            "--v4-signing-enabled", "false", "--out", candidate, aligned)
        run(*signer, "verify", "--print-certs", candidate)
        run(BUILD / ("aapt" + EXE), "dump", "permissions", candidate)
        with destination.open("xb") as target:
            target.write(candidate.read_bytes())


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--out", type=Path, required=True)
    cli.add_argument("--usb", type=Path)
    cli.add_argument("--keystore", type=Path, required=True)
    cli.add_argument("--alias", default="switch")
    args = cli.parse_args()
    if not args.keystore.is_file() or not os.environ.get("SWITCH_KS_PASS"):
        cli.error("Provide a private signing keystore and set SWITCH_KS_PASS.")
    build(args.out, args.keystore, args.alias)
    if args.usb:
        build_usb(args.usb)
