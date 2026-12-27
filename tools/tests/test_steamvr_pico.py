import json
import os
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch

HELPER = Path(__file__).resolve().parents[1] / "linuxfs/overlay/usr/local/bin/droiddeck-steamvr-settings"
update = runpy.run_path(str(HELPER))["update"]


class PicoSteamVrSettingsTest(unittest.TestCase):
    def setUp(self):
        if os.name == "nt":
            self.enterContext(patch.object(os, "O_NOFOLLOW", 0, create=True))
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.settings = Path(folder.name) / "steamvr.vrsettings"
        self.backup = Path(folder.name) / "backup.json"
        self.request = Path(folder.name) / "scale"
        self.perf = Path(folder.name) / "monitor"
        self.target = Path(folder.name) / "render-target"
        self.enterContext(patch.dict(update.__globals__, {"REQUEST": self.request, "PERF_REQUEST": self.perf,
                                                         "TARGET_REQUEST": self.target}))
        self.enterContext(patch.dict(os.environ, {"DD_PICO_MANAGED_BUS": "1", "DD_PICO_FIXED_SCALE": "0"}))

    def apply(self, slim=True):
        with patch.dict(os.environ, {"DD_PICO_SLIM_VR": "1" if slim else "0"}):
            update("apply", self.settings, self.backup)
        return json.loads(self.settings.read_text())

    def monitor(self, slim=True):
        with patch.dict(os.environ, {"DD_PICO_KEEP_VR_MONITOR": "1"}):
            return self.apply(slim)

    def test_monitor_only_does_not_override_normal_mode(self):
        self.assertNotIn("startMonitorFromAppLaunch", self.monitor(False)["steamvr"])
        self.assertEqual({}, self.restore())

    def test_monitor_only_restores_original_or_absent_keys(self):
        for selected in (None, False, True):
            before = {"steamvr": {"other": 3}} if selected is not None else {}
            if selected is not None:
                before["steamvr"]["startMonitorFromAppLaunch"] = selected
            self.settings.write_text(json.dumps(before))
            applied = self.monitor()
            self.assertIs(True, applied["steamvr"]["startMonitorFromAppLaunch"])
            self.assertIs(False, applied["steamvr"]["startDashboardFromAppLaunch"])
            self.assertIs(False, applied["dashboard"]["enableDashboard"])
            self.assertEqual(applied, self.monitor())
            self.assertEqual(before, self.restore())

    def test_monitor_only_migrates_old_backup_and_mode_changes(self):
        self.apply()
        saved = json.loads(self.backup.read_text())
        saved["pico"].pop("monitorApplied", None)
        self.backup.write_text(json.dumps(saved))
        self.assertEqual({}, self.restore())
        self.assertIs(True, self.monitor()["steamvr"]["startMonitorFromAppLaunch"])
        self.assertIs(False, self.apply()["steamvr"]["startMonitorFromAppLaunch"])
        self.assertNotIn("startMonitorFromAppLaunch", self.apply(False)["steamvr"])
        self.assertEqual({}, self.restore())

    def test_monitor_preserves_manual_change_and_vrchat_resolution(self):
        self.request.write_text("60")
        current = self.monitor()
        self.assertEqual(60, current["steam.app.438100"]["resolutionScale"])
        current["steamvr"]["startMonitorFromAppLaunch"] = False
        self.settings.write_text(json.dumps(current))
        self.assertEqual({"steamvr": {"startMonitorFromAppLaunch": False}}, self.restore())

    def test_monitor_rejects_malformed_applied_marker(self):
        self.monitor()
        saved = json.loads(self.backup.read_text())
        saved["pico"]["monitorApplied"] = "no"
        self.backup.write_text(json.dumps(saved))
        before = self.settings.read_bytes(), self.backup.read_bytes()
        for call in (self.monitor, self.restore):
            with self.assertRaises(ValueError):
                call()
            self.assertEqual(before, (self.settings.read_bytes(), self.backup.read_bytes()))

    def restore(self):
        update("restore", self.settings, self.backup)
        self.assertFalse(self.backup.exists())
        return json.loads(self.settings.read_text())

    def test_light_mode_without_debug_or_monitor_restores_original(self):
        before = {"steamvr": {"supersampleManualOverride": False, "supersampleScale": 1.2},
                  "steam.app.438100": {"resolutionScale": 86}}
        self.settings.write_text(json.dumps(before))
        for token in (b'1280x1200\n', b'light-1280x1200\nx', b'light-1280x1200'):
            self.target.write_bytes(token)
            self.assertEqual(1.2, self.apply(False)["steamvr"]["supersampleScale"])
            self.assertEqual(before, self.restore())
        self.target.write_bytes(b'light-1280x1200\n')
        with patch.dict(os.environ, {"DD_PICO_MANAGED_BUS": "0"}):
            self.assertEqual(1.2, self.apply(False)["steamvr"]["supersampleScale"])
            self.assertEqual(before, self.restore())
        settings = self.apply(False)
        self.assertEqual(1.0, settings["steamvr"]["supersampleScale"])
        self.assertIs(settings["steamvr"]["supersampleManualOverride"], True)
        self.assertEqual(86, settings["steam.app.438100"]["resolutionScale"])
        self.assertEqual(before, self.restore())

    def test_manual_scale_requires_debug_monitor_pico_and_explicit_flag(self):
        for marker, pico, request in ((None, "1", "1"), (b'1\n', "1", "1"), (b'trial\n ', "1", "1"),
                                     (b'trial\n', "0", "1"), (b'trial\n', "1", "0")):
            if marker is not None:
                self.perf.write_bytes(marker)
            with patch.dict(os.environ, {"DD_PICO_MANAGED_BUS": pico, "DD_PICO_FIXED_SCALE": request}):
                section = self.apply()["steamvr"]
            self.assertNotIn("supersampleScale", section)
            self.assertNotIn("supersampleManualOverride", section)
            self.assertEqual({}, self.restore())

    def test_manual_scale_restores_existing_preferences_and_per_app_scales(self):
        before = {"steamvr": {"supersampleManualOverride": False, "supersampleScale": 1.35},
                  "steam.app.438100": {"resolutionScale": 87}, "steam.app.620980": {"resolutionScale": 114}}
        self.settings.write_text(json.dumps(before))
        self.request.write_text("60")
        self.perf.write_bytes(b'trial\n')
        with patch.dict(os.environ, {"DD_PICO_FIXED_SCALE": "1"}):
            fixed = self.apply()
            self.assertEqual(fixed, self.apply())
        self.assertIs(fixed["steamvr"]["supersampleManualOverride"], True)
        self.assertEqual(1.0, fixed["steamvr"]["supersampleScale"])
        self.assertEqual(60, fixed["steam.app.438100"]["resolutionScale"])
        self.assertEqual(before["steam.app.620980"], fixed["steam.app.620980"])
        self.assertEqual(before, self.restore())

    def test_manual_scale_interrupted_then_standard_session(self):
        self.perf.write_bytes(b'trial\n')
        with patch.dict(os.environ, {"DD_PICO_FIXED_SCALE": "1"}):
            self.assertIs(self.apply(False)["steamvr"]["supersampleManualOverride"], True)
        standard = self.apply(False)
        self.assertNotIn("supersampleScale", standard["steamvr"])
        self.assertNotIn("supersampleManualOverride", standard["steamvr"])
        self.assertEqual({}, self.restore())

    def test_manual_scale_preserves_edits_and_rejects_invalid_backup(self):
        self.perf.write_bytes(b'trial\n')
        with patch.dict(os.environ, {"DD_PICO_FIXED_SCALE": "1"}):
            fixed = self.apply()
            fixed["steamvr"]["supersampleScale"] = 0.86
            self.settings.write_text(json.dumps(fixed))
            self.assertEqual(fixed, self.apply())
        original = self.backup.read_bytes()
        corrupt = json.loads(original)
        corrupt["fixedScale"]["supersampleManualOverride"] = [1, "bad"]
        self.backup.write_text(json.dumps(corrupt))
        with self.assertRaises(ValueError):
            self.restore()
        self.assertEqual(fixed, json.loads(self.settings.read_text()))
        self.backup.write_bytes(original)
        self.assertEqual({"steamvr": {"supersampleScale": 0.86}}, self.restore())

    def test_vrchat_resolution_affects_one_app_and_restores_exactly(self):
        previous = {'steam.app.438100': {'resolutionScale': 140, 'custom': 1},
                    'steam.app.620980': {'resolutionScale': 100}, 'steamvr': {'supersampleScale': 1.4}}
        self.settings.write_text(json.dumps(previous))
        self.request.write_text("75\n")
        actual = self.apply()
        self.assertEqual({'resolutionScale': 75, 'custom': 1}, actual['steam.app.438100'])
        self.assertEqual(100, actual['steam.app.620980']['resolutionScale'])
        self.assertEqual(1.4, actual['steamvr']['supersampleScale'])
        self.request.write_text("60\n")
        self.assertEqual(60, self.apply()['steam.app.438100']['resolutionScale'])
        self.assertEqual(previous, self.restore())

    def test_game_setting_respects_user_edit_and_missing_sections(self):
        self.request.write_text("45")
        self.assertEqual(45, self.apply(False)['steam.app.438100']['resolutionScale'])
        self.assertEqual({}, self.restore())
        previous = self.apply()
        previous['steam.app.438100']['resolutionScale'] = 97
        self.settings.write_text(json.dumps(previous))
        self.assertEqual(97, self.restore()['steam.app.438100']['resolutionScale'])

    def test_disabled_or_invalid_request_never_sets_resolution(self):
        for value in ('0', 'bad', '120', '75 60', '60' * 6):
            self.request.write_text(value)
            self.assertNotIn('steam.app.438100', self.apply())
            self.restore()

    def test_empty_file_repeated_start_and_stop(self):
        first = self.apply()
        self.assertFalse(first["dashboard"]["enableDashboard"])
        self.assertFalse(first["steamvr"]["startDashboardFromAppLaunch"])
        self.assertFalse(first["steamvr"]["startMonitorFromAppLaunch"])
        self.assertEqual(first, self.apply())
        self.assertEqual({}, self.restore())
        self.assertEqual({}, self.restore())

    def test_restore_unrelated_changes(self):
        initial = {"steamvr": {"startDashboardFromAppLaunch": True, "startMonitorFromAppLaunch": False},
                   "dashboard": {"enableDashboard": True, "other": 3}}
        self.settings.write_text(json.dumps(initial))
        applied = self.apply()
        applied["dashboard"]["other"] = 9
        self.settings.write_text(json.dumps(applied))
        initial["dashboard"]["other"] = 9
        self.assertEqual(initial, self.restore())

    def test_switch_to_full_after_interrupted_session(self):
        self.apply()
        normal = self.apply(slim=False)
        self.assertNotIn("dashboard", normal)
        self.assertNotIn("startDashboardFromAppLaunch", normal["steamvr"])
        self.assertEqual({}, self.restore())

    def test_preserves_explicit_new_single_setting(self):
        applied = self.apply()
        applied["dashboard"]["enableDashboard"] = True
        self.settings.write_text(json.dumps(applied))
        self.assertEqual({"dashboard": {"enableDashboard": True}}, self.restore())

    def test_upgrade_old_backup_then_restore(self):
        self.apply(slim=False)
        self.assertNotIn("pico", json.loads(self.backup.read_text()))
        self.apply()
        self.assertEqual({}, self.restore())

    def test_invalid_preferences_remain_intact(self):
        bad = '{"dashboard": "unexpected"}'
        self.settings.write_text(bad)
        with self.assertRaises(ValueError):
            self.apply()
        self.assertEqual(bad, self.settings.read_text())
        self.assertFalse(self.backup.exists())

    def test_invalid_backup_is_not_replaced(self):
        self.apply()
        before = self.settings.read_text()
        bad = json.loads(self.backup.read_text())
        bad["pico"]["dashboard"]["enableDashboard"] = "bad"
        self.backup.write_text(json.dumps(bad))
        with self.assertRaises(ValueError):
            self.restore()
        self.assertEqual(before, self.settings.read_text())
        self.assertEqual(bad, json.loads(self.backup.read_text()))
