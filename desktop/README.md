# Tiviate Desktop Preview

This is an early, experimental desktop port. It currently provides a desktop window, local M3U/M3U8 import, channel listing, and basic stream playback through Qt Multimedia.

## Download

The GitHub Actions workflow publishes Windows x64 installer + portable ZIP and a Linux x86_64 Flatpak bundle as a **pre-release** named Desktop Preview.

## Current limitations

- This preview is not feature-equivalent to Android.
- Playback currently uses Qt Multimedia, not the planned embedded libVLC backend. This is a temporary functional baseline so the first build can be exercised; the backend will be replaced behind the desktop playback boundary.
- Xtream Codes, Stalker, XMLTV/EPG, favourites, search, settings, and Android-compatible backup/restore are not implemented yet.
- Windows preview targets Windows 10/11. Windows 7/8.1 compatibility needs a separate legacy toolchain and clean-machine testing; do not assume this Qt 6 build supports them.
- Use test playlists first. IPTV streams and provider-specific formats vary.

## Build

Requires Qt 6.5+ with Widgets, Multimedia, and MultimediaWidgets, plus CMake 3.21+.

```sh
cmake -S desktop -B build -DCMAKE_BUILD_TYPE=Release
cmake --build build --config Release
```

Android sources and the Android release workflow are kept separate.
