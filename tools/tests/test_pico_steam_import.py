import contextlib
import errno
import hashlib
import io
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile, ZipInfo

with patch.object(sys, "path", [str(Path(__file__).resolve().parents[1] / "pico"), *sys.path]):
    import offline_bundle as bundle
    import private_steam as client


def pin(data):
    return len(data), hashlib.sha256(data).hexdigest()


def reference_zip(entries):
    buffer = io.BytesIO()
    with ZipFile(buffer, "w") as out:
        for name, data in entries.items():
            info = ZipInfo(name, (2026, 12, 16, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            out.writestr(info, data)
    return buffer.getvalue()


class SteamImportTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.home = Path(tmp.name)
        self.path = self.home / "file"
        self.partial = self.home / "file.partial"
        self.args = ["--personal", "--folder", str(self.home), "--cache", str(self.home / "cache")]
        self.mock = patch.object(subprocess, "run", side_effect=AssertionError("unexpected network request"))
        self.mock.start()
        self.addCleanup(self.mock.stop)
        quiet = contextlib.redirect_stdout(io.StringIO())
        quiet.__enter__()
        self.addCleanup(quiet.__exit__, None, None, None)

    def test_probe_uses_a_bounded_https_range_without_resume(self):
        result = subprocess.CompletedProcess([], 0, b"206 262144 392500")
        with patch.object(subprocess, "run", return_value=result) as mocked:
            self.assertEqual(392500, client.speed("part", client.HOSTS[0]))
        command = mocked.call_args.args[0]
        self.assertIn("--disable", command)
        self.assertIn("0-262143", command)
        self.assertEqual(command[command.index("--max-filesize") + 1], "262144")
        self.assertEqual(command.count("=https"), 2)
        self.assertNotIn("--continue-at", command)
        self.assertEqual(command[-1], "https://" + client.HOSTS[0] + "/part")

    def test_auto_ignores_truncated_invalid_and_failed_samples(self):
        routes = client.Routes("auto")
        results = {client.HOSTS[0]: (0, 200, client.RANGE, 9999),
                   client.HOSTS[1]: (0, 206, client.RANGE - 1, 9999),
                   client.HOSTS[2]: (0, 206, client.RANGE, 777)}

        def probe(url, *_args, **_kwargs):
            return results[url.split("/")[2]]

        with patch.object(client, "curl", side_effect=probe):
            self.assertTrue(routes.measure("part"))
            self.assertEqual(routes.order, (client.HOSTS[2], *client.HOSTS[:2]))
            results[client.HOSTS[2]] = 28, 206, client.RANGE, 8000
            self.assertFalse(routes.measure("part"))
            self.assertEqual(routes.order, client.HOSTS)

    def test_auto_promotes_only_the_verified_resume(self):
        calls = []

        def transfer(url, path, limit, *, quick, resume):
            host = url.split("/")[2]
            calls.append((host, resume, quick))
            self.assertEqual(limit, 6)
            if host == client.HOSTS[0]:
                path.write_bytes(b"xxx")
                return 28, 206, 3, 0
            if host == client.HOSTS[1]:
                self.assertEqual(path.read_bytes(), b"xxx")
                path.write_bytes(b"xxxdef")
            else:
                self.assertFalse(path.exists())
                path.write_bytes(b"abcdef")
            return 0, 200, 6, 500

        routes = client.Routes("auto")
        with patch.object(client, "curl", side_effect=transfer):
            routes.transfer(self.path, *pin(b"abcdef"))
            routes.transfer(self.home / "another", *pin(b"abcdef"))
        self.assertEqual(calls, [(client.HOSTS[0], False, True), (client.HOSTS[1], True, True),
                                 (client.HOSTS[2], False, False), (client.HOSTS[2], False, True)])
        self.assertEqual(self.path.read_bytes(), b"abcdef")
        self.assertEqual(client.Routes("auto").order, client.HOSTS)

    def test_manual_keeps_first_choice_and_continues_interrupted_download(self):
        routes = client.Routes("fastly")
        calls = []

        def transfer(url, path, _limit, *, quick, resume):
            calls.append((url.split("/")[2], resume))
            if not resume:
                path.write_bytes(b"ab")
                return 28, 200, 2, 0
            with path.open("ab") as out:
                out.write(b"c")
            return 0, 206, 1, 700

        with patch.object(client, "curl", side_effect=transfer):
            for target in (self.path, self.home / "next"):
                routes.transfer(target, *pin(b"abc"))
                self.assertEqual(target.read_bytes(), b"abc")
        self.assertEqual(calls, [(client.HOSTS[2], False), (client.HOSTS[0], True)] * 2)

    def test_last_server_can_restart_a_range_it_does_not_support(self):
        self.partial.write_bytes(b"ab")
        calls = []

        def transfer(_url, path, limit, *, resume, quick):
            calls.append(resume)
            if resume:
                return 22, 416, 0, 0
            path.write_bytes(b"abc")
            return 0, 200, limit, 50

        with patch.object(client, "curl", side_effect=transfer):
            client.Routes("auto").transfer(self.path, *pin(b"abc"))
        self.assertEqual(calls, [True, True, True, False])
        self.assertEqual(self.path.read_bytes(), b"abc")

    def test_exhausted_routes_retain_progress_for_next_run(self):
        self.partial.write_bytes(b"ab")
        with patch.object(client, "curl", return_value=(28, 0, 0, 0)):
            with self.assertRaises(RuntimeError):
                client.Routes("auto").transfer(self.path, *pin(b"abc"))
        self.assertEqual(self.partial.read_bytes(), b"ab")
        self.assertFalse(self.path.exists())

    def test_completed_partial_and_existing_output_do_not_use_network(self):
        self.partial.write_bytes(b"abc")
        for _ in range(2):
            client.Routes("auto").transfer(self.path, *pin(b"abc"))
        self.assertFalse(self.partial.exists())
        self.assertTrue(client.valid(self.path, *pin(b"abc")))

    def test_shared_partial_rejected_without_truncation(self):
        self.path.write_bytes(b"keep")
        try:
            os.link(self.path, self.partial)
        except OSError as exc:
            if exc.errno in (errno.EACCES, errno.EPERM, errno.ENOTSUP, errno.ENOSYS):
                self.skipTest("hard links unavailable in the temporary directory")
            raise
        with self.assertRaises(ValueError):
            client.Routes("auto").transfer(self.path, *pin(b"abc"))
        self.assertEqual(self.path.read_bytes(), b"keep")
        shared = self.home / (bundle.BUNDLE + ".partial")
        self.partial.rename(shared)
        with self.assertRaises(ValueError):
            bundle.create(self.home)
        self.assertEqual(self.path.read_bytes(), b"keep")

    def test_shared_and_symlink_paths_are_unsafe_even_without_filesystem_support(self):
        for mode, links in [(stat.S_IFREG, 2), (stat.S_IFLNK, 1), (stat.S_IFDIR, 1)]:
            with self.subTest(mode=mode), patch.object(
                Path, "lstat", return_value=SimpleNamespace(st_mode=mode, st_nlink=links)
            ):
                with self.assertRaises(ValueError):
                    bundle.single_file(self.partial)

    def test_unknown_input_survives_even_with_a_complete_partial(self):
        name = next(iter(client.SETUP))
        original = self.home / name
        partial = self.home / (name + ".partial")
        original.write_bytes(b"keep")
        partial.write_bytes(b"good")
        with patch.object(client, "SETUP", {name: pin(b"good")}):
            with self.assertRaises(ValueError):
                client.main(self.args + ["--offline"])
        with self.assertRaises(ValueError):
            client.cached(original, *pin(b"good"))
        self.assertEqual(original.read_bytes(), b"keep")
        self.assertEqual(partial.read_bytes(), b"good")

    def test_transfer_will_not_replace_an_output_created_by_another_process(self):
        def transfer(url, path, limit, **kwargs):
            self.path.write_bytes(b"keep")
            path.write_bytes(b"good")
            return 0, 200, 4, 200

        with patch.object(client, "curl", side_effect=transfer), self.assertRaises(FileExistsError):
            client.Routes("auto").transfer(self.path, *pin(b"good"))
        self.assertEqual(self.path.read_bytes(), b"keep")
        self.assertEqual(self.partial.read_bytes(), b"good")

    def test_manifest_is_checked_before_any_runtime_download(self):
        def changed(url, path, limit, **kwargs):
            self.assertTrue(url.endswith("/" + client.CHANNEL))
            path.write_bytes(b"different release")
            return 0, 200, 17, 500

        with patch.object(client, "curl", side_effect=changed) as transfer:
            with self.assertRaisesRegex(RuntimeError, client.BUILD):
                client.main(self.args + ["--fetch-runtime"])
        self.assertEqual(transfer.call_count, len(client.HOSTS))
        self.assertFalse((self.home / "cache" / client.CHANNEL).exists())
        existing = self.home / "PRIVATE" / client.CLIENT
        existing.write_bytes(b"keep")
        with self.assertRaises(ValueError):
            client.main(self.args + ["--fetch-runtime"])
        self.assertEqual(existing.read_bytes(), b"keep")

    def test_offline_miss_and_existing_unknown_zip_keep_local_files(self):
        with self.assertRaises(ValueError):
            client.main(self.args + ["--client-only", "--offline"])
        target = self.home / "PRIVATE" / client.CLIENT
        target.write_bytes(b"keep")
        with self.assertRaises(ValueError):
            client.main(self.args + ["--client-only"])
        self.assertEqual(target.read_bytes(), b"keep")

    def test_verified_full_zip_short_circuits_even_without_input_archives(self):
        target = self.home / "PRIVATE" / client.FULL
        target.parent.mkdir()
        target.write_bytes(b"verified")
        with patch.dict(client.ARCHIVES, {client.FULL: pin(b"verified")}):
            client.main(self.args + ["--fetch-runtime"])

    def test_completed_personal_zips_recover_offline_and_recreate_missing_sidecars(self):
        (self.home / "PRIVATE").mkdir()
        for name, extra in [(client.CLIENT, ["--client-only"]), (client.FULL, [])]:
            target = self.home / "PRIVATE" / name
            tmp = target.with_suffix(".zip.partial")
            sha = target.with_suffix(".zip.sha256")
            data = reference_zip({"fixture": b"good"})
            tmp.write_bytes(data)
            with self.subTest(name=name), patch.dict(client.ARCHIVES, {name: pin(data)}):
                client.main(self.args + ["--offline", *extra])
                self.assertFalse(tmp.exists())
                self.assertEqual(target.read_bytes(), data)
                sha.unlink()
                client.main(self.args + ["--offline", *extra])
                self.assertEqual(sha.read_text(), f"{pin(data)[1]}  {name}\n")

    def test_conflicting_zip_and_checksum_are_preserved_before_downloading(self):
        public = self.home / bundle.BUNDLE
        public.write_bytes(b"keep")
        with self.assertRaises(ValueError):
            bundle.create(self.home)
        self.assertEqual(public.read_bytes(), b"keep")
        (self.home / "PRIVATE").mkdir()
        for name in (client.CLIENT, client.FULL):
            target = self.home / "PRIVATE" / name
            sidecar = target.with_suffix(".zip.sha256")
            sidecar.write_bytes(b"keep")
            with self.subTest(name=name), self.assertRaises(ValueError):
                client.main(self.args + ["--fetch-runtime"])
            self.assertEqual(sidecar.read_bytes(), b"keep")
            self.assertFalse(target.exists())
            sidecar.unlink()

    def test_both_public_imports_keep_original_metadata_and_nonmatching_partial(self):
        payloads = {name: name.encode() for name in client.SETUP}
        for name, data in payloads.items():
            (self.home / name).write_bytes(data)
        public = {name: pin(payloads[name]) for name in bundle.FILES}
        for full, name in [(False, bundle.BUNDLE), (True, bundle.TRIPLE)]:
            target = self.home / name
            partial = target.with_suffix(".zip.partial")
            partial.write_bytes(b"unrecognized")
            wanted = reference_zip({k: v for k, v in payloads.items() if full or k != bundle.ARM})
            with self.subTest(name=name), patch.object(bundle, "FILES", public), \
                    patch.object(bundle, "ARM_PIN", pin(payloads[bundle.ARM])), \
                    patch.dict(bundle.ARCHIVES, {name: pin(wanted)}):
                bundle.create(self.home, full)
                self.assertEqual(target.read_bytes(), wanted)
                self.assertEqual(partial.read_bytes(), b"unrecognized")
                checksum = target.with_suffix(".zip.sha256")
                self.assertEqual(checksum.read_text(), f"{pin(wanted)[1]}  {name}\n")
                checksum.write_bytes(f"{pin(wanted)[1]}  {name}\r\n".encode())
                bundle.create(self.home, full)
                self.assertTrue(checksum.read_bytes().endswith(b"\r\n"))

    def test_mixed_existing_and_downloaded_archives_keep_the_legacy_order(self):
        inputs = {name: name.encode() for name in client.SETUP}
        pins = {key: pin(value) for key, value in inputs.items()}
        (self.home / bundle.ARM).write_bytes(inputs[bundle.ARM])
        private = self.home / "PRIVATE"
        private.mkdir()
        steam = reference_zip({client.CHANNEL: b"manifest", "part": b"payload"})
        (private / client.CLIENT).write_bytes(steam)
        # The real four-part ZIP crosses the ZIP64 threshold even though no entry does.
        with patch("zipfile.ZIP64_LIMIT", 400):
            expected = reference_zip({**inputs, client.CLIENT: steam})
        self.assertIn(b"PK\x06\x06", expected)
        archives = {client.CLIENT: pin(steam), client.FULL: pin(expected)}

        def transfer(url, path, limit, **kwargs):
            name = url.rsplit("/", 1)[1]
            self.assertNotEqual(name, bundle.ARM)
            self.assertEqual(len(inputs[name]), limit)
            path.write_bytes(inputs[name])
            return 0, 200, limit, 100

        with patch("zipfile.ZIP64_LIMIT", 400), patch.dict(client.ARCHIVES, archives), \
                patch.object(client, "SETUP", pins), \
                patch.object(client, "curl", side_effect=transfer) as mock:
            client.main(self.args + ["--fetch-runtime"])
        self.assertEqual(mock.call_count, 2)
        self.assertEqual((private / client.FULL).read_bytes(), expected)

    def test_client_from_34_parts_is_stable_after_cache_only_rebuild(self):
        blocks = ['"linuxarm64"', '{', f'\t"version" "{client.BUILD}"']
        parts = {}
        for index in reversed(range(34)):
            data = f"fixture {index}".encode()
            vz = index % 2
            name = f"part_{index}.zip." + ("vz." if vz else "") + f"{index:040x}"
            if vz:
                name += f"_{len(data)}"
            parts[name] = data
            field, checksum = ("zipvz", "sha2vz") if vz else ("file", "sha2")
            blocks.extend([f'\t"part_{index}"', '\t{', f'\t\t"{field}" "{name}"',
                           f'\t\t"{checksum}" "{pin(data)[1]}"', f'\t\t"size" "{len(data)}"', '\t}'])
        manifest = "\n".join([*blocks, "}"]).encode()
        entries = {client.CHANNEL: manifest, **dict(sorted(parts.items()))}
        expected = reference_zip(entries)

        def transfer(url, path, limit, **kwargs):
            data = entries[url.rsplit("/", 1)[1]]
            path.write_bytes(data)
            return 0, 200, len(data), 100

        target = self.home / "PRIVATE" / client.CLIENT
        with patch.object(client, "MANIFEST", pin(manifest)[1]), \
                patch.dict(client.ARCHIVES, {client.CLIENT: pin(expected)}):
            with patch.object(client, "curl", side_effect=transfer) as mock:
                client.main(self.args + ["--client-only"])
                self.assertEqual(mock.call_count, 35)
            self.assertEqual(target.read_bytes(), expected)
            target.unlink()
            client.main(self.args + ["--offline", "--client-only"])
            self.assertEqual(target.read_bytes(), expected)

    def test_interruption_before_checksum_publish_is_recoverable(self):
        target = self.home / client.CLIENT
        self.path.write_bytes(b"abc")
        expected = reference_zip({"file": b"abc"})
        items = {self.path: pin(b"abc")}
        publish = bundle.publish_new

        def interrupted(tmp, dst):
            if dst.suffix == ".sha256":
                raise OSError("interrupted")
            publish(tmp, dst)

        with patch.dict(client.ARCHIVES, {client.CLIENT: pin(expected)}):
            with patch.object(bundle, "publish_new", side_effect=interrupted), self.assertRaises(OSError):
                client.pack(target, items)
            self.assertEqual(target.read_bytes(), expected)
            checksum = target.with_suffix(".zip.sha256")
            self.assertFalse(checksum.exists())
            self.path.unlink()
            client.pack(target, items)
            self.assertEqual(checksum.read_text(), f"{pin(expected)[1]}  {target.name}\n")

    def test_unverified_zip_cannot_become_the_selected_import(self):
        target = self.home / client.CLIENT
        self.path.write_bytes(b"abc")
        with self.assertRaises(ValueError):
            client.pack(target, {self.path: pin(b"abc")})
        self.assertFalse(target.exists())
        self.assertFalse(target.with_suffix(".zip.sha256").exists())
        tmp = target.with_suffix(".zip.partial")
        with patch.dict(client.ARCHIVES, {client.CLIENT: pin(tmp.read_bytes())}):
            client.pack(target, {self.path: pin(b"abc")})
        with ZipFile(target) as z:
            self.assertEqual(z.read("file"), b"abc")
        self.assertTrue(target.with_suffix(".zip.sha256").read_text().startswith(client.digest(target)))

    def test_import_constants_match_android(self):
        pico = Path(__file__).resolve().parents[2] / "app/src/main/java/com/droiddeck/launcher/pico/PicoSteam.kt"
        text = pico.read_text(encoding="utf-8")
        size, sha = client.ARCHIVES[client.CLIENT]
        self.assertIn(f'const val FILE = "{client.CLIENT}"', text)
        self.assertIn(f'const val SIZE = {size}L', text)
        self.assertIn(f'const val SHA = "{sha}"', text)
        self.assertEqual(set(client.RUNTIME_SOURCES), set(client.SETUP))

    def test_three_in_one_does_not_request_steam(self):
        with patch.object(client, "client_manifest", side_effect=AssertionError("Steam request")), \
             patch.object(client, "receive") as fetch, patch.object(bundle, "create") as build:
            client.main(self.args + ["--runtime-only"])
        build.assert_called_once_with(self.home, full=True)
        self.assertEqual(fetch.call_count, 3)
        for call in fetch.call_args_list:
            self.assertTrue(call.args[3][0].startswith("https://github.com/Droid-Deck/"))
        self.assertFalse((self.home / "PRIVATE").exists())

    def test_three_in_one_offline_does_not_start_download(self):
        with self.assertRaises(ValueError):
            client.main(self.args + ["--runtime-only", "--offline"])
