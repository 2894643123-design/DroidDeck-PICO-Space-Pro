#!/bin/bash
set -eu
umask 022
cache=$1
manifest=steam_client_steamdeck_publicbeta_linuxarm64
steam_root="$HOME/.local/share/Steam"
package="$steam_root/package"
version=1793740892
fail() { echo "DDP-ERROR $1"; exit 1; }
case "$cache" in /root/.dd-pico-client-*) ;; *) fail path ;; esac
cd "$cache"
[ ! -f "$HOME/.dd-steam-repair" ] || fail repair
[ ! -e "$steam_root/steamrtarm64/steam" ] || [ -f "$package/.dd-pico-installing" ] || fail installed
[ ! -e "$package/droiddeck-syncing" ] || fail syncing
[ ! -e "$package/droiddeck-installed" ] && [ ! -e "$package/bannerlator-installed" ] || fail existing
echo "DDP-STEP archives"
unzip -q ./parts.zip || fail archives
[ -s "$manifest" ] || fail manifest
echo "DDP-STEP client"
mkdir -p "$package"
touch "$package/.dd-pico-installing"
python3 -I -B "$cache/preapply.py" "$cache" "$steam_root" "$cache/$manifest" "$manifest" || fail preapply
[ -s "$package/$manifest.installed" ] || fail index
[ -s "$steam_root/steamrtarm64/steam" ] || fail binary
echo "DDP-STEP check"
chmod -R a+x "$steam_root/steamrtarm64" "$steam_root/linuxarm64"
mkdir -p "$HOME/.steam"
link() {
    if [ -L "$2" ] || [ -e "$2" ]; then return; fi
    ln -s "$1" "$2"
}
link "$steam_root/steamrtarm64" "$steam_root/steamrtarm32"
link "$steam_root" "$HOME/.steam/root"
link "$steam_root" "$HOME/.steam/steam"
link "$steam_root/steamrtarm64" "$HOME/.steam/bin64"
link "$steam_root/linux64" "$HOME/.steam/sdk64"
link "$steam_root/linuxarm64" "$HOME/.steam/sdkarm64"
link "$steam_root/steamrtarm64" "$HOME/.steam/binarm64"
link "$steam_root/linux32" "$HOME/.steam/sdk32"
[ -x "$steam_root/steamrtarm64/steam" ] || fail permissions
cp -f "$cache/$manifest" "$package/$manifest.manifest"
printf '%s\n' steamdeck_publicbeta > "$package/beta"
printf '%s\n' "$version" > "$package/droiddeck-cached"
printf '%s\n' "$version" > "$package/droiddeck-installed"
rm -f "$package/.dd-pico-installing"
echo "DDP-STEP ready"
