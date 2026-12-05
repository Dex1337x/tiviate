# Tiviate Desktop

An experimental desktop companion for Tiviate. This branch is a work-in-progress and is not yet feature-equivalent to Android.

## Current desktop functionality

- Tiviate-inspired dark navy/cyan Qt 6 interface.
- Import local M3U/M3U8 files and remote M3U/M3U8 URLs.
- Optional HTTP Basic authentication for remote playlist downloads. Credentials are sent in the request header rather than embedded in the URL; they are not currently stored as a reusable source credential.
- Parse channel names, group-title, tvg-logo and tvg-id metadata, plus EXTGRP group markers. A CTest parser suite covers quoted attributes, commas in names/groups and orphan URL lines.
- Browse and search channels, filter provider groups, and persist favourites/recent channel identifiers with QSettings.
- Desktop keyboard controls: Ctrl+O to add a playlist, Space to play/pause the selected channel, Ctrl+M to mute, F11 for fullscreen and Esc to leave fullscreen. Window size and position are remembered.
- Xtream Codes login and live category/channel loading.
- Stalker/Ministra MAG handshake, profile request, live channel loading and on-demand stream-link requests.
- Download XMLTV from a URL, parse programme titles/times and show basic Now/Next information when channel tvg-id values match.
- Basic Qt Multimedia playback with play/pause, stop, mute and volume controls.

## Known limitations — not a release-complete desktop player

- There is no full source library yet: multiple saved accounts, rename/remove/refresh, secure credential storage and per-source settings are outstanding.
- Xtream Movies/Series, Stalker category/genre parity, VOD details/episodes, catch-up, recordings and multi-view are not implemented.
- XMLTV matching is currently limited to the channel's tvg-id; there is no robust alias matching, compressed XMLTV support, scheduled refresh or source-level EPG configuration.
- M3U User-Agent and stream request headers are not fully configurable. Basic authentication currently applies only to the playlist download, not subsequent stream requests.
- Qt Multimedia is a baseline backend. Playback compatibility varies by platform and provider; embedded libVLC and protocol/header parity have not been completed.
- Settings, profiles, parental controls, backup/restore, remote-control navigation and Android-compatible sync are outstanding.
- Provider-specific Stalker behavior needs testing against representative portals. Do not use real credentials in bug reports or sample fixtures.

## Build and packages

The GitHub Actions workflow builds a Windows x64 installer and portable ZIP plus a Linux x86_64 Flatpak preview. A successful CI build verifies compilation and packaging only; it does not prove that provider logins or live streams work against every service.

Windows builds target Windows 10/11. Windows 7/8.1 would require a separate compatibility build and validation.

Android source files and the Android release workflow are intentionally kept separate while desktop development is in progress.
