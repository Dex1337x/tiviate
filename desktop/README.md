# Tiviate Desktop

An experimental Qt 6 desktop companion for Tiviate. This branch is a work-in-progress and is not yet feature-equivalent to Android.

## Current desktop functionality

- Tiviate-inspired dark navy/cyan desktop interface.
- Import local M3U/M3U8 files and remote M3U/M3U8 URLs.
- Optional HTTP Basic authentication for remote playlist downloads. Credentials are sent in the request header and are not embedded in the URL.
- Parse channel names, group-title, tvg-logo and tvg-id metadata, plus EXTGRP group markers. A CTest parser suite covers quoted attributes, commas in names/groups and orphan URL lines.
- Browse and search channels, filter provider groups, and persist favourites/recent channel identifiers with QSettings.
- Saved playlist manager for local M3U files and remote URLs, plus remembered Xtream server/user and Stalker portal entries. Passwords and Stalker MAC addresses are deliberately requested again instead of being written to ordinary settings.
- Xtream Codes login, live category/channel loading, VOD movie/series categories, movie information, season/episode listing and VOD playback URL generation.
- Stalker/Ministra MAG handshake, profile request, live channel loading and on-demand stream-link requests.
- XMLTV download, channel display-name aliases, programme title/subtitle/description/category parsing, time-zone offset conversion, Now/Next display and a per-channel full schedule dialog. A saved non-tokenized EPG URL is refreshed periodically.
- Optional dynamically loaded libVLC backend with Qt Multimedia fallback. Windows packaging attempts to include the VLC runtime and plugins; Linux Flatpak currently relies on the Qt Multimedia fallback unless libVLC is installed in its runtime environment.
- Visible on-screen Play/Pause, Stop, Mute, Volume and Fullscreen controls.
- Keyboard controls: Ctrl+O to add a playlist, Space to play/pause, Ctrl+M to mute, F11 for fullscreen and Esc to leave fullscreen.
- Focusable controls and optional Qt Gamepad mappings for A=Play/Pause, B=Stop, X=Fullscreen, Y=Mute and D-pad channel/group navigation.
- Window size and position are remembered.

## Known limitations — not a release-complete desktop player

- New VOD, EPG, saved-source and libVLC work has not yet passed the latest Windows/Linux CI build or real-provider playback tests. Treat these features as experimental until CI and manual testing pass.
- VOD currently covers Xtream movie and series browsing only. It does not yet include Stalker VOD, catch-up, full search/filter/sort options, watch progress, favourites or continue-watching.
- Saved-source management is basic. It does not yet provide encrypted OS credential-vault integration, per-source EPG settings, import/export or robust source editing.
- XMLTV still needs broader fixture coverage, compressed-feed verification, large-guide performance testing, authenticated-feed handling and provider-specific matching tests.
- libVLC is loaded dynamically. Windows packaging is being tested; Linux and macOS runtime bundling and video-surface validation remain outstanding. Playback still needs testing against different codecs, protocols, stream headers and provider behaviours.
- Controller support depends on Qt Gamepad being available and the controller being detected by the operating system. The on-screen buttons remain available for mouse/touch.
- Stalker behavior needs testing against representative portals. Do not use real credentials in bug reports or sample fixtures.
- Settings, profiles, parental controls, backup/restore, recordings, multi-view and Android-compatible sync remain outstanding.

## Build and packages

The GitHub Actions workflow builds a Windows x64 installer and portable ZIP plus a Linux x86_64 Flatpak preview. A successful CI build verifies compilation and packaging only; it does not prove that provider logins or live streams work against every service.

Windows builds target Windows 10/11. Windows 7/8.1 would require a separate compatibility build and validation.

Android source files and the Android release workflow are intentionally kept separate while desktop development is in progress.
