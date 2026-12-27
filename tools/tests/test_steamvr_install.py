import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SOURCE = Path(__file__).resolve().parents[1] / 'linuxfs/overlay/usr/local/bin/droiddeck-steamvr'


@unittest.skipUnless(os.name == 'posix' and shutil.which('flock'), 'requires the guest-style POSIX file locks')
class SteamVrInstallTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.state = self.root / 'run/droiddeck-steamvr'
        self.state.mkdir(parents=True)
        self.target = self.root / 'opt/steamvr'
        self.startup = self.target / 'bin/linuxarm64/vrstartup'
        self.commands = self.root / 'commands'
        self.commands.mkdir()
        self.helper = self.root / 'droiddeck-steamvr'
        shutil.copyfile(SOURCE, self.helper)
        self.helper.chmod(0o755)
        self.environment = dict(HOME=str(self.root), XDG_RUNTIME_DIR=str(self.state.parent),
                                DROIDDECK_VR_DIR=str(self.root / 'driver'), STEAMVR=str(self.target),
                                PATH=str(self.commands) + os.pathsep + os.defpath, FAILURE='')
        self.command('pgrep', 'exit 1')
        self.command('curl', '''
            echo call >> "$HOME/downloads"
            [ "$FAILURE" != download ] || exit 1
            while [ "$#" -gt 1 ] && [ "$1" != -o ]; do shift; done
            [ "$1" = -o ] && echo mock > "$2"
        ''')
        self.command('sha256sum', 'cat >/dev/null; [ "$FAILURE" != checksum ]')
        self.command('zstd', 'echo mock')
        self.command('tar', '''
            cat >/dev/null
            [ "$FAILURE" != extract ] || exit 1
            [ "$2" = -C ] && [ -n "$3" ] || exit 2
            bin=$3/opt/steamvr/bin/linuxarm64
            mkdir -p "$bin" || exit 1
            case "$FAILURE" in
                missing) exit 0 ;;
                directory) mkdir "$bin/vrstartup" ;;
                *) printf '#!/bin/sh\\nexit 0\\n' > "$bin/vrstartup" && chmod 755 "$bin/vrstartup" ;;
            esac
        ''')

    def command(self, name, script):
        path = self.commands / name
        path.write_text('#!/bin/sh\n' + script + '\n', encoding='utf-8')
        path.chmod(0o755)

    def invoke(self, action, success=True, failure=''):
        result = subprocess.run(['sh', str(self.helper), action], env=dict(self.environment, FAILURE=failure),
                                capture_output=True, text=True, timeout=8)
        self.assertEqual(result.returncode == 0, success, result.stdout + result.stderr)
        if not success:
            self.assertNotIn('SteamVR installed in', result.stdout)
        return result.stdout

    def status(self, installed, installing):
        self.assertEqual(self.invoke('status').strip(),
                         f'installed={installed} running=0 installing={installing} driver=0')

    def test_interrupted_install_recovers_with_orphaned_marker_and_lock_file(self):
        (self.state / 'installing').touch()
        (self.state / 'install.lock').touch()
        self.status(0, 0)
        self.invoke('install')
        self.assertTrue(self.startup.is_file())
        self.status(1, 0)
        self.invoke('install')
        self.assertEqual((self.root / 'downloads').read_text().splitlines(), ['call'])

    def test_live_lock_blocks_duplicate_even_without_marker(self):
        import fcntl
        with (self.state / 'install.lock').open('a') as handle:
            fcntl.flock(handle, fcntl.LOCK_EX)
            self.status(0, 1)
            self.assertIn('already installing', self.invoke('install'))
            self.assertFalse((self.root / 'downloads').exists())
        self.status(0, 0)

    def test_active_session_is_untouched(self):
        (self.state / 'active').touch()
        self.invoke('install', success=False)
        self.assertTrue((self.state / 'active').exists())
        self.assertFalse((self.root / 'downloads').exists())

    def test_ready_runtime_does_not_fork_an_install_lock_probe(self):
        self.invoke('install')
        (self.state / 'active').touch()
        self.command('flock', 'echo "$*" >> "$HOME/probes"')
        self.status(1, 0)
        self.assertFalse((self.root / 'probes').exists())

    def test_errors_never_look_installed_and_verified_cache_is_reusable(self):
        for failure in ('download', 'checksum', 'extract', 'missing', 'directory'):
            with self.subTest(failure=failure):
                self.invoke('install', success=False, failure=failure)
                self.status(0, 0)
                self.assertFalse(self.target.exists())
                self.assertFalse(list(self.target.parent.glob('.droiddeck-steamvr.*')))
        self.invoke('install', failure='download')
        self.status(1, 0)

    def test_directory_is_not_an_executable_and_failed_move_preserves_existing_tree(self):
        self.startup.mkdir(parents=True)
        self.status(0, 0)
        self.invoke('install', success=False)
        self.assertTrue(self.startup.is_dir())
        self.status(0, 0)

    def test_invalid_destination_is_preserved(self):
        self.target.parent.mkdir()
        self.target.write_text('keep')
        self.invoke('install', success=False)
        self.assertEqual(self.target.read_text(), 'keep')
        self.assertFalse((self.root / 'downloads').exists())
        self.status(0, 0)
