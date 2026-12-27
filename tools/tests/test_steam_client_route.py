import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

INSTALL = Path(__file__).resolve().parents[1] / 'linuxfs/overlay/usr/local/bin/droiddeck-steam-install'
SHELL = os.environ.get('PICO_TEST_BASH') or shutil.which('bash')


@unittest.skipUnless(SHELL, "Bash required")
class SteamClientRouteTest(unittest.TestCase):
    def test_headset_probe_is_read_only_with_pending_repair_or_installed_client(self):
        with tempfile.TemporaryDirectory() as folder:
            base = Path(folder)
            script = INSTALL.read_text(encoding='utf-8')
            (base / 'installer').write_bytes(script.encode())
            binary = base / '.local/share/Steam/steamrtarm64/steam'
            binary.parent.mkdir(parents=True)
            binary.write_bytes(b'#!/bin/bash\nexit 0\n')
            binary.chmod(0o755)
            command = r'''
set -eu
export HOME="$PWD" XDG_DATA_HOME="$PWD/.local/share"
unset DD_STEAM_CHANNEL
pkg="$XDG_DATA_HOME/Steam/package"
mkdir -p "$pkg"
test -x "$XDG_DATA_HOME/Steam/steamrtarm64/steam"
echo fastly > .dd-pico-client-route
printf 'start\nstart\n' > "$pkg/droiddeck-unconfirmed"
printf '1234\n' > "$pkg/bannerlator-installed"
printf 'old\n' > "$pkg/steam_client_ex_linuxarm64.manifest"
touch .dd-steam-repair
curl() {
    if [[ "$*" = *"--range 0-262143 --max-filesize 262144"* ]]; then
        printf '2 206 262144 144000 0\n0 206 262144 250000 0\n1 200 262144 999000 0\n'
    elif [[ "$*" = *"--parallel"* && "$*" = *"--max-filesize 1048576"* ]]; then
        printf '"version" "1298"\n\t"steam_all"\n\t{\n\t\t"file" "part.zip.%040d"\n\t\t"sha2" "%064d"\n\t\t"size" "3500000"\n\t}\n' 1 1 > "$work/manifest.0"
        printf '0 200 30000 0\n'
    else
        touch unexpected
        return 2
    fi
}
export -f curl
"$BASH" -s -- --pico-route-test < installer
test -f .dd-steam-repair
test "$(cat .dd-pico-client-route)" = fastly
test "$(cat "$pkg/bannerlator-installed")" = 1234
test "$(cat "$pkg/steam_client_ex_linuxarm64.manifest")" = old
test ! -e "$pkg/droiddeck-installed"
test ! -e "$pkg/droiddeck-download"
test ! -e unexpected
mv "$pkg/bannerlator-installed" "$pkg/droiddeck-installed"
rm .dd-steam-repair
"$BASH" -s -- --pico-route-test < installer
test "$(cat "$pkg/droiddeck-installed")" = 1234
test ! -e unexpected
'''
            p = subprocess.run([SHELL, '-s'], cwd=folder, input=command.encode(), capture_output=True, timeout=16)
            out = p.stdout.decode(errors='replace')
            self.assertEqual(0, p.returncode, (out, p.stderr.decode(errors='replace')))
            results = [line for line in out.splitlines() if line.startswith("DDP-ROUTE")]
            self.assertEqual(results, ['DDP-ROUTE default 250000', 'DDP-ROUTE fastly 144000'] * 2)

    def test_two_missing_first_frames_do_not_redownload_an_installed_pico_client(self):
        with tempfile.TemporaryDirectory() as folder:
            script = INSTALL.read_text(encoding='utf-8')
            prefix = script[:script.index('work=$(mktemp -d)')]
            binary = Path(folder) / '.local/share/Steam/steamrtarm64/steam'
            binary.parent.mkdir(parents=True)
            binary.write_bytes(b'#!/bin/sh\nexit 0\n')
            binary.chmod(0o755)
            test = r'''
export HOME="$PWD" XDG_DATA_HOME="$PWD/.local/share"
unset DD_STEAM_CHANNEL
pkg="$XDG_DATA_HOME/Steam/package"
mkdir -p "$pkg" "$XDG_DATA_HOME/Steam/steamrtarm64"
printf 'auto\n' > .dd-pico-client-route
printf 'start\nstart\n' > "$pkg/droiddeck-unconfirmed"
printf '1234\n' > "$pkg/droiddeck-installed"
printf 'valid\n' > "$pkg/steam_client_ex_linuxarm64.manifest"
test -x "$XDG_DATA_HOME/Steam/steamrtarm64/steam" || exit 3
(
''' + prefix + '''
exit 2
)
test "$?" = 0 && test -s "$pkg/droiddeck-installed" &&
test -s "$pkg/steam_client_ex_linuxarm64.manifest" &&
test ! -e "$pkg/droiddeck-download/.repair"
'''
            p = subprocess.run([SHELL, '-s'], cwd=folder, input=test.encode(), capture_output=True, timeout=15)
            self.assertEqual(p.returncode, 0, (p.stdout + p.stderr).decode(errors='replace'))

    def test_verified_cache_retries_unpack_without_another_transfer(self):
        payload = b'cached-bytes'
        checksum = hashlib.sha256(payload).hexdigest()
        filename = 'test.zip.' + 'a' * 40
        with tempfile.TemporaryDirectory() as folder:
            base = Path(folder)
            steam = base / '.local/share/Steam'
            cache = steam / 'package'
            cache.mkdir(parents=True)
            binary = steam / 'steamrtarm64/steam'
            binary.parent.mkdir()
            binary.write_bytes(b'#!/bin/sh\nexit 0\n')
            binary.chmod(0o755)
            (cache / filename).write_bytes(payload)
            (cache / 'droiddeck-syncing').write_bytes(b'101\n')
            (cache / 'droiddeck-installed').write_bytes(b'100\n')
            (cache / 'droiddeck-cached').write_bytes(b'101\n')
            (base / '.dd-pico-client-route').write_bytes(b'auto\n')
            (base / 'fixture').write_bytes((
                '"version" "101"\n\t"test_all"\n\t{\n'
                f'\t\t"file" "{filename}"\n\t\t"sha2" "{checksum}"\n'
                f'\t\t"size" "{len(payload)}"\n\t}}\n'
            ).encode())
            (base / 'installer').write_bytes(INSTALL.read_bytes())
            setup = r'''
set -eu
export HOME="$PWD" XDG_DATA_HOME="$PWD/.local/share" DD_STEAM_PARALLEL=1
export DD_STEAM_PREAPPLY="$XDG_DATA_HOME/Steam/steamrtarm64/steam"
export DD_STEAM_CHANNEL=beta
export SUM=EXPECTED
curl() {
    if [[ "$*" = *"--parallel"* && "$*" != *"--range"* ]]; then
        cp fixture "$work/manifest.0"
        printf '0 200 90000 0\n'
    else
        touch unexpected
        return 1
    fi
}
python3() { printf x >> attempts; [ -e allowed ]; }
chmod() { :; }
ln() { :; }
sha256sum() {
    local digest name
    read -r digest name
    [ "$digest" = "$SUM" ] && [ "$(cat "$name")" = cached-bytes ]
}
export -f curl python3 chmod ln sha256sum
"$BASH" installer --cache
'''.replace('EXPECTED', checksum)
            def attempt():
                return subprocess.run([SHELL, '-s'], cwd=base, input=setup.encode(), timeout=15, capture_output=True)
            first = attempt()
            self.assertNotEqual(first.returncode, 0)
            self.assertTrue((cache / 'droiddeck-syncing').is_file())
            self.assertFalse((cache / 'droiddeck-cached').exists())
            self.assertEqual((cache / filename).read_bytes(), payload)
            (base / 'allowed').touch()
            second = attempt()
            self.assertEqual(second.returncode, 0, (second.stdout, second.stderr))
            self.assertFalse((cache / 'droiddeck-syncing').exists())
            self.assertEqual((cache / 'droiddeck-installed').read_text().strip(), '101')
            self.assertEqual((cache / 'droiddeck-cached').read_text().strip(), '101')
            self.assertEqual((base / 'attempts').read_bytes(), b'xx')
            self.assertFalse((base / 'unexpected').exists())
            self.assertFalse((cache / filename).exists())

    def run_guest(self, snippet, route='auto', workers=False):
        script = INSTALL.read_text(encoding='utf-8')
        helpers = script[script.index('nap() {'):script.index('fetch_manifest() {' if workers else 'parallel=$')]
        setup = r'''
set -eu
export HOME="$PWD"
export DD_STEAM_PARALLEL=4 DD_STEAM_FLOCK=flock
work="$HOME"
cdn_list="https://client-update.steamstatic.com https://client-update.akamai.steamstatic.com https://client-update.fastly.steamstatic.com"
sync=
manifest=steam_client_steamdeck_publicbeta_linuxarm64
file=runtime_linuxarm64.zip.vz.0123456789012345678901234567890123456789_500000
echo "part $file sum 500000" > list
mkdir cache
curl() { echo blocked > unexpected; return 1; }
'''
        text = setup + helpers + '\ncdn_order=($cdn_list)\n' + snippet + '\n[ ! -e unexpected ]\n'
        with tempfile.TemporaryDirectory() as folder:
            if route is not None:
                (Path(folder) / '.dd-pico-client-route').write_bytes((route + '\n').encode('ascii'))
            p = subprocess.run([SHELL, '-s'], cwd=folder, input=text.encode(), capture_output=True, timeout=15)
            self.assertEqual(p.returncode, 0, (p.stdout + p.stderr).decode(errors='replace'))
            return p.stdout.decode().strip()

    def test_speed_probe_uses_complete_ranges_and_preserves_valid_order(self):
        lines = self.run_guest(r'''
curl() {
    [[ "$*" = *"--proto =https --proto-redir =https"* && "$*" = *"--range 0-262143 --max-filesize 262144"* ]] || return 2
    printf '2 206 262144 520000 0\n0 206 262144 120000 0\n1 206 262144 330000 0\n'
}
probe_parts list cache
[ "${cdn_order[*]}" = "${servers[2]} ${servers[1]} ${servers[0]}" ]
''')
        self.assertIn('Steam client route: fastly', lines)

    def test_ignores_html_partial_and_aborted_probes(self):
        self.run_guest(r'''
cdn_order=("${servers[1]}" "${servers[0]}" "${servers[2]}")
curl() { printf '0 200 262144 670000 0\n1 206 1 123456 0\n2 206 262144 800000 28\n'; }
probe_parts list cache
[ "${cdn_order[0]}" = "${servers[1]}" ]
[ ! -e "cache/$file" ]
''')

    def test_bad_responses_do_not_override_a_valid_route(self):
        self.run_guest(r'''
curl() { printf '0 200 262144 770000 0\n1 206 262144 120000 0\n1 206 262144 10000 0\n2 206 262144 300000 35\n'; }
probe_parts list cache
[ "${cdn_order[*]}" = "${servers[1]} ${servers[0]} ${servers[2]}" ]
''')

    def test_a_complete_or_unpacked_part_needs_no_probe(self):
        self.run_guest(r'''
: > "cache/$file.unpacked"
probe_parts list cache
rm "cache/$file.unpacked"
head -c 500000 /dev/zero > "cache/$file"
probe_parts list cache
''')

    def test_manual_routes_are_allowlisted_and_can_fail_over(self):
        for route, index in [('default', 0), ('akamai', 1), ('fastly', 2)]:
            with self.subTest(route=route):
                self.run_guest('probe_parts list cache\n[ "${cdn_order[0]}" = "${servers[%s]}" ]\n'
                               '[ "${#cdn_order[@]}" = 3 ]' % index, route)

    def test_missing_and_untrusted_route_keeps_standard_order(self):
        for setting in (None, 'https://elsewhere.invalid', 'auto fastly', '../x'):
            self.run_guest('probe_parts list cache\n[ "$route" = standard ]\n'
                           '[ "${cdn_order[*]}" = "${servers[*]}" ]', setting)

    def test_quick_failover_leaves_one_slow_network_fallback(self):
        self.run_guest(r'''
transfer_options "${cdn_order[0]}/test"
[ "$quick_switch" = 1 ]
[[ "${limits[*]}" = *"--connect-timeout 6 --speed-limit 65536 --speed-time 12"* ]]
transfer_options "${cdn_order[2]}/test"
[ -z "$quick_switch" ]
[[ "${limits[*]}" = *"--connect-timeout 30 --speed-limit 4096 --speed-time 60"* ]]
''')

    @unittest.skipUnless(shutil.which('flock') and shutil.which('sha256sum'), 'Linux guest utilities required')
    def test_parallel_workers_share_a_verified_replacement(self):
        self.run_guest(r'''
curl() {
    local uri="${@: -1}"
    [[ "$uri" == "${servers[0]}/"* ]] && { printf x >> failed0; printf 503; return 22; }
    [[ "$uri" == "${servers[1]}/"* ]] && { printf x >> failed1; printf 503; return 22; }
    [[ "$uri" == "${servers[2]}/"* ]] || return 3
    printf abc > "$dest"
    printf 200
}
[ "$parallel" = 4 ]
sum=$(printf abc | sha256sum | cut -d' ' -f1)
for k in {1..34}; do printf 'part%d item%d %s 3\n' "$k" "$k" "$sum"; done > parts
run_parallel parts cache || exit 1
for k in {1..34}; do [ "$(cat "cache/item$k")" = abc ]; done
printf 'verified=34 first=%d second=%d\n' "$(wc -c < failed0)" "$(wc -c < failed1)"
for f in failed0 failed1; do
    [ "$(wc -c < "$f")" -le "$parallel" ]
done
''', workers=True)

    def test_only_verified_failover_is_shared_by_fresh_workers(self):
        self.run_guest(r'''
curl() {
    local uri="${@: -1}"
    if [[ "$uri" == "${servers[0]}/"* ]]; then
        printf A >> attempts
        printf 503
        return 22
    elif [[ "$uri" == "${servers[1]}/"* ]]; then
        printf B >> attempts
        printf bad > "$dest"
    else
        printf C >> attempts
        printf yes > "$dest"
    fi
    printf 200
}
sha256sum() {
    local hash path
    read -r hash path
    [ "$hash" = expected ] && [ "$(cat "$path")" = yes ]
}
( fetch_part fetch_one cache/first 3 expected test )
( fetch_part fetch_one cache/next 3 expected test )
[ "$(cat attempts)" = ABCC ]
[ "${cdn_order[*]}" = "${servers[*]}" ]
mkdir fresh
work=$PWD/fresh
( fetch_part fetch_one cache/another 3 expected test )
[ "$(cat attempts)" = ABCCABC ]
''')

    def test_manual_or_unconfigured_route_never_reordered_by_a_worker(self):
        for route in ('default', 'akamai', 'fastly', None):
            with self.subTest(route=route):
                self.run_guest(r'''
printf '%s\n' "${cdn_order[1]}" > "$work/preferred"
attempt() {
    printf '%s\n' "$1" >> attempts
    [ "${1%/*}" != "${cdn_order[0]}" ]
}
fetch_part attempt cache/a 6 expected a
fetch_part attempt cache/b 6 expected b
printf '%s\n' "${cdn_order[0]}/a" "${cdn_order[1]}/a" "${cdn_order[0]}/b" "${cdn_order[1]}/b" > expected
cmp attempts expected
''', route)

    def test_shared_preference_cannot_add_an_untrusted_host_or_lose_slow_fallback(self):
        self.run_guest(r'''
attempt() {
    transfer_options "$1"
    printf '%s %s\n' "${1%/*}" "${quick_switch:-last}" >> attempts
    return 1
}
for hint in "https://example.invalid" "0" "${servers[2]}"; do
    printf '%s\n' "$hint" > "$work/preferred"
    : > attempts
    if fetch_part attempt cache/part 10 expected block; then exit 1; fi
    if [ "$hint" = "${servers[2]}" ]; then
        order=(2 0 1)
    else
        order=(0 1 2)
    fi
    printf '%s 1\n%s 1\n%s last\n' "${servers[order[0]]}" "${servers[order[1]]}" "${servers[order[2]]}" > expected
    cmp attempts expected
done
''')

    def test_cache_hit_and_incomplete_download_do_not_publish_a_route(self):
        self.run_guest(r'''
sha256sum() { cat >/dev/null; }
curl() { printf abc > "$dest"; printf 206; return 28; }
fetch_part fetch_one cache/a 3 expected part
[ ! -e "$work/preferred" ]
fetch_part fetch_one cache/a 3 expected part
[ ! -e "$work/preferred" ]
''')

    def test_partial_file_survives_switch_and_checksum_is_still_required(self):
        self.run_guest(r'''
curl() {
    [[ "$*" = *"-C -"* ]] || return 9
    if [[ "$*" = *"${servers[0]}/$file"* ]]; then
        printf first > "cache/$file"
        printf '200'
        return 28
    fi
    [ "$(cat "cache/$file")" = first ] || return 9
    printf second >> "cache/$file"
    printf '206'
}
sha256sum() {
    local hash path
    read -r hash path
    [ "$hash" = expected ] && [ "$(cat "$path")" = firstsecond ] && : > verified
}
if fetch_one "${servers[0]}/$file" "cache/$file" 11 expected part; then exit 1; fi
[ "$(cat "cache/$file")" = first ]
fetch_one "${servers[1]}/$file" "cache/$file" 11 expected part
[ -f verified ]
''')

    def test_error_response_switches_before_sleep_and_keeps_the_partial(self):
        self.run_guest(r'''
sleep() { echo slept > unexpected; }
curl() { printf x >> attempted; printf 503; return 22; }
echo -n partial > "cache/$file"
if fetch_one "${servers[0]}/$file" "cache/$file" 11 expected part; then exit 1; fi
[ "$(cat attempted)" = x ]
[ "$(cat "cache/$file")" = partial ]
curl() { printf x >> attempted; printf 416; return 22; }
if fetch_one "${servers[1]}/$file" "cache/$file" 11 expected part; then exit 1; fi
[ "$(cat attempted)" = xx ]
[ "$(cat "cache/$file")" = partial ]
transfer_options "${servers[2]}/$file"
if route_error 22 503; then exit 1; fi
''')

    def test_last_route_and_standard_downloads_keep_normal_retries(self):
        for setting in ('auto', None):
            self.run_guest(r'''
delays=(0)
sleep() { printf x >> slept; }
curl() { printf x >> attempted; printf 502; return 22; }
if fetch_one "${servers[2]}/$file" "cache/$file" 11 expected part; then exit 1; fi
[ "$(cat attempted)" = xx ]
[ "$(cat slept)" = x ]
''', setting)

    def test_new_bad_payload_changes_route_after_one_try(self):
        self.run_guest(r'''
curl() { printf x >> attempted; printf 'another' > "cache/$file"; printf 200; }
sha256sum() { return 1; }
printf 'damaged' > "cache/$file"
if fetch_one "${servers[0]}/$file" "cache/$file" 7 expected part; then exit 1; fi
[ "$(cat attempted)" = x ]
[ ! -f "cache/$file" ]
''')

    def test_newest_valid_manifest_and_explicit_sync_match(self):
        self.run_guest(r'''
curl() {
    for item in '0 100' '1 102' '2 105'; do
        set -- $item
        printf '"version" "%s"\n\t"steam_all"\n\t{\n\t\t"file" "base.zip.%040d"\n\t\t"sha2" "%064d"\n\t\t"size" "333333"\n\t}\n' "$2" 1 1 > "$work/manifest.$1"
    done
    printf '2 200 29999 18\n1 200 500 0\n0 200 9000 0\n'
}
probe_manifest
[ "$cdn" = "${servers[1]}" ]
sync=100
probe_manifest
[ "$cdn" = "${servers[0]}" ]
''')

    def test_no_curl_parallel_support_takes_original_fallback(self):
        self.run_guest(r'''
curl() { return 2; }
if probe_manifest; then exit 1; fi
probe_parts list cache
[ "${cdn_order[*]}" = "${servers[*]}" ]
''')

    def test_incomplete_newer_manifest_cannot_displace_a_good_build(self):
        self.run_guest(r'''
curl() {
    printf '"version" "101"\n\t"steam_all"\n\t{\n\t\t"file" "base.zip.%040d"\n\t\t"sha2" "%064d"\n\t\t"size" "333333"\n\t}\n' 1 1 > "$work/manifest.0"
    printf '"version" "102"\n"sha2" "%064d"\n' 1 > "$work/manifest.1"
    printf '"version" "103"\n\t"steam_all"\n\t{\n\t\t"file" "../bad.zip.%040d"\n\t\t"sha2" "%064d"\n\t\t"size" "333333"\n\t}\n' 1 1 > "$work/manifest.2"
    printf '0 200 100 0\n1 200 300 0\n2 200 500 0\n'
}
probe_manifest
[ "$cdn" = "${servers[0]}" ]
''')
