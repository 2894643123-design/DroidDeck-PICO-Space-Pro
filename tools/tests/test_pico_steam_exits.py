from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest

SESSION = Path(__file__).resolve().parents[1] / "linuxfs/overlay/usr/local/bin/droiddeck-session"
BASH = os.getenv("DD_TEST_BASH") or shutil.which("bash")
START = "    steam_scan_launches() {"
END = "    steam_bring_forward() {"

PREAMBLE = r"""
set +o posix
set -u
HOME=$PWD
steam_client=(fake_steam)
declare -A _dd_ran=()
_dd_exited=
query_status=1
agent_status=4
pgrep() {
    if [ "$1" = -a ]; then
        echo list >> calls
        if [ -s pgrep_data ]; then
            while IFS= read -r row; do printf '%s\n' "$row"; done < pgrep_data
            return 0
        fi
        return 1
    fi
    echo guard >> calls
    return "$query_status"
}
sed() { echo filter >> calls; command sed "$@"; }
fake_agent() { printf 'agent %s\n' "$*" >> calls; return "$agent_status"; }
fake_steam() { printf 'steam %s\n' "$*" >> calls; }
tick() {
    steam_check_exits || :
    printf 'tracked=%s pending=%s\n' "${#_dd_ran[@]}" "${_dd_exited:-0}" >> states
}
"""


@unittest.skipUnless(BASH, "Bash 4.4 or newer required")
class PicoSteamExitTest(unittest.TestCase):
    def setUp(self):
        root = self.enterContext(tempfile.TemporaryDirectory())
        self.root = Path(root)
        self.proc("self", "bash")
        self.proc(1, "bash", "dd-job")

    def proc(self, pid, *args):
        directory = self.root / "proc" / str(pid)
        directory.mkdir(exist_ok=True, parents=True)
        (directory / "cmdline").write_bytes(b"".join(os.fsencode(arg) + b"\0" for arg in args))

    def run_shell(self, script, *args, pico=True):
        env = {k: v for k, v in os.environ.items() if k in ("PATH", "SYSTEMROOT", "WINDIR", "TEMP", "TMP")}
        env["LC_ALL"] = "C"
        if pico:
            env["DD_PICO_MANAGED_BUS"] = "1"
        calls = self.root / "calls"
        calls.write_bytes(b"")
        run = subprocess.run([BASH, "--noprofile", "--norc", "-c", PREAMBLE + script, "session", *args],
                             env=env, cwd=self.root, timeout=15, capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stderr)
        self.assertEqual(run.stderr, "")
        return run.stdout.splitlines(), calls.read_text().splitlines()

    def run_session(self, body, *, pico=True, fallback=""):
        (self.root / "pgrep_data").write_bytes(fallback.encode("utf-8"))
        source = SESSION.read_text(encoding="utf-8")
        functions = source[source.index(START):source.index(END)]
        self.assertEqual(functions.count("steam_scan_launches /proc ran"), 1)
        self.assertEqual(functions.count("/usr/local/bin/droiddeck-agent"), 1)
        functions = functions.replace("steam_scan_launches /proc ran", "steam_scan_launches ./proc ran")
        functions = functions.replace("/usr/local/bin/droiddeck-agent", "fake_agent")
        _, calls = self.run_shell(functions + body, pico=pico)
        return (self.root / "states").read_text().splitlines(), calls

    def launch_requests(self, *ids, pico=True, status=3, lean=False):
        source = SESSION.read_text(encoding="utf-8")
        launch = source[source.index("    steam_launch_game() {"):source.index(START)]
        launch = launch.replace("/usr/local/bin/droiddeck-agent", "fake_agent")
        start = source.index('          if [ -f "$DD_LAUNCH_DIR/steam-game" ]; then')
        end = "\n          fi"
        request = source[start:source.index(end, start) + len(end)]
        script = launch + r"""
DD_LAUNCH_DIR=$PWD
agent_status=$1
DD_PICO_LEAN_VR=$2
shift 2
steam_client=(client --exec "two words")
client() { printf 'client %s|%s|%s|%s\n' "$#" "$1" "$2" "$3" >> calls; }
steam_bring_forward() { echo focus >> calls; }
dd_job() { echo "worker $1" >> calls; "$@" & }
steam_other_game_running() { return 1; }
steam_restart_for() { echo "restart $1" >> calls; }
kill() { echo stop >> calls; }
for id in "$@"; do
    forward_pid=previous
    printf '%s\n' "$id" > steam-game
""" + request + """
    wait
    [ ! -e steam-game ] || exit 1
done
"""
        return self.run_shell(script, str(status), str(int(lean)), *ids, pico=pico)[1]

    def test_lean_vr_keeps_the_same_focus_check_in_a_session_worker(self):
        for pico in (True, False):
            expected = ["client 3|--exec|two words|steam://rungameid/438100", "stop", "focus"]
            expected += ["worker steam_bring_forward"] if pico else ["agent --steam-shortcut-state 438100 6"]
            self.assertCountEqual(self.launch_requests("438100", lean=True, pico=pico), expected)

    def test_pico_app_ids_preserve_client_arguments_and_focus(self):
        ids = ["1", "438100", "4294967295"]
        clients = [f"client 3|--exec|two words|steam://rungameid/{app}" for app in ids]
        self.assertCountEqual(self.launch_requests(*ids), clients + ["stop", "focus"] * len(ids))

    def test_large_ids_and_non_pico_still_check_shortcuts(self):
        for pico, game in [(True, "4294967296"), (True, "18446744073709551615"), (False, "438100")]:
            with self.subTest(pico=pico, game=game):
                self.assertCountEqual(self.launch_requests(game, pico=pico), [
                    f"agent --steam-shortcut-state {game} 6", f"client 3|--exec|two words|steam://rungameid/{game}",
                    "stop", "focus"])

    def test_missing_shortcut_still_uses_restart_path(self):
        game = "9223372036888330240"
        self.assertCountEqual(self.launch_requests(game, status=4), [
            f"agent --steam-shortcut-state {game} 6", f"restart {game}", "stop", "focus"])

    def test_invalid_requests_do_not_change_focus_or_launch(self):
        self.assertEqual(self.launch_requests("", "0", "01", "-1", "438100/", "18446744073709551616", "9" * 21), [])

    def test_focus_matches_first_matching_line_and_last_numeric_key(self):
        cases = [
            (None, 2), ('{"focusedApp":null}', 2), ('{"focusedApp":"438100"}', 2),
            ('{"focusedApp":769}', 1), ('{"focusedApp":769, "focusedApp"\t: 438100}', 0),
            ('{"focusedApp":438100}\n{"focusedApp":769}', 0),
            ('{"title":"synthetic-title' + "x" * 131072 + '","focusedApp":438100}', 0),
            ('{"focusedApp":null}\n{"focusedApp":438100}', 0), ('{"focusedApp":\n438100}', 2),
        ]
        for i, (data, _) in enumerate(cases):
            folder = self.root / f"focus-{i}" / "agent"
            folder.mkdir(parents=True)
            if data is not None:
                (folder / "focus.json").write_bytes(data.encode())
        source = SESSION.read_text(encoding="utf-8")
        focus = source[source.index("        dd_game_focused() {"):source.index("        dd_memory_tick() {")]
        script = focus + r"""
head() { echo head >> calls; command head "$@"; }
_dd_apps=" 438100 1234"
for DD_LAUNCH_DIR in focus-*; do
    dd_game_focused
    echo "$?"
    [[ ${BASH_REMATCH[0]:-} != *synthetic-title* ]] || exit 1
done
DD_LAUNCH_DIR=focus-0
dd_game_focused 7; echo "$?"
DD_DESKTOP=1
dd_game_focused; echo "$?"
"""
        for pico in (True, False):
            with self.subTest(pico=pico):
                states, calls = self.run_shell(script, pico=pico)
                self.assertEqual(states, [str(state) for _, state in cases] + ["7", "0"])
                self.assertCountEqual(calls, [] if pico else ["filter", "head"] * (len(cases) + 1))

    def test_steady_vrchat_starts_no_helpers(self):
        self.proc(42, "reaper", "SteamLaunch", "AppId=438100", "--", "VRChat.exe")
        states, calls = self.run_session("for ((i=0; i<20; ++i)); do tick; done")
        self.assertEqual(states, ["tracked=0 pending=0"] * 20)
        self.assertEqual(calls, [])

    def test_idle_starts_no_helpers(self):
        self.proc(12)
        self.proc(20, "name", "notSteamLaunch", "AppId=3111111111")
        self.proc(21, "name", "SteamLaunch", "AppId=abc")
        (self.root / "proc/17").mkdir()
        states, calls = self.run_session("tick; tick; tick")
        self.assertEqual(states, ["tracked=0 pending=0"] * 3)
        self.assertEqual(calls, [])

    def test_scan_keeps_arguments_local(self):
        self.proc(42, "mock-private-prefix", "SteamLaunch", "AppId=438100", "mock-private-suffix")
        states, calls = self.run_session(
            r"""[[ preset =~ (preset) ]]; tick; [[ ${BASH_REMATCH[0]} = preset && -z ${args+x} && -z ${line+x} ]]""")
        self.assertEqual(states, ["tracked=0 pending=0"])
        self.assertEqual(calls, [])

    def test_normal_game_delays_shortcut_restart_until_two_empty_samples(self):
        self.proc(22, "reaper", "SteamLaunch", "AppId=2147483648")
        self.proc(23, "reaper", "SteamLaunch AppId=438100")
        states, calls = self.run_session("tick; : > proc/22/cmdline; tick; : > proc/23/cmdline; tick; tick")
        self.assertEqual(states, ["tracked=1 pending=0"] * 2 + ["tracked=1 pending=1", "tracked=0 pending=0"])
        self.assertEqual(calls, ["agent --steam-shortcut-state 9223372036888330240 3", "guard", "steam -shutdown"])
        self.assertTrue((self.root / ".dd-restart-lost").exists())

    def test_multiple_shortcuts_and_duplicates(self):
        self.proc(30, "reaper", "SteamLaunch", "AppId=2147483647")
        self.proc(31, "steam", "reaper SteamLaunch AppId=2147483648")
        self.proc(32, "steam", "reaper SteamLaunch AppId=2147483648")
        self.proc(33, "steam", "reaper SteamLaunch AppId=4294967295")
        states, calls = self.run_session("tick; tick")
        self.assertEqual(states, ["tracked=2 pending=0"] * 2)
        self.assertEqual(calls, [])

    def test_last_match_and_numeric_limits(self):
        self.proc(34, "reaper", "SteamLaunch", "AppId=2147483648", "SteamLaunch", "AppId=438100")
        self.proc(35, "reaper", "SteamLaunch", "AppId=999999999999999999999")
        self.proc(36, "SteamLaunch", "AppId=0000000008")
        self.proc(37, "reaper", "SteamLaunch", "AppId=4294967296")
        self.proc(38, "reaper", "SteamLaunch", "AppId=4294967295")
        states, calls = self.run_session("tick")
        self.assertEqual(states, ["tracked=1 pending=0"])
        self.assertEqual(calls, [])

    def test_game_returns_after_first_empty_sample(self):
        self.proc(22, "reaper", "SteamLaunch", "AppId=2147483648")
        states, calls = self.run_session(
            r"""tick; : > proc/22/cmdline; tick; printf 'reaper\0SteamLaunch\0AppId=438100\0' > proc/22/cmdline; tick""")
        self.assertEqual(states, ["tracked=1 pending=0", "tracked=1 pending=1", "tracked=1 pending=0"])
        self.assertEqual(calls, [])

    def test_missing_proc_falls_back(self):
        (self.root / "proc/self/cmdline").unlink()
        states, calls = self.run_session("tick", fallback="72 reaper SteamLaunch AppId=3000000000\n")
        self.assertEqual(states, ["tracked=1 pending=0"])
        self.assertCountEqual(calls, ["list", "filter"])

    def test_no_readable_processes_falls_back(self):
        self.proc(1)
        states, calls = self.run_session("tick", fallback="99 reaper SteamLaunch AppId=3000000000\n")
        self.assertEqual(states, ["tracked=1 pending=0"])
        self.assertCountEqual(calls, ["list", "filter"])

    def test_non_pico_keeps_original_query(self):
        self.proc(42, "reaper", "SteamLaunch", "AppId=3000000000")
        states, calls = self.run_session("tick; tick", pico=False)
        self.assertEqual(states, ["tracked=0 pending=0"] * 2)
        self.assertCountEqual(calls, ["list", "filter"] * 2)

    def test_guard_sees_new_launch(self):
        self.proc(22, "reaper", "SteamLaunch", "AppId=2147483648")
        _, calls = self.run_session("tick; : > proc/22/cmdline; query_status=0; tick; tick")
        self.assertEqual(calls[-1], "guard")
        self.assertFalse((self.root / ".dd-restart-lost").exists())

    def test_guard_error_never_restarts_and_retries(self):
        self.proc(22, "reaper", "SteamLaunch", "AppId=2147483648")
        states, calls = self.run_session(
            "tick; : > proc/22/cmdline; query_status=2; tick; tick; query_status=127; tick; tick")
        self.assertEqual(calls.count("guard"), 2)
        self.assertEqual(states[-1], "tracked=1 pending=0")
        self.assertNotIn("steam -shutdown", calls)
        self.assertFalse((self.root / ".dd-restart-lost").exists())

    def test_shortcut_kept(self):
        self.proc(22, "reaper", "SteamLaunch", "AppId=2147483648")
        states, calls = self.run_session("agent_status=0; tick; : > proc/22/cmdline; tick; tick")
        self.assertEqual(states[-1], "tracked=0 pending=0")
        self.assertEqual(calls, ["agent --steam-shortcut-state 9223372036888330240 3"])


if __name__ == "__main__":
    unittest.main()
