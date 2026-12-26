import runpy
import sys
import unittest
from pathlib import Path
from unittest.mock import patch


def load():
    path = Path(__file__).resolve().parents[1] / "linuxfs/overlay/usr/local/bin/droiddeck-fex"
    if sys.platform == "win32":
        with patch.dict(sys.modules, {"fcntl": object()}):
            return runpy.run_path(str(path))
    return runpy.run_path(str(path))


fex = load()
graphics = fex["pico_game_graphics"]
probe = fex["pico_isaac_probe"]


class PicoGameGraphicsTest(unittest.TestCase):
    def options(self, mode="egl", app="250900", exe="/The Binding of Isaac Rebirth/isaac-ng.exe",
                verb="waitforexitandrun"):
        env = {"DD_PICO_ISAAC_RENDERER": mode} if mode else {}
        before = env.copy()
        result = graphics(env, app, [exe], ["proton", verb, exe])
        self.assertEqual(before, env)
        return result

    def test_target_game_and_windows_path(self):
        self.assertEqual({"WINE_USE_EGL": "1"}, self.options())
        self.assertEqual({"PROTON_ENABLE_WAYLAND": "1"}, self.options("wayland", exe=r"Z:\dir\ISAAC-NG.EXE"))

    def test_other_titles_or_installers(self):
        for title in ("438100", "620980", "250820", "", None):
            self.assertEqual({}, self.options(app=title))
        for exe in ("", "setup.exe", "installscript.exe", "unrelated-isaac-ng.exe"):
            self.assertEqual({}, self.options(exe=exe))
        self.assertEqual({}, self.options(verb="run"))
        self.assertEqual({}, graphics({}, "250900", [], None))

    def test_no_implicit_changes(self):
        for mode in (None, "", "other", "0"):
            self.assertEqual({}, self.options(mode))

    def test_isaac_architecture_probes_keep_original_x86_tool_and_remove_the_flag(self):
        args = ["proton", "waitforexitandrun", "/isaac-ng.exe"]
        for mode, expected in (("x86-test", "0"), ("wow64-test", "1")):
            env = {"DD_PICO_ISAAC_RENDERER": mode, "SteamAppId": "250900",
                   "WINEPREFIX": "/original/pfx", "STEAM_COMPAT_TOOL_PATHS": "/x86"}
            with patch("tempfile.TemporaryDirectory") as temp, patch("subprocess.call", return_value=0) as call:
                temp.return_value.__enter__.return_value = "/probe"
                self.assertIsNone(probe(dict(env, SteamAppId="438100"), args))
                self.assertEqual(probe(env, args), 0)
                self.assertEqual(call.call_args.args[0][2:], ["proton", *args])
                child = call.call_args.kwargs["env"]
                self.assertEqual(expected, child["PROTON_USE_WOW64"])
                self.assertEqual("/x86", child["STEAM_COMPAT_TOOL_PATHS"])
                self.assertEqual("/probe", child["STEAM_COMPAT_DATA_PATH"])
                self.assertNotIn("WINEPREFIX", child)
                self.assertIsNone(probe(child, args))
                self.assertEqual("/original/pfx", env["WINEPREFIX"])

    def test_probe_isolated_from_original_prefix(self):
        env = {"DD_PICO_ISAAC_RENDERER": "arm64-test", "SteamAppId": "250900",
               "WINEPREFIX": "/original/pfx", "STEAM_COMPAT_DATA_PATH": "/original"}
        args = ["proton", "waitforexitandrun", "/isaac-ng.exe", "-option"]
        with patch("os.path.isfile", return_value=True), patch("os.access", return_value=True), \
                patch("tempfile.TemporaryDirectory") as tmp, patch("subprocess.call", return_value=31) as call:
            tmp.return_value.__enter__.return_value = "/private/temp"
            self.assertEqual(31, probe(env, args))
            self.assertEqual(args[1:], call.call_args.args[0][1:])
            child = call.call_args.kwargs["env"]
            self.assertEqual("/private/temp", child["STEAM_COMPAT_DATA_PATH"])
            self.assertNotIn("WINEPREFIX", child)
            self.assertNotIn("DD_PICO_ISAAC_RENDERER", child)
            self.assertEqual("/original", env["STEAM_COMPAT_DATA_PATH"])
            self.assertEqual("/original/pfx", env["WINEPREFIX"])
        for argv in ([], args[:2], ["proton", "run", "/isaac-ng.exe"],
                     ["proton", "waitforexitandrun", "/setup.exe"]):
            self.assertIsNone(probe(env, argv))
        self.assertIsNone(probe(dict(env, SteamAppId="438100"), args))
        self.assertIsNone(probe({}, args))


if __name__ == "__main__":
    unittest.main()
