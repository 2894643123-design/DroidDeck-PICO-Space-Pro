"""B3110 单次 Steam 会话临时子进程上限。仅通过项目预约工具操作，默认 status 只读。"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import signal
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = "io.github.droiddeckspace.pico"
KEY = "activity_manager max_phantom_processes"
CHECK = f"""set -e
[ "$(getprop ro.product.model)" = B3110 ]
[ "$(getprop ro.build.version.sdk)" -ge 34 ]
apk=$(pm path {PACKAGE})
case "$apk" in package:*) ;; *) exit 2 ;; esac
"""
ACTIVITY = f"""sv=$(dumpsys activity services {PACKAGE})
case "$sv" in *"ACTIVITY MANAGER SERVICES"*) ;; *) exit 2 ;; esac
run=0 busy=0 app=0
if printf '%s\\n' "$sv" | grep -Eq 'ServiceRecord.*[.]session[.]SessionService'; then run=1; fi
if printf '%s\\n' "$sv" | grep -Eq 'ServiceRecord.*(Install|Download|SteamSetup|SyncthingService|StoreService|GuestWorker[0-9])'; then busy=1; fi
tasks=$(ps -A -o NAME)
case "$tasks" in *NAME*) ;; *) exit 2 ;; esac
if printf '%s\\n' "$tasks" | grep -Eq '^(steam|steamwebhelper|vrserver|vrcompositor|wineserver|VRChat[.]exe|isaac-ng[.]exe|Beat Saber[.]exe)$'; then busy=1; fi
if pidof {PACKAGE} >/dev/null; then app=1; fi
"""
READ = f"""raw=$(device_config get {KEY})
global=$(settings get global settings_enable_monitor_phantom_procs)
override=$(getprop persist.sys.fflag.override.settings_enable_monitor_phantom_procs)
value=$(dumpsys activity settings | grep -w max_phantom_processes)
"""
SNAPSHOT = CHECK + ACTIVITY + READ + """printf '%s\\n' "$raw" "$global" "property=$override" "$value" "$run $busy $app" """
POLL = CHECK + ACTIVITY + f"""raw=$(device_config get {KEY})
printf '%s\\n' "$raw" "$run $busy $app" """


class Refused(RuntimeError):
    pass


class UnconfirmedRead(Refused):
    pass


def require(ok, reason="无法核实设备状态，操作已停止。"):
    if not ok:
        raise Refused(reason)


class Controller:
    def __init__(self):
        self.env = dict(os.environ, DROIDDECK_PACKAGE=PACKAGE)
        self.owned = self.handoff = self.lost = False

    def invoke(self, *args):
        try:
            p = subprocess.run([sys.executable, str(ROOT / "tools/droiddeckctl"), *args],
                               env=self.env, cwd=ROOT, capture_output=True, timeout=80)
            text = p.stdout.decode("utf-8").strip()
            if b"Personal handoff requested" in p.stderr:
                self.handoff = True
            if (p.returncode == 1 and not text and not self.handoff and
                    args[:4] == ("--new-work-seconds", "20", "adb", "shell") and args[4:] in ((POLL,), (SNAPSHOT,))):
                raise UnconfirmedRead("受保护的只读查询未返回结果，无法确认设备状态。")
            if not p.returncode and "adb" in args:
                return text
            data = json.loads(text)
            require(isinstance(data, dict))
        except (OSError, ValueError, subprocess.TimeoutExpired):
            raise Refused("设备控制工具未返回可确认的结果。") from None
        if p.returncode or data.get("ok") is not True:
            error = (data.get("error") or {}).get("code")
            if error == "RESERVATION_UNCONFIRMED" and data.get("lease") and data.get("deviceSerial") == self.env.get("ADB_SERIAL"):
                self.env["DD_LEASE"] = data["lease"]
                self.owned = True
            if error == "DEVICE_RESERVED" and args[0] == "hold":
                self.lost = True
            if error == "DEVICE_RESERVED" and "handoff" in text.lower():
                self.handoff = True
            raise Refused("预约、连接或设备操作未获确认，未继续。")
        return data

    def claim(self, purpose="PICO Steam session"):
        target = self.env.get("ADB_SERIAL") or self.env.get("ANDROID_SERIAL")
        require(target or not self.env.get("DD_LEASE"), "复用预约时必须同时指定 ADB_SERIAL。")
        groups = self.invoke("devices").get("devices", [])
        if target:
            groups = [g for g in groups if target in g.get("transports", [])]
        require(len(groups) == 1, "请只连接一台已授权的 B3110，或用 ADB_SERIAL 指定确切设备。")
        g = groups[0]
        status = (g.get("reservation") or {}).get("status")
        require(g.get("model") == "B3110" and isinstance(g.get("serialno"), str) and
                g["serialno"].strip().lower() not in ("", "null", "unknown", "0") and g.get("serial") and
                g["serial"] in g.get("transports", []),
                "无法确认已授权的 B3110。")
        self.identity = hashlib.sha256(("DD-USB-v1/" + g["serialno"]).encode()).hexdigest()
        self.env["ADB_SERIAL"] = target or g["serial"]
        if not self.env.get("DD_LEASE"):
            require(status == "available", "设备忙或已有预约，本次不接管。")
            claim = self.invoke("reserve", "--agent", "DroidDeck", "--purpose", purpose)
            require(claim.get("deviceSerial") == self.env["ADB_SERIAL"] and claim.get("lease"))
            self.env["DD_LEASE"] = claim["lease"]
            self.owned = True
        else:
            require(status == "reserved", "请先核实当前设备的预约。")
        self.guard()

    def guard(self, cleanup=False):
        require(not self.lost, "预约已失效，请重新预约后恢复。")
        info = self.invoke("hold", "--minutes", "15").get("reservation", {})
        require(info.get("status") == "reserved" and info.get("remaining", 0) > 0)
        if info.get("handoffRequested"):
            self.handoff = True
        if not cleanup:
            require(not self.handoff and not info.get("waiting"), "收到交接请求，结束本次操作。")

    def shell(self, script, cleanup=False):
        # A handoff stops new work. Finishing a previously issued change still uses the lease guard.
        gate = () if cleanup else ("--new-work-seconds", "20")
        for attempt in range(3):
            self.guard(cleanup)
            try:
                return self.invoke(*gate, "adb", "shell", script)
            except UnconfirmedRead:
                # A second client using the same lease can advance its revision before dispatch.
                if attempt == 2 or self.lost or self.handoff:
                    raise
                time.sleep(.15 * (attempt + 1))

    def idle(self):
        self.guard()
        data = self.invoke("--new-work-seconds", "60", "state")
        session = data.get("session") or {}
        return (session.get("phase") == "IDLE" and session.get("running") is False and
                not session.get("installing") and not session.get("guestPid") and
                not (session.get("snapshot") or {}).get("saving") and not (data.get("agent") or {}).get("guest"))

    def close(self):
        if (self.owned or self.handoff) and not self.lost:
            self.invoke("release")


def snapshot(ctl, cleanup=False):
    lines = ctl.shell(SNAPSHOT, cleanup).splitlines()
    require(len(lines) == 5)
    raw, global_flag, prop, value, flags = lines
    match = re.fullmatch(r"\s*max_phantom_processes\s*=\s*(\d+)\s*", value)
    require(re.fullmatch(r"null|\d+", raw) and match and re.fullmatch("[01] [01] [01]", flags))
    monitored = global_flag.lower() in ("null", "true", "1") and prop.lower() in ("property=", "property=true", "property=1")
    return raw, int(match[1]), monitored, flags


def arm_command(original):
    require(original in ("null", "32"))
    return CHECK + ACTIVITY + READ + f"""case "$global/$override" in
null/|null/true|null/1|1/|1/true|1/1|true/|true/true|true/1) ;; *) echo refused; exit 0 ;; esac
if [ "$run$busy" = 00 ] && [ "$raw" = {original} ] &&
   printf '%s\\n' "$value" | grep -Eq '^[[:space:]]*max_phantom_processes[[:space:]]*=[[:space:]]*32[[:space:]]*$' &&
   [ "$(device_config get {KEY})" = {original} ]; then
    device_config put {KEY} 64 >/dev/null
    echo applied
else
    echo refused
fi"""


def restore_command(original):
    require(original in ("null", "32"))
    reset = f"device_config delete {KEY}" if original == "null" else f"device_config put {KEY} 32"
    return CHECK + f"""if [ "$(device_config get {KEY})" = 64 ]; then
    {reset} >/dev/null
    echo restored
else
    echo changed
fi"""


def verify(ctl, original, effective, cleanup=False):
    for _ in range(5):
        raw, current, monitored, _ = snapshot(ctl, cleanup)
        require(raw == original, "系统值已变化，停止核验。")
        if current == effective and (cleanup or monitored):
            return
        time.sleep(0.3)
    raise Refused("无法确认系统已采用预期值。")


class Journal:
    def __init__(self, location, identity):
        self.path = location / (identity + ".json")

    def load(self):
        if not self.path.exists():
            return None
        require(not self.path.is_symlink() and self.path.is_file() and self.path.stat().st_size <= 256)
        record = json.loads(self.path.read_text(encoding="ascii"))
        require(isinstance(record, dict) and record.get("original") in ("null", "32") and
                record.get("device") == self.path.stem and re.fullmatch("[a-f0-9]{24}", record.get("nonce", "")))
        return record

    def create(self, original):
        self.path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        record = {"device": self.path.stem, "original": original, "nonce": secrets.token_hex(12)}
        with os.fdopen(os.open(self.path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as f:
            json.dump(record, f)
            f.flush()
            os.fsync(f.fileno())
        require(self.load() == record)
        return record

    def clear(self, record):
        require(self.load() == record, "本机恢复记录已变化，不再写入。")
        self.path.unlink()


def restore(ctl, journal, record):
    require(record and journal.load() == record, "没有匹配的本机记录，不修改设备。")
    before = record["original"]
    raw, _, _, _ = snapshot(ctl, True)
    if raw == "64":
        require(journal.load() == record)
        result = ctl.shell(restore_command(before), True)
        require(result in ("changed", "restored"))
        if result == "changed":
            raw = snapshot(ctl, True)[0]
    if raw not in ("64", before):
        journal.clear(record)
        print("系统设置已由其他操作改变，保留新值。")
        return
    verify(ctl, before, 32, True)
    journal.clear(record)
    print("已恢复原始设置并核验有效上限为 32。")


def watch(ctl, timeout=180):
    print("已核验上限为 64。请在头显启动 Steam 会话，保持 USB 连接。按 Ctrl+C 可提前恢复。", flush=True)
    deadline = time.monotonic() + timeout
    active = False
    quiet = 0
    while True:
        lines = ctl.shell(POLL).splitlines()
        require(len(lines) == 2 and re.fullmatch("[01] [01] [01]", lines[1]))
        require(lines[0] == "64", "临时上限已变化，结束等待。")
        if lines[1][0] == "1":
            if not active:
                print("已检测到会话，退出后将恢复上限。", flush=True)
            active = True
            quiet = 0
        elif active:
            quiet += 1
            if quiet >= 2:
                return
        elif time.monotonic() >= deadline:
            raise Refused("三分钟内没有检测到会话，取消本次临时设置。")
        time.sleep(3)


def execute(action, ctl, journal):
    record = journal.load()
    if action == "restore":
        restore(ctl, journal, record)
        return
    raw, effective, monitored, flags = snapshot(ctl)
    if action == "status":
        idle = flags[:3] == "0 0" and (flags[-1] == "0" or ctl.idle())
        print(f"B3110，配置 {raw}，有效上限 {effective}，监控{'正常' if monitored else '未确认'}，"
              f"{'空闲' if idle else '忙碌'}，{'有本机恢复记录' if record else '无本机恢复记录'}。")
        return
    require(action == "next-session")
    require(not record, "已有本机记录，请先运行 restore。")
    require(monitored and raw in ("null", "32") and effective == 32, "仅允许从监控正常的系统默认值或 32 临时调整。")
    require(flags[:3] == "0 0" and (flags[-1] == "0" or ctl.idle()), "请先退出会话，等待下载和安装完成。")
    ctl.guard()
    record = journal.create(raw)
    try:
        reply = ctl.invoke("--new-work-seconds", "20", "adb", "shell", arm_command(raw))
        if reply == "refused":
            journal.clear(record)
            record = None
            raise Refused("写入前设备状态已变化，本次未修改。")
        require(reply == "applied")
        verify(ctl, "64", 64)
        watch(ctl)
    finally:
        if record is not None:
            try:
                restore(ctl, journal, record)
            except (Refused, OSError, ValueError, KeyboardInterrupt):
                raise Refused("无法确认已恢复。请在同一电脑重新连接同一头显，运行 restore。") from None


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("status", "next-session", "restore"))
    args = parser.parse_args(argv)
    ctl = Controller()
    try:
        try:
            ctl.claim()
            execute(args.action, ctl, Journal(Path.home() / ".droiddeck" / "pico-budget", ctl.identity))
        finally:
            unwinding = sys.exc_info()[0] is not None
            try:
                ctl.close()
            except Refused:
                if not unwinding:
                    raise
                print("设备未确认预约释放，请在连接恢复后检查预约。", file=sys.stderr)
    except Refused as error:
        print(str(error), file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("已取消。", file=sys.stderr)
        return 130
    except (OSError, ValueError, KeyError, TypeError, AttributeError):
        print("无法校验本机记录或控制工具响应，保留已有记录。", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    for name in ("SIGTERM", "SIGHUP", "SIGBREAK"):
        if hasattr(signal, name):
            signal.signal(getattr(signal, name), signal.default_int_handler)
    raise SystemExit(main())
