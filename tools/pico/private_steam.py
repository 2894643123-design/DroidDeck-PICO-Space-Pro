"""Prepare a personal ARM64 Steam cache from Valve. Never publish the resulting archives."""
import argparse
import concurrent.futures
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile, ZipInfo, ZIP_STORED

from offline_bundle import copy_hash, FILES, ARM

CHANNEL = "steam_client_steamdeck_publicbeta_linuxarm64"
MANIFEST = "92c6d255249c56a7cf8da810a886bb15a48147e3983385db2f490394ece4d6b5"
BUILD = "1793740892"
CLIENT = f"Steam-Linux-ARM64-{BUILD}-personal.zip"
FULL = "DroidDeck-PICO-Linux-Proton-Steam-4in1-PERSONAL.zip"
HOSTS = ("client-update.steamstatic.com", "client-update.akamai.steamstatic.com",
         "client-update.fastly.steamstatic.com")


def digest(path):
    with path.open("rb") as source:
        return copy_hash(source)


def read_parts(data):
    if not re.search(r'^\s*"version"\s+"' + BUILD + r'"', data, re.M):
        raise ValueError("Unexpected Steam build")
    entries = {}
    for block, fields in re.findall(r'^\t"(\w+)"\s*\{([^}]+)\}', data, re.M):
        p = dict(re.findall(r'"(\w+)"\s+"([^"]+)"', fields))
        if "zipvz" in p:
            f, h = p["zipvz"], p["sha2vz"]
            n = int(f.rsplit("_", 1)[-1])
        else:
            f, h, n = p["file"], p["sha2"], int(p["size"])
        if (not re.fullmatch(r'[A-Za-z0-9_]+\.zip\.(?:vz\.)?[a-f0-9]{40}(?:_\d+)?', f)
                or not re.fullmatch(r'[a-f0-9]{64}', h) or n <= 0 or f in entries):
            raise ValueError(f"Unexpected client entry in {block}")
        entries[f] = (n, h)
    if len(entries) != 34:
        raise ValueError(f"Expected 34 parts, received {len(entries)}")
    return entries


def fetch(folder, name, size, expected):
    dst = folder / name
    if dst.is_file() and (not size or dst.stat().st_size == size) and digest(dst) == expected:
        return
    tmp = dst.with_suffix(dst.suffix + ".partial")
    for host in HOSTS:
        result = subprocess.run(["curl.exe" if os.name == "nt" else "curl", "--fail", "--silent",
                                 "--show-error", "--location", "--proto", "=https",
                                 "--proto-redir", "=https", "--max-filesize", str(size or 1048576),
                                 "--connect-timeout", "12", "--max-time", "420", "--retry", "1",
                                 "--output", str(tmp), f"https://{host}/{name}"], check=False)
        if result.returncode == 0 and (not size or tmp.stat().st_size == size) and digest(tmp) == expected:
            tmp.replace(dst)
            print("Verified", name.split(".")[0], flush=True)
            return
    raise RuntimeError(f"Unable to obtain pinned Valve file {name}. Never substitute an unverified build.")


def pack(dst, files):
    tmp = dst.with_suffix(".zip.partial")
    with ZipFile(tmp, "w", ZIP_STORED) as out:
        for src, (size, expected) in files.items():
            if src.stat().st_size != size:
                raise ValueError(f"Unexpected size for {src.name}")
            info = ZipInfo(src.name, (2026, 12, 16, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            info.file_size = size
            with src.open("rb") as inp, out.open(info, "w") as handle:
                if copy_hash(inp, handle) != expected:
                    raise ValueError(f"Unexpected checksum for {src.name}")
    with ZipFile(tmp) as z:
        if z.namelist() != [p.name for p in files]:
            raise ValueError("Archive contents changed")
        for src, (size, expected) in files.items():
            with z.open(src.name) as f:
                if z.getinfo(src.name).file_size != size or copy_hash(f) != expected:
                    raise ValueError("Archive readback failed")
    result = digest(tmp)
    tmp.replace(dst)
    dst.with_suffix(".zip.sha256").write_text(f"{result}  {dst.name}\n", encoding="ascii")
    print("Verified private archive", dst.name, dst.stat().st_size, result, flush=True)
    return dst.stat().st_size, result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--personal", action="store_true", required=True, help="Personal installation only")
    parser.add_argument("--folder", default="dist")
    parser.add_argument("--cache", default=".work/valve-private")
    parser.add_argument("--client-only", action="store_true")
    args = parser.parse_args()
    dest = Path(args.folder)
    cache = Path(args.cache)
    cache.mkdir(parents=True, exist_ok=True)
    private = dest / "PRIVATE"
    private.mkdir(parents=True, exist_ok=True)
    fetch(cache, CHANNEL, 0, MANIFEST)
    manifest = cache / CHANNEL
    parts = read_parts(manifest.read_text(encoding="ascii"))
    print(len(parts), "client files", sum(n for n, _ in parts.values()), "bytes", flush=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        jobs = [pool.submit(fetch, cache, name, n, h) for name, (n, h) in parts.items()]
        for job in concurrent.futures.as_completed(jobs):
            job.result()
    client = private / CLIENT
    bundle = {manifest: (manifest.stat().st_size, MANIFEST)}
    bundle.update({cache / name: parts[name] for name in sorted(parts)})
    steam = pack(client, bundle)
    if not args.client_only:
        all_files = {dest / k: v for k, v in FILES.items()}
        all_files[dest / ARM] = (672788637, "e72154a6e931128be208cbb490b31fe8b36b647bfa8bfcdf892a89217fa0541a")
        all_files[client] = steam
        pack(private / FULL, all_files)


if __name__ == "__main__":
    main()
