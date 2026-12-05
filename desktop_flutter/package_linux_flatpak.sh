#!/usr/bin/env bash
# Build and locally install-test Tiviate's Flatpak bundle from a Flutter release bundle.
set -euo pipefail

if [[ $# -lt 2 || $# -gt 3 ]]; then
  echo "Usage: $0 <version> <flutter-linux-bundle> [output.flatpak]" >&2
  exit 2
fi

version="$1"
bundle="$(realpath "$2")"
script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
upstream="$script_dir/../upstream"
manifest="$script_dir/flatpak/com.tiviate.desktop.yml"
context="$script_dir/flatpak/.build-context"
repo_dir="$script_dir/flatpak/.flatpak-repo"
build_dir="$script_dir/flatpak/.flatpak-build"
output="$PWD/Tiviate-$version-linux-x86_64.flatpak"
if [[ $# -eq 3 ]]; then output="$3"; fi

if [[ ! "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+([+~.-][A-Za-z0-9.+~-]+)?$ ]]; then
  echo "Version must be a Debian-compatible semantic version" >&2
  exit 2
fi
if [[ ! -x "$bundle/tiviate" || ! -d "$bundle/data" || ! -d "$bundle/lib" ]]; then
  echo "Not a complete Tiviate Flutter Linux bundle: $bundle" >&2
  exit 1
fi

for tool in flatpak flatpak-builder; do
  command -v "$tool" >/dev/null || { echo "Required tool missing: $tool" >&2; exit 1; }
done

for required in \
  "$upstream/linux/mpv/iptvs_overlay.lua" \
  "$upstream/linux/mpv/fonts/Inter-Regular.ttf" \
  "$upstream/linux/mpv/fonts/Inter-SemiBold.ttf" \
  "$upstream/linux/mpv/fonts/MaterialIcons-Regular.otf" \
  "$upstream/macos/Runner/Assets.xcassets/AppIcon.appiconset/app_icon_512.png"; do
  [[ -s "$required" ]] || { echo "Required Flatpak asset missing: $required" >&2; exit 1; }
done

rm -rf "$context" "$repo_dir" "$build_dir"
trap 'rm -rf "$context" "$build_dir" "$repo_dir"' EXIT
mkdir -p "$context/bin" "$context/share/iptvs/fonts" \
  "$context/share/applications" "$context/share/icons/hicolor/512x512/apps"

# Keep Flutter's executable, data and relative lib/ directory together.
cp -a "$bundle/." "$context/bin/"
cp "$upstream/linux/mpv/iptvs_overlay.lua" "$context/share/iptvs/overlay.lua"
cp "$upstream/linux/mpv/fonts/Inter-Regular.ttf" \
  "$upstream/linux/mpv/fonts/Inter-SemiBold.ttf" \
  "$upstream/linux/mpv/fonts/MaterialIcons-Regular.otf" \
  "$context/share/iptvs/fonts/"
cp "$upstream/macos/Runner/Assets.xcassets/AppIcon.appiconset/app_icon_512.png" \
  "$context/share/icons/hicolor/512x512/apps/com.tiviate.desktop.png"

cat > "$context/share/applications/com.tiviate.desktop.desktop" <<'DESKTOP'
[Desktop Entry]
Type=Application
Name=Tiviate
Comment=Live TV, movies and series
Exec=tiviate %U
Icon=com.tiviate.desktop
Categories=AudioVideo;Video;Player;
Terminal=false
StartupWMClass=com.tiviate.desktop
Keywords=IPTV;TV;Video;Player;
DESKTOP

flatpak remote-add --user --if-not-exists flathub \
  https://dl.flathub.org/repo/flathub.flatpakrepo

flatpak-builder --user --force-clean --install-deps-from=flathub \
  --repo="$repo_dir" "$build_dir" "$manifest"

install -d "$(dirname -- "$output")"
flatpak build-bundle \
  --runtime-repo=https://dl.flathub.org/repo/flathub.flatpakrepo \
  --arch=x86_64 "$repo_dir" "$output" com.tiviate.desktop

test -s "$output"
flatpak install --user --noninteractive --assumeyes --bundle "$output"
flatpak info --user com.tiviate.desktop
flatpak uninstall --user --noninteractive --assumeyes com.tiviate.desktop
echo "Created and install-tested $output"
