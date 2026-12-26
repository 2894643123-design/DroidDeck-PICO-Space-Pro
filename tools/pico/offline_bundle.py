"""Build and verify both optional offline imports without unpacking the upstream archives."""
import argparse
import hashlib
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_STORED

BUNDLE = "DroidDeck-PICO-Linux-Proton-x86_64-11-14.8.zip"
TRIPLE = "DroidDeck-PICO-Linux-ARM64-x86_64-3in1.zip"
ARM = "DroidDeck-Proton-11-19.5-aarch64.tar.gz"
FILES = {
    "ubuntu-r1-rc7.tar.zst": (308229918, "f618a68126864707c08bae3e4f1dae49b9335730a39db3d146a746df218aa0a4"),
    "DroidDeck-Proton-11-14.8-x86_64.tar.gz": (560445892, "29a81571975aecca13327c7fdf3b3c1a044c3371a2b36153a3708b4f57984b69"),
}


def copy_hash(src, out=None):
    h = hashlib.sha256()
    while data := src.read(1 << 20):
        h.update(data)
        if out is not None:
            out.write(data)
    return h.hexdigest()


def create(folder, full=False):
    items = dict(FILES)
    if full:
        items[ARM] = (672788637, "e72154a6e931128be208cbb490b31fe8b36b647bfa8bfcdf892a89217fa0541a")
    dst = folder / (TRIPLE if full else BUNDLE)
    tmp = dst.with_suffix(".zip.partial")
    with ZipFile(tmp, "w", ZIP_STORED) as out:
        for name, (size, expected) in items.items():
            path = folder / name
            if path.stat().st_size != size:
                raise ValueError(f"Incorrect size for {name}")
            entry = ZipInfo(name, (2026, 12, 16, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            with path.open("rb") as src, out.open(entry, "w") as target:
                if copy_hash(src, target) != expected:
                    raise ValueError(f"Incorrect digest for {name}")
    with ZipFile(tmp) as check:
        if check.namelist() != list(items):
            raise ValueError("Unexpected file names")
        for name, (size, expected) in items.items():
            with check.open(name) as entry:
                if check.getinfo(name).file_size != size or copy_hash(entry) != expected:
                    raise ValueError("Readback failed")
            print("Verified", name)
    with tmp.open("rb") as src:
        digest = copy_hash(src)
    tmp.replace(dst)
    dst.with_suffix(".zip.sha256").write_text(f"{digest}  {dst.name}\n", encoding="ascii")
    print(digest, dst.stat().st_size)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, nargs="?", default=Path("dist"), help="Directory of original archives")
    parser.add_argument("--full", action="store_true", help="Also include the pinned ARM64 Proton archive")
    args = parser.parse_args()
    if not args.folder.is_dir():
        parser.error("Provide a directory containing the upstream archives")
    create(args.folder, args.full)
