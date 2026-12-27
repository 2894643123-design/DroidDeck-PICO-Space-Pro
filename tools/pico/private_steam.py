"""Prepare a personal ARM64 Steam cache from Valve. Never publish the resulting archives."""
import argparse
import concurrent.futures
import os
from pathlib import Path
import re
import subprocess
import tempfile
from threading import Lock
from zipfile import BadZipFile

import offline_bundle
from offline_bundle import ARM, ARM_PIN, FILES, archive_ready, digest, pack_archive, publish_new, single_file, valid

CHANNEL = "steam_client_steamdeck_publicbeta_linuxarm64"
MANIFEST = "92c6d255249c56a7cf8da810a886bb15a48147e3983385db2f490394ece4d6b5"
BUILD = "1793740892"
CLIENT = f"Steam-Linux-ARM64-{BUILD}-personal.zip"
FULL = "DroidDeck-PICO-Linux-Proton-Steam-4in1-PERSONAL.zip"
HOSTS = ("client-update.steamstatic.com", "client-update.akamai.steamstatic.com",
         "client-update.fastly.steamstatic.com")
ROUTES = dict(zip(("default", "akamai", "fastly"), HOSTS))
RANGE = 256 * 1024
SETUP = {**FILES, ARM: ARM_PIN}
RUNTIME_SOURCES = {
    "ubuntu-r1-rc7.tar.zst": "DroidDeck-Components/releases/download/ubuntu-r1-rc7",
    "DroidDeck-Proton-11-14.8-x86_64.tar.gz": "DroidDeck-Proton/releases/download/DroidDeck-Proton-11-14.8",
    ARM: "DroidDeck-Proton/releases/download/DroidDeck-Proton-11-19.5",
}
ARCHIVES = {
    CLIENT: (684768065, "54f62bfa90667a96e8578bcef3d4d5050cb5307d8aa94104b53395bf03a33523"),
    FULL: (2226233192, "f24e86d65a81da626608ef2b258ffebff6f1a3da22f52e16e8bd77a082813cb3"),
}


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


def cached(dst, size, checksum):
    if valid(dst, size, checksum):
        return True
    if dst.exists() or dst.is_symlink():
        raise ValueError(f"Move the unverified file aside before retrying: {dst}")
    tmp = dst.with_name(dst.name + ".partial")
    if single_file(tmp) and valid(tmp, size, checksum):
        publish_new(tmp, dst)
        return True
    return False


def curl(url, output, limit, *, probe=False, resume=False, quick=False):
    command = ["curl.exe" if os.name == "nt" else "curl", "--disable", "--fail", "--silent",
               "--location", "--proto", "=https", "--proto-redir", "=https",
               "--max-filesize", str(limit), "--write-out", "%{http_code} %{size_download} %{speed_download}",
               "--output", str(output)]
    if probe:
        command += ["--connect-timeout", "3", "--max-time", "5", "--range", f"0-{RANGE-1}"]
    else:
        if resume:
            command += ["--continue-at", "-"]
        command += ["--connect-timeout", "6" if quick else "15",
                    "--speed-limit", "65536" if quick else "4096", "--speed-time", "12" if quick else "60",
                    "--max-time", "3600" if limit > 100_000_000 else "900"]
    result = subprocess.run([*command, url], capture_output=True, check=False)
    fields = result.stdout.split()
    if len(fields) != 3 or not all(p.isdigit() and len(p) <= 15 for p in fields):
        return result.returncode or 1, 0, 0, 0
    return result.returncode, *map(int, fields)


def speed(name, host):
    rc, status, size, rate = curl(f"https://{host}/{name}", os.devnull, RANGE, probe=True)
    return rate if rc == 0 and status == 206 and size == RANGE else 0


class Routes:
    def __init__(self, selected):
        self.auto = selected == "auto"
        self.lock = Lock()
        self.order = HOSTS if self.auto else self.first(ROUTES[selected])

    @staticmethod
    def first(host):
        return (host,) + tuple(h for h in HOSTS if h != host)

    def measure(self, name):
        with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
            rates = dict(zip(HOSTS, pool.map(lambda host: speed(name, host), HOSTS)))
        self.order = tuple(sorted(HOSTS, key=rates.get, reverse=True))
        for label, host in ROUTES.items():
            value = f"{rates[host] / 1000:.1f} KB/s" if rates[host] else "no complete sample"
            print(f"{label}  {value}", flush=True)
        return any(rates.values())

    def transfer(self, dst, size, checksum):
        with self.lock:
            order = self.order
        index = receive(dst, size, checksum, [f"https://{host}/{dst.name}" for host in order])
        if self.auto and index:
            with self.lock:
                if self.order == order:
                    host = order[index]
                    self.order = (host,) + tuple(h for h in order if h != host)
                    print("Verified fallback", host, flush=True)


def receive(dst, size, checksum, urls):
    if cached(dst, size, checksum):
        return None
    tmp = dst.with_name(dst.name + ".partial")
    attempts = []
    for index, url in enumerate(urls):
        last = index == len(urls) - 1
        for attempt in range(2):
            have = tmp.stat().st_size if single_file(tmp) else 0
            resume = 0 < have < size
            if have and not resume:
                tmp.unlink()
            rc, status, _, _ = curl(url, tmp, size or 1048576, resume=resume, quick=not last)
            if (not rc or size) and valid(tmp, size, checksum):
                publish_new(tmp, dst)
                return index if not rc else None
            attempts.append(f"{rc}/{status}")
            if rc in (23, 26, 27):
                raise OSError(f"Local transfer error {rc} for {dst.name}. Check space and write access.")
            if not last or attempt:
                break
            if resume and (rc == 33 or status == 416 or not rc):
                tmp.unlink(missing_ok=True)
            elif not size or status in (403, 404) or not rc:
                break
    raise RuntimeError(f"Failed to verify {dst.name} ({', '.join(attempts)}). Keep the cache and retry.")


def pack(dst, files):
    return pack_archive(dst, files, ARCHIVES[dst.name])


def client_manifest(cache, routes, offline):
    cache.mkdir(parents=True, exist_ok=True)
    manifest = cache / CHANNEL
    if not cached(manifest, 0, MANIFEST):
        if offline:
            raise ValueError("Missing pinned manifest in offline cache")
        try:
            routes.transfer(manifest, 0, MANIFEST)
        except RuntimeError as exc:
            raise RuntimeError(f"Cannot verify Valve build {BUILD}. The network or channel may have changed. "
                               "Use the headset's online Steam installer, or retry later.") from exc
    return manifest


def client_files(cache, routes, offline=False, probe=False):
    manifest = client_manifest(cache, routes, offline)
    parts = read_parts(manifest.read_text(encoding="ascii"))
    large_first = sorted(parts, key=lambda name: (-parts[name][0], name))
    if probe:
        if not routes.measure(large_first[0]):
            raise RuntimeError("No complete 256 KiB sample. Cached packages were not changed.")
        return
    pending = [name for name in large_first if not cached(cache / name, *parts[name])]
    if pending and offline:
        raise ValueError(f"Offline cache is missing {len(pending)} verified client files")
    if pending and routes.auto:
        sample = next((name for name in pending if parts[name][0] >= RANGE), None)
        if sample:
            routes.measure(sample)
    print(f"Client files verified {len(parts) - len(pending)}/{len(parts)}", flush=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        jobs = [pool.submit(routes.transfer, cache / name, *parts[name]) for name in pending]
        try:
            for count, job in enumerate(concurrent.futures.as_completed(jobs), 1 + len(parts) - len(pending)):
                job.result()
                print(f"Client files verified {count}/{len(parts)}", flush=True)
        finally:
            for job in jobs:
                job.cancel()
    bundle = {manifest: (manifest.stat().st_size, MANIFEST)}
    bundle.update({cache / name: parts[name] for name in sorted(parts)})
    return bundle


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--personal", action="store_true", required=True, help="Personal installation only")
    parser.add_argument("--folder", type=Path, default=Path("dist"))
    parser.add_argument("--cache", type=Path, default=Path(".work/valve-private"))
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--client-only", action="store_true", help="Build only the Steam client import")
    mode.add_argument("--fetch-runtime", action="store_true", help="Also obtain missing Linux and Proton archives from GitHub")
    mode.add_argument("--runtime-only", action="store_true", help="Build Linux and both Proton imports without Steam")
    mode.add_argument("--probe", action="store_true", help="Compare three 256 KiB samples without building a ZIP")
    parser.add_argument("--offline", action="store_true", help="Use verified local files only")
    parser.add_argument("--route", choices=("auto", *ROUTES), default="auto")
    args = parser.parse_args(argv)
    routes = Routes(args.route)
    if args.probe:
        if args.offline or not routes.auto:
            parser.error("--probe needs online access and compares all routes")
        with tempfile.TemporaryDirectory() as tmp:
            client_files(Path(tmp), routes, probe=True)
        return
    dest = args.folder
    private = dest / "PRIVATE"
    client = private / CLIENT
    if args.runtime_only:
        dest.mkdir(parents=True, exist_ok=True)
        target = dest / offline_bundle.TRIPLE
        pins = offline_bundle.ARCHIVES
    else:
        private.mkdir(parents=True, exist_ok=True)
        target = client if args.client_only else private / FULL
        pins = ARCHIVES
    if archive_ready(target, pins[target.name]):
        return
    have_client = not args.runtime_only and not args.client_only and archive_ready(client, ARCHIVES[CLIENT])
    if not args.client_only:
        missing = []
        for name, pin in SETUP.items():
            path = dest / name
            if path.exists() or path.is_symlink():
                if not valid(path, *pin):
                    raise ValueError(f"Unverified local archive, move it aside before retrying: {path}")
            elif not cached(path, *pin):
                if args.offline or not (args.fetch_runtime or args.runtime_only):
                    raise ValueError(f"Missing local archive: {path}")
                missing.append(name)
        if missing and not args.runtime_only and not have_client:
            client_manifest(args.cache, routes, args.offline)
        for name in missing:
            print("Downloading", name, flush=True)
            receive(dest / name, *SETUP[name], [f"https://github.com/Droid-Deck/{RUNTIME_SOURCES[name]}/{name}"])
    if args.runtime_only:
        offline_bundle.create(dest, full=True)
        return
    if not have_client:
        files = client_files(args.cache, routes, offline=args.offline)
        pack(client, files)
    if not args.client_only:
        all_files = {dest / name: pin for name, pin in SETUP.items()}
        all_files[client] = ARCHIVES[CLIENT]
        pack(target, all_files)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, ValueError, BadZipFile) as exc:
        raise SystemExit(str(exc))
