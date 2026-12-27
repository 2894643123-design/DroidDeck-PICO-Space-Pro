import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("budget", Path(__file__).resolve().parents[1] / "pico/process_budget.py")
budget = importlib.util.module_from_spec(spec)
spec.loader.exec_module(budget)


class ProcessBudgetTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.home = Path(tmp.name)
        for mock in (patch.object(Path, "home", return_value=self.home),
                     patch.dict(os.environ, {}, clear=True), patch.object(budget.time, "sleep"),
                     patch.object(budget.subprocess, "run", side_effect=self.run_ctl)):
            mock.start()
            self.addCleanup(mock.stop)
        self.device = dict(model="B3110", serial="private-usb", serialno="private-id",
                           transports=["private-usb"], reservation={"status": "available"})
        self.devices = [self.device]
        self.raw, self.effective, self.monitor, self.override = "null", 32, "null", ""
        self.flags = "0 0 0"
        self.session = dict(phase="IDLE", running=False)
        self.polls = iter(["0 0 1", "1 0 1", "0 0 1", "0 0 1"])
        self.trace, self.writes = [], []
        self.unconfirmed = {}
        self.fault = None
        self.guarded = self.armed = self.handoff = self.lost = False

    def run_ctl(self, command, *, env, cwd, capture_output, timeout):
        self.assertEqual(command[:2], [sys.executable, str(budget.ROOT / "tools/droiddeckctl")])
        self.assertEqual(env["DROIDDECK_PACKAGE"], budget.PACKAGE)
        self.assertTrue(capture_output and timeout > 0)
        self.assertFalse(self.lost)
        args = command[2:]
        kind = args[0]
        self.trace.append(kind)

        def out(payload, rc=0):
            text = payload if isinstance(payload, str) else json.dumps({"ok": not rc, **payload})
            return subprocess.CompletedProcess(command, rc, text.encode(), b"private-diagnostics")

        if kind == "devices":
            return out(dict(devices=self.devices))
        self.assertEqual(env["ADB_SERIAL"], "private-usb")
        if kind == "reserve":
            self.assertNotIn("--adopt", args)
            return out(dict(deviceSerial="private-usb", lease="private-lease"))
        self.assertEqual(env["DD_LEASE"], "private-lease")
        if kind == "release":
            return out({}, self.fault == "release")
        if kind == "hold":
            self.guarded = True
            if self.armed:
                if self.fault == "lost":
                    self.lost = True
                    return out({"error": {"code": "DEVICE_RESERVED"}}, 1)
                if self.fault == "handoff":
                    self.handoff = True
                if self.fault == "disconnect":
                    raise OSError("private-disconnected")
            return out(dict(reservation=dict(status="reserved", remaining=900, handoffRequested=self.handoff,
                                             waiting=["owner"] if self.fault == "queue" else [])))
        self.assertTrue(self.guarded)
        self.guarded = False
        if args == ["--new-work-seconds", "60", "state"]:
            self.assertTrue(self.flags.endswith("1"))
            return out(dict(session=self.session))
        if kind == "--new-work-seconds":
            self.assertFalse(self.handoff)
            self.assertEqual(args[:2], ["--new-work-seconds", "20"])
            args = args[2:]
        else:
            self.assertIn(args[-1], (budget.SNAPSHOT, budget.restore_command("null"), budget.restore_command("32")))
        self.assertEqual(args[:-1], ["adb", "shell"])
        script = args[-1]
        if self.unconfirmed.get(script, 0):
            self.unconfirmed[script] -= 1
            if self.fault == "handoff-on-retry":
                self.fault = "handoff"
            return out("", 1)
        if script == budget.SNAPSHOT:
            if self.fault == "missing-package":
                return out("", 2)
            return out(f"{self.raw}\n{self.monitor}\nproperty={self.override}\n"
                       f"  max_phantom_processes={self.effective}\n{self.flags}")
        if script == budget.POLL:
            if self.fault == "cancel":
                raise KeyboardInterrupt
            if self.fault == "other":
                self.raw = "48"
            return out(self.raw + "\n" + next(self.polls))
        if self.raw in ("null", "32") and script == budget.arm_command(self.raw):
            self.assertEqual(kind, "--new-work-seconds")
            self.assertEqual(len(self.records()), 1)
            self.assertIn("device_config put activity_manager max_phantom_processes 64", script)
            if self.fault == "race":
                self.raw = "64"
                return out("refused")
            self.writes.append("64")
            self.raw, self.armed = "64", True
            if self.fault != "delayed":
                self.effective = 64
            return out("applied")
        self.assertEqual(self.raw, "64")
        self.assertIn(script, (budget.restore_command("null"), budget.restore_command("32")))
        if self.fault == "changed":
            self.raw = "48"
            return out("changed")
        self.raw = "null" if "device_config delete" in script else "32"
        self.armed = False
        if self.fault != "stale-effective":
            self.effective = 32
        self.writes.append(self.raw)
        return out("restored")

    def records(self):
        return list(self.home.rglob("*.json"))

    def check(self, action, rc=0):
        stream = io.StringIO()
        with contextlib.redirect_stdout(stream), contextlib.redirect_stderr(stream):
            result = budget.main([action])
        self.assertNotIn("private-", stream.getvalue())
        self.assertEqual(result, rc, stream.getvalue())
        return stream.getvalue()

    def test_status_read_only(self):
        self.assertIn("32", self.check("status"))
        self.assertEqual(self.trace[-1], "release")
        self.assertEqual(self.writes, [])
        self.assertFalse(self.records())

    def test_normal_lifecycle(self):
        for original in ("null", "32"):
            with self.subTest(original=original):
                self.raw = original
                self.writes.clear()
                self.polls = iter(["1 0 1", "0 0 1", "1 0 1", "0 0 1", "0 1 1"])
                self.check("next-session")
                self.assertEqual(self.writes, ["64", original])
                self.assertEqual(self.trace[-1], "release")
                self.assertFalse(self.records())

    def test_invalid_devices(self):
        for devices in ([], [self.device, self.device], [dict(self.device, model="wrong")],
                        [dict(self.device, serialno="unknown")], [dict(self.device, reservation={})],
                        [dict(self.device, reservation={"status": "human"})]):
            self.devices = devices
            self.check("next-session", 1)
        self.assertEqual(set(self.trace), {"devices"})

    def test_bounded_reads_recheck_lease(self):
        self.unconfirmed = {budget.SNAPSHOT: 1, budget.POLL: 2}
        self.check("next-session")
        self.assertEqual(self.writes, ["64", "null"])
        self.assertFalse(any(self.unconfirmed.values()))
        self.assertFalse(self.records())

    def test_missing_poll_stops_and_restores(self):
        self.unconfirmed[budget.POLL] = 4
        self.assertIn("只读查询", self.check("next-session", 1))
        self.assertEqual(self.unconfirmed[budget.POLL], 1)
        self.assertEqual(self.writes, ["64", "null"])
        self.assertFalse(self.records())

    def test_no_retry_on_write_or_handoff(self):
        command = budget.arm_command("null")
        self.unconfirmed[command] = 2
        self.check("next-session", 1)
        self.assertEqual(self.unconfirmed[command], 1)
        self.assertFalse(self.writes)
        self.assertFalse(self.records())
        self.unconfirmed = {budget.POLL: 2}
        self.fault = "handoff-on-retry"
        self.check("next-session", 1)
        self.assertEqual(self.unconfirmed[budget.POLL], 1)
        self.assertTrue(self.handoff)
        self.assertEqual(self.writes, ["64", "null"])
        self.assertFalse(self.records())

    def test_exact_target_and_borrowed_lease(self):
        self.devices.append(dict(self.device, serial="different", transports=["different"]))
        self.device["reservation"]["status"] = "reserved"
        os.environ["DD_LEASE"] = "private-lease"
        self.check("next-session", 1)
        os.environ["ADB_SERIAL"] = "private-usb"
        self.check("next-session")
        self.assertNotIn("reserve", self.trace)
        self.assertNotIn("release", self.trace)
        self.assertEqual(self.writes, ["64", "null"])

    def test_block_before_write(self):
        for name, value in (("raw", "64"), ("raw", "30"), ("effective", 64), ("monitor", "false"),
                            ("override", "0"), ("monitor", "unknown"), ("flags", "0 1 1"),
                            ("flags", "1 0 1"), ("flags", "?"), ("fault", "missing-package"), ("fault", "queue")):
            with self.subTest(name=name, value=value), patch.object(self, name, value):
                self.check("next-session", 1)
        self.assertFalse(self.records())
        self.assertEqual(self.writes, [])

    def test_live_session_worker(self):
        self.flags = "0 0 1"
        for state in ({"installing": True}, {"running": True}, {"phase": "PREPARING"}, {"guestPid": 12},
                      {"snapshot": {"saving": True}}):
            with patch.dict(self.session, state):
                self.check("next-session", 1)
        self.assertEqual(self.writes, [])
        self.check("next-session")

    def test_cancel_timeout_and_failed_activation(self):
        for fault, code in (("cancel", 130), ("timeout", 1), ("delayed", 1), ("handoff", 1)):
            with self.subTest(fault=fault), patch.object(budget.time, "monotonic", side_effect=[0, 181]):
                self.fault = fault
                self.writes.clear()
                self.check("next-session", code)
                self.assertEqual(self.writes, ["64", "null"])
                self.assertFalse(self.records())
                self.assertEqual(self.trace[-1], "release")

    def test_no_blind_restore(self):
        self.raw = "64"
        self.check("restore", 1)
        self.assertEqual(self.writes, [])

    def test_disconnect_and_recovery(self):
        self.fault = "disconnect"
        self.assertIn("restore", self.check("next-session", 1))
        self.assertEqual(self.writes, ["64"])
        record, = self.records()
        self.assertNotIn("private-", record.read_text())
        self.fault = None
        self.check("next-session", 1)
        with patch.dict(self.device, serialno="other-id"):
            self.check("restore", 1)
        self.assertEqual(self.writes, ["64"])
        self.check("restore")
        self.assertEqual(self.writes, ["64", "null"])
        self.assertFalse(self.records())

    def test_lost_lease_stops_immediately(self):
        self.fault = "lost"
        self.check("next-session", 1)
        self.assertTrue(self.lost and self.records())
        self.assertEqual(self.writes, ["64"])

    def test_restore_must_be_verified(self):
        self.fault = "stale-effective"
        self.check("next-session", 1)
        self.assertEqual(len(self.records()), 1)
        self.effective = 32
        self.check("restore")
        self.assertFalse(self.records())
        self.assertEqual(self.writes, ["64", "null"])

    def test_concurrent_change(self):
        for fault, code in (("race", 1), ("other", 1), ("changed", 0)):
            self.fault, self.raw, self.effective = fault, "null", 32
            self.writes.clear()
            self.check("next-session", code)
            self.assertFalse(self.records())
            self.assertEqual(self.writes, [] if fault == "race" else ["64"])
            self.assertEqual(self.raw, "64" if fault == "race" else "48")

    def test_release_error_is_visible(self):
        self.fault = "release"
        self.check("status", 1)

    def test_allow_only_known_system_commands(self):
        for original in ("null", "32"):
            scripts = [budget.arm_command(original), budget.restore_command(original), budget.SNAPSHOT, budget.POLL]
            for script in scripts:
                self.assertNotRegex(script, r"settings (put|delete)|setprop|set_sync_disabled|am start|am force-stop")
                self.assertIn("ro.product.model", script)
                self.assertIn(f"pm path {budget.PACKAGE}", script)
        with self.assertRaises(budget.Refused):
            budget.restore_command("null; false")
