import runpy
import stat
import subprocess
import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch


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


class PicoIsaacTraceTest(unittest.TestCase):
    args = ["/proton", "waitforexitandrun", "/game/isaac-ng.exe"]
    prefix = "/tmp/dd-isaac-ab12_123"

    def setUp(self):
        self.messages = []
        if sys.platform == "win32":
            self.enterContext(patch.dict(probe.__globals__, {"pico_isaac_flags": lambda root, parts: None}))
        self.env = {"SteamAppId": "250900", "SteamGameId": "250900", "WINEPREFIX": "/original/pfx",
                    "STEAM_COMPAT_DATA_PATH": "/original", "DD_PICO_ISAAC_TRACE": "basic",
                    "DD_DEBUG_DIR": "/existing", "STEAM_COMPAT_TOOL_PATHS": "/tool"}
        self.enterContext(patch.dict(probe.__globals__, {"say": self.messages.append}))
        self.enterContext(patch("os.path.isfile", return_value=True))
        self.enterContext(patch("os.access", return_value=True))
        directory = self.enterContext(patch("tempfile.TemporaryDirectory"))
        directory.return_value.__enter__.return_value = self.prefix
        self.mkdir = self.enterContext(patch("os.mkdir"))
        self.process = self.enterContext(patch("subprocess.Popen"))
        self.wait = self.process.return_value.__enter__.return_value.wait
        self.wait.return_value = 31

    def test_temporary_renderer_modes(self):
        for mode in ("wow64-egl-test", "x86-egl-test", "arm64-test", "wow64-test", "x86-test", "arm64-window-test"):
            args = dict(self.env, DD_PICO_ISAAC_RENDERER=mode)
            self.assertEqual(31, probe(args.copy(), self.args))
            child = self.process.call_args.kwargs["env"]
            self.assertNotIn("DD_DEBUG_DIR", child)
            self.assertEqual(self.prefix, child["STEAM_COMPAT_DATA_PATH"])
            self.assertEqual("0", child["PROTON_LOG"])
            self.assertEqual("-all", child["WINEDEBUG"])
            self.assertEqual("-egl-" in mode, child.get("WINE_USE_EGL") == "1")
            if not mode.startswith("arm64"):
                self.assertEqual(mode.startswith("wow64"), child["PROTON_USE_WOW64"] == "1")
        self.mkdir.assert_not_called()

    def test_progress_and_return_code(self):
        self.wait.side_effect = [subprocess.TimeoutExpired("test", 1)] * 4 + [-9]
        self.assertEqual(-9, probe(dict(self.env, DD_PICO_ISAAC_RENDERER="arm64-test"), self.args))
        self.assertEqual([15, 20, 30, 30, None], [x.kwargs.get("timeout") for x in self.wait.call_args_list])
        self.assertEqual(4, sum("rc=running" in line for line in self.messages))
        self.assertIn("rc=-9", self.messages[-1])

    def test_extra_args_never_enable_full_logging(self):
        env = dict(self.env, DD_PICO_ISAAC_RENDERER="wow64-test", DD_PICO_ISAAC_TRACE="proton")
        probe(env, self.args + ["-private"])
        self.assertEqual("0", self.process.call_args.kwargs["env"]["PROTON_LOG"])
        self.assertNotIn("-private", "".join(self.messages))
        self.mkdir.assert_not_called()

    def test_private_gate_and_redaction(self):
        private = fex["pico_isaac_private"]
        env = dict(self.env, STEAM_COMPAT_DATA_PATH=self.prefix, DD_PICO_ISAAC_PRIVATE=self.prefix)
        self.assertTrue(private(env, self.args))
        self.assertFalse(private(dict(env, SteamAppId="438100"), self.args))
        self.assertFalse(private(env, self.args[:2]))
        for path in ("/original", self.prefix + "/../outside", "", self.prefix + "-other"):
            self.assertFalse(private(dict(env, DD_PICO_ISAAC_PRIVATE=path, STEAM_COMPAT_DATA_PATH=path), self.args))
        data = b"User=hidden LOAD C000007B shader intro MainMenu glXBadFBConfig"
        self.assertEqual("glx-bad-config,bad-image,shader,intro,menu", fex["pico_isaac_markers"](data))
        self.assertEqual("present", fex["pico_isaac_markers"](b"other text"))

    def test_refuses_links_and_special_files(self):
        for mode, links in ((stat.S_IFLNK, 1), (stat.S_IFREG, 2), (stat.S_IFIFO, 1), (stat.S_IFDIR, 1)):
            fs = SimpleNamespace(O_RDONLY=0, O_CLOEXEC=4, O_NOFOLLOW=1, O_DIRECTORY=2, O_NONBLOCK=8,
                                 open=Mock(side_effect=[10, 11]), close=Mock(), read=Mock(),
                                 fstat=Mock(return_value=SimpleNamespace(st_mode=mode, st_nlink=links)))
            flags = fex["pico_isaac_flags"]
            with patch.dict(flags.__globals__, {"os": fs}):
                self.assertIsNone(flags(self.prefix, ("log.txt",)))
            fs.read.assert_not_called()


if __name__ == "__main__":
    unittest.main()
