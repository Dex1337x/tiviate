# Tiviate Desktop

An experimental desktop companion for Tiviate, styled around the Android/TV app's visual identity: deep navy surfaces, cyan accents, a left navigation rail, playlist groups, a TV guide, and a live preview panel.

## Current functionality
- Import local M3U/M3U8 playlists.
- Browse channels and provider groups.
- Filter channels by name.
- Double-click a channel to play it in the embedded preview.
- Windows x64 installer and portable distribution; Linux Flatpak bundle are produced by GitHub Actions.

## Important status
This is still an early desktop port, not a feature-complete clone of the Android app. The guide currently has placeholder programme information because desktop XMLTV/EPG integration is not implemented. Xtream/Stalker, VOD, recordings, profiles, favourites, parental controls, Android-compatible backup/restore, and the planned embedded libVLC backend are not yet integrated. The current prototype uses Qt Multimedia for playback.

Windows builds target Windows 10/11. Windows 7/8.1 needs a separate compatibility build and testing.

## Build
Requires Qt 6.5+ with Widgets, Multimedia, and MultimediaWidgets, plus CMake 3.21+.

```sh
cmake -S desktop -B build -DCMAKE_BUILD_TYPE=Release
cmake --build build --config Release
```

Android sources and the Android release workflow remain separate and untouched by this desktop branch.
