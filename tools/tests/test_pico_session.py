import os
import shutil
import subprocess
import unittest
from pathlib import Path

SESSION = Path(__file__).resolve().parents[1] / "linuxfs/overlay/usr/local/bin/droiddeck-session"
BASH = os.getenv("DD_TEST_BASH") or shutil.which("bash")


@unittest.skipUnless(BASH, "Bash not available")
class PicoSessionTest(unittest.TestCase):
    def run_shell(self, body, *args):
        env = {k: v for k, v in os.environ.items() if not k.startswith(("DD_", "DBUS_", "BASH_"))}
        return subprocess.run([BASH, "-c", "set +o posix; set -u\n" + body, "session", *args],
                              env=env, capture_output=True, text=True, check=True, timeout=10).stdout.strip()

    def early(self, before):
        source = SESSION.read_text(encoding="utf-8")
        startup = source[source.index("dd_managed_programs="):source.index("step() {")]
        return self.run_shell("""
mode=steam
exec() { printf '%s|%s' "$1" "${DD_HANDOFF-unset}"; exit 0; }
""" + before + "\n" + startup + "\necho inherited")

    def test_early_bus(self):
        cmd, programs = self.early("DD_PICO_MANAGED_BUS=1 DD_SPAWN=test").split("|")
        self.assertEqual("dbus-run-session", cmd)
        names = programs.split(":")
        self.assertIn("dbus-daemon+--nofork", names)
        self.assertIn("droiddeck-session+steam", names)
        self.assertIn("vrwebhelper+--type=renderer", names)
        self.assertNotIn("vrwebhelper", names)
        self.assertNotIn("steamwebhelper", names)

    def test_custom_list_and_fallbacks(self):
        for setup in ("DD_SPAWN=on", "DD_PICO_MANAGED_BUS=1",
                      "DD_PICO_MANAGED_BUS=1 DD_SPAWN=on DD_SPAWN_DAEMONS=0"):
            self.assertEqual("dbus-run-session|unset", self.early(setup))
        prefix = "DD_PICO_MANAGED_BUS=1 DD_SPAWN=test "
        self.assertEqual("dbus-run-session|", self.early(prefix + "DD_HANDOFF=''"))
        self.assertEqual("dbus-run-session|user", self.early(prefix + "DD_HANDOFF=user"))
        self.assertEqual("inherited", self.early(prefix + "DBUS_SESSION_BUS_ADDRESS=existing"))
        self.assertEqual("inherited", self.early(prefix + "mode=desktop"))

    def test_lean_vr_hands_off_only_the_text_bridge(self):
        prefix = "DD_PICO_MANAGED_BUS=1 DD_SPAWN=test "
        normal = self.early(prefix)
        self.assertNotIn("droiddeck-text-input", normal)
        lean = prefix + "DD_PICO_LEAN_VR=1 "
        self.assertEqual(normal + ":droiddeck-text-input", self.early(lean))
        self.assertEqual("dbus-run-session|unset", self.early(lean + "DD_SPAWN_DAEMONS=0"))
        self.assertEqual("dbus-run-session|custom", self.early(lean + "DD_HANDOFF=custom"))

    def test_session_status(self):
        source = SESSION.read_text(encoding="utf-8")
        start = source.index("run_gamescope() {")
        runner = source[start:source.index("\n}", start) + 2]
        test = runner + r"""
unset XDG_RUNTIME_DIR
gamescope() {
    actual=$BASHPID
    saved=$DD_STEAM_EXIT_FILE
    [ -z "$2" ] || echo "$2" > "$saved"
    return "$1"
}
before=$BASHPID
run_gamescope "$@" >/dev/null
rc=$?
[[ "$actual" == "$before" && ! -e "$saved" ]] || exit 9
echo "$rc"
"""
        for compositor, steam, expected in [(0, "0", 0), (1, "0", 1), (1, "7", 7), (0, "137", 137),
                                             (42, "", 42), (42, "999", 42), (4, "bad", 4)]:
            with self.subTest(compositor=compositor, steam=steam):
                self.assertEqual(str(expected), self.run_shell(test, str(compositor), steam))


if __name__ == "__main__":
    unittest.main()
