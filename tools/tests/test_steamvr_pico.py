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
        self.enterContext(patch.dict(update.__globals__, {"REQUEST": self.request}))

    def apply(self, slim=True):
        with patch.dict(os.environ, {"DD_PICO_SLIM_VR": "1" if slim else "0"}):
            update("apply", self.settings, self.backup)
        return json.loads(self.settings.read_text())

    def restore(self):
        update("restore", self.settings, self.backup)
        self.assertFalse(self.backup.exists())
        return json.loads(self.settings.read_text())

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
