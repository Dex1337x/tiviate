#!/usr/bin/env bash
# Build a native Debian/Ubuntu package from a Flutter Linux release bundle.
set -euo pipefail

if [[ $# -lt 2 || $# -gt 3 ]]; then
  echo "Usage: $0 <version> <flutter-linux-bundle> [output.deb]" >&2
  exit 2
fi

version="$1"
bundle="$(realpath "$2")"
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
upstream="$script_dir/upstream"
output="${3:-$PWD/tiviate-$version-linux-amd64.deb}"

if [[ ! "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+([+~.-][A-Za-z0-9.+~-]+)?$ ]]; then
  echo "Version must be a Debian-compatible semantic version" >&2
  exit 2
fi
if [[ ! -x "$bundle/tiviate" || ! -d "$bundle/data" || ! -d "$bundle/lib" ]]; then
  echo "Not a complete Tiviate Flutter Linux bundle: $bundle" >&2
  exit 1
fi

desktop_file="$upstream/linux/com.gchofficial.iptvs.desktop"
overlay_file="$upstream/linux/mpv/iptvs_overlay.lua"
icon_file="$upstream/macos/Runner/Assets.xcassets/AppIcon.appiconset/app_icon_512.png"
font_dir="$upstream/linux/mpv/fonts"
for required in "$desktop_file" "$overlay_file" "$icon_file" \
  "$font_dir/Inter-Regular.ttf" "$font_dir/Inter-SemiBold.ttf" \
  "$font_dir/MaterialIcons-Regular.otf"; do
  [[ -s "$required" ]] || { echo "Required Tiviate package asset missing: $required" >&2; exit 1; }
done

command -v dpkg-deb >/dev/null
command -v dpkg-shlibdeps >/dev/null
command -v readelf >/dev/null
command -v file >/dev/null

work="$(mktemp -d "${TMPDIR:-/tmp}/tiviate-deb.XXXXXX")"
trap 'rm -rf "$work"' EXIT
root="$work/package"
mkdir -p "$root/DEBIAN" "$root/opt/tiviate/bin" \
  "$root/opt/tiviate/share/iptvs/fonts" \
  "$root/usr/share/applications" \
  "$root/usr/share/icons/hicolor/512x512/apps" \
  "$root/usr/bin"

# Keep Flutter's executable, data and relative lib/ directory together. This
# preserves the $ORIGIN/lib lookup used by the Linux runner and plugins.
cp -a "$bundle/." "$root/opt/tiviate/bin/"
cp "$overlay_file" "$root/opt/tiviate/share/iptvs/overlay.lua"
cp "$font_dir/Inter-Regular.ttf" "$font_dir/Inter-SemiBold.ttf" \
  "$font_dir/MaterialIcons-Regular.otf" "$root/opt/tiviate/share/iptvs/fonts/"
cp "$icon_file" "$root/usr/share/icons/hicolor/512x512/apps/com.tiviate.desktop.png"

# Install a desktop launcher and a PATH entry, both pointing at the packaged
# binary. User configuration remains in the user's home directory on removal.
cat > "$root/usr/bin/tiviate" <<'LAUNCHER'
#!/bin/sh
exec /opt/tiviate/bin/tiviate "$@"
LAUNCHER
chmod 0755 "$root/usr/bin/tiviate"

sed \
  -e 's/^Name=.*/Name=Tiviate/' \
  -e 's/^Comment=.*/Comment=Live TV, movies and series/' \
  -e 's/^Exec=.*/Exec=tiviate %U/' \
  -e 's/^Icon=.*/Icon=com.tiviate.desktop/' \
  -e 's/^StartupWMClass=.*/StartupWMClass=com.tiviate.desktop/' \
  "$desktop_file" > "$root/usr/share/applications/tiviate.desktop"

# Derive Depends from every ELF executable/shared object in the installed
# Flutter bundle. This is more reliable than maintaining a distro-specific
# hand-written list as Flutter plugins and system library SONAMEs evolve.
mapfile -d '' elf_files < <(
  find "$root/opt/tiviate/bin" -type f -print0 |
    while IFS= read -r -d '' candidate; do
      if file -b "$candidate" | grep -q '^ELF '; then
        printf '%s\0' "$candidate"
      fi
    done
)
if [[ ${#elf_files[@]} -eq 0 ]]; then
  echo "No ELF runtime files found in bundle" >&2
  exit 1
fi

# dpkg-shlibdeps requires a debian/control file in its working directory,
# even when -O is used to print the generated dependency substitution.
mkdir -p "$work/debian"
cat > "$work/debian/control" <<'CONTROL'
Source: tiviate
Section: video
Priority: optional
Maintainer: Tiviate Desktop Maintainers <noreply@users.noreply.github.com>
Standards-Version: 4.6.2

Package: tiviate
Architecture: amd64
Description: Tiviate IPTV player for Linux
CONTROL

shlibs_output="$(cd "$work" && dpkg-shlibdeps -O -e "${elf_files[@]}" -l"$root/opt/tiviate/bin/lib" 2>&1)" || {
  echo "$shlibs_output" >&2
  exit 1
}
depends="$(printf '%s\n' "$shlibs_output" | sed -n 's/^shlibs:Depends=//p' | tail -n 1)"
if [[ -z "$depends" ]]; then
  echo "dpkg-shlibdeps did not produce runtime dependencies" >&2
  echo "$shlibs_output" >&2
  exit 1
fi

cat > "$root/DEBIAN/control" <<CONTROL
Package: tiviate
Version: $version
Section: video
Priority: optional
Architecture: amd64
Maintainer: Tiviate Desktop Maintainers <noreply@users.noreply.github.com>
Depends: $depends
Description: Tiviate IPTV player for Linux
 Tiviate provides live TV, movies, series and electronic programme guide
 playback in a native Linux desktop application.
CONTROL

install -d "$(dirname -- "$output")"
dpkg-deb --build --root-owner-group "$root" "$output"
dpkg-deb --info "$output"
echo "Created $output"
