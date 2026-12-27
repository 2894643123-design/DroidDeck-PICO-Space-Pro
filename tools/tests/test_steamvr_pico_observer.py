import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "linuxfs/overlay/usr/local/bin/droiddeck-steamvr"
BASH = os.environ.get("DD_TEST_BASH") or shutil.which("bash")
OBSERVER = "/usr/local/bin/droiddeck-vrc-scene"
SPAWN = "/usr/local/bin/droiddeck-spawn"


@unittest.skipUnless(BASH, "Bash not available")
class PicoObserverTest(unittest.TestCase):
    def route(self, **options):
        body = SCRIPT.read_text(encoding="utf8").split("start_vrc_observer() {", 1)[1].split("\n}", 1)[0]
        body = body.replace("/run/droiddeck/", "./").replace(f"-x {OBSERVER}", '"$program" = 1')
        body = body.replace(f"-x {SPAWN}", '"$spawn" = 1').replace("exec /usr/local/bin/", "emit /usr/local/bin/")
        source = """
set -u
state=.
running() { [ "$tries" -ge "$delay" ]; }
alive() { [ "$1" = vrcompositor ] && [ "$compositor" = 1 ]; }
sleep() { :; }
emit() { printf "%s %s" "$DD_VRC_SCENE_ATTEMPTS" "$*" > called; exit 0; }
start_vrc_observer() {
""" + body + """
}
start_vrc_observer
wait
"""
        env = dict(os.environ, DD_SPAWN_DAEMONS="1", DDNATV_ROOT="guest", DD_SPAWN="socket",
                   DD_SPAWN_SESSION="3", delay="0", compositor="1", program="1", spawn="1")
        marker = options.pop("marker", "droiddeck-vrc-perf")
        env.update(options)
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            if marker:
                (folder / marker).touch()
            (folder / "active").touch()
            result = folder / "called"
            result.touch()
            subprocess.run([BASH, "-c", source], cwd=folder, env=env, check=True, timeout=10)
            return result.read_text()

    def test_one_worker_with_a_shared_startup_budget(self):
        self.assertEqual(f"60 {SPAWN} -- {OBSERVER}", self.route())
        self.assertEqual(f"1 {SPAWN} -- {OBSERVER}", self.route(delay="59", marker="droiddeck-vrc-perf"))

    def test_no_redundant_observer_without_ready_runtime_or_opt_in(self):
        for options in (dict(marker=""), dict(marker="droiddeck-vrc-vrs"), dict(delay="60"),
                        dict(compositor="0"), dict(program="0")):
            with self.subTest(options=options):
                self.assertEqual("", self.route(**options))

    def test_direct_exec_if_managed_launch_is_unavailable(self):
        for options in (dict(DD_SPAWN_DAEMONS="0"), dict(DDNATV_ROOT=""), dict(DD_SPAWN=""),
                        dict(DD_SPAWN_SESSION="0"), dict(DD_SPAWN_SESSION="abc"), dict(spawn="0")):
            with self.subTest(options=options):
                self.assertEqual(f"44 {OBSERVER}", self.route(delay="16", **options))
