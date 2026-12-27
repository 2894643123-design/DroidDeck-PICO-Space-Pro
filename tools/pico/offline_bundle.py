"""Build and verify both optional offline imports without unpacking the upstream archives."""
import argparse
import errno
import hashlib
import os
from pathlib import Path
import stat
import tempfile
from zipfile import BadZipFile, ZipFile, ZipInfo, ZIP_STORED

BUNDLE = "DroidDeck-PICO-Linux-Proton-x86_64-11-14.8.zip"
TRIPLE = "DroidDeck-PICO-Linux-ARM64-x86_64-3in1.zip"
ARM = "DroidDeck-Proton-11-19.5-aarch64.tar.gz"
ARM_PIN = (672788637, "e72154a6e931128be208cbb490b31fe8b36b647bfa8bfcdf892a89217fa0541a")
ARCHIVES = {
    BUNDLE: (868676102, "e280d3c3395b752c22ebdbfe541ea755800145bf1090e05655ebc926930d37d7"),
    TRIPLE: (1541464893, "45be7ad71a3345439bd6953032fca5f4dd5100ad8920cf0e49bad4854f077aa4"),
}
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


def digest(path):
    with path.open("rb") as source:
        return copy_hash(source)


def valid(path, size, checksum):
    return (path.is_file() and not path.is_symlink() and (not size or path.stat().st_size == size)
            and digest(path) == checksum)


def single_file(path):
    try:
        info = path.lstat()
    except FileNotFoundError:
        return False
    if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
        raise ValueError(f"Unsafe output path: {path}")
    return True


def publish_new(tmp, dst):
    # Windows rename refuses an existing destination. POSIX rename would overwrite it.
    if os.name == "nt":
        tmp.rename(dst)
        return
    try:
        os.link(tmp, dst)
    except OSError as exc:
        if exc.errno not in (errno.EPERM, errno.ENOTSUP, errno.ENOSYS):
            raise
        # FAT and some mounted shares cannot create hard links.
        with dst.open("xb") as reserved:
            try:
                tmp.replace(dst)
            except OSError:
                if dst.exists() and os.path.samestat(os.fstat(reserved.fileno()), dst.lstat()):
                    dst.unlink()
                raise
    else:
        tmp.unlink()


def sidecar(dst, checksum, create):
    path = dst.with_suffix(".zip.sha256")
    line = f"{checksum}  {dst.name}".encode("ascii")
    if single_file(path):
        with path.open("rb") as source:
            if source.read(len(line) + 3) not in (line, line + b"\n", line + b"\r\n"):
                raise ValueError(f"Move the conflicting checksum file aside before retrying: {path}")
    elif create:
        with tempfile.TemporaryDirectory(dir=dst.parent) as work:
            pending = Path(work) / path.name
            pending.write_bytes(line + b"\n")
            publish_new(pending, path)


def archive_ready(dst, pin):
    sidecar(dst, pin[1], create=False)
    if dst.exists() or dst.is_symlink():
        if not valid(dst, *pin):
            raise ValueError(f"Move the unverified archive aside before retrying: {dst}")
    else:
        tmp = dst.with_suffix(".zip.partial")
        if not single_file(tmp) or not valid(tmp, *pin):
            return False
        publish_new(tmp, dst)
    sidecar(dst, pin[1], create=True)
    print("Verified existing archive", dst, flush=True)
    return True


def write_archive(tmp, dst, files, pin):
    with ZipFile(tmp, "x", ZIP_STORED) as out:
        for path, (size, expected) in files.items():
            if not path.is_file() or path.is_symlink() or path.stat().st_size != size:
                raise ValueError(f"Incorrect input file or size for {path.name}")
            entry = ZipInfo(path.name, (2026, 12, 16, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            entry.file_size = size
            with path.open("rb") as src, out.open(entry, "w") as target:
                if copy_hash(src, target) != expected:
                    raise ValueError(f"Incorrect digest for {path.name}")
    with ZipFile(tmp) as check:
        if check.namelist() != [p.name for p in files]:
            raise ValueError("Unexpected file names")
        for path, (size, expected) in files.items():
            with check.open(path.name) as entry:
                if check.getinfo(path.name).file_size != size or copy_hash(entry) != expected:
                    raise ValueError(f"Readback failed for {path.name}")
    if not valid(tmp, *pin):
        raise ValueError(f"ZIP does not match the headset import format for {dst.name}")
    publish_new(tmp, dst)
    sidecar(dst, pin[1], create=True)
    print("Verified archive", dst.name, *pin, flush=True)
    return pin


def pack_archive(dst, files, pin):
    if archive_ready(dst, pin):
        return pin
    tmp = dst.with_suffix(".zip.partial")
    if tmp.exists():
        with tempfile.TemporaryDirectory(dir=dst.parent) as work:
            return write_archive(Path(work) / dst.name, dst, files, pin)
    return write_archive(tmp, dst, files, pin)


def create(folder, full=False):
    items = dict(FILES)
    if full:
        items[ARM] = ARM_PIN
    dst = folder / (TRIPLE if full else BUNDLE)
    pack_archive(dst, {folder / key: value for key, value in items.items()}, ARCHIVES[dst.name])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, nargs="?", default=Path("dist"), help="Directory of original archives")
    parser.add_argument("--full", action="store_true", help="Also include the pinned ARM64 Proton archive")
    args = parser.parse_args()
    if not args.folder.is_dir():
        parser.error("Provide a directory containing the upstream archives")
    try:
        create(args.folder, args.full)
    except (OSError, ValueError, BadZipFile) as exc:
        raise SystemExit(str(exc))
