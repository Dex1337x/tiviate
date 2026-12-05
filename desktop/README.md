# Tiviate Desktop

Cross-platform desktop port for the existing Tiviate Android project.

## Status

Early development. The Android application remains the stable product and is not changed by this desktop branch.

## Targets

- Windows 7–11: installer and portable ZIP (x64 initially)
- Linux: Flatpak (x86_64 initially)

Windows 7 support is a hard compatibility constraint. The chosen compiler, Qt and media runtime versions must be pinned and tested on Windows 7 before claiming support. A single executable cannot be assumed to run on every Windows release without compatible runtime dependencies.

## First implementation milestones

1. Desktop shell and navigation.
2. M3U/M3U8 local and URL import.
3. Channel list, groups and favourites.
4. Playback engine and playback controls.
5. Xtream/Stalker provider support, reusing compatible core logic where practical.
6. XMLTV EPG and VOD/catch-up/recording/multi-view capabilities.
7. Import/export compatible with the Android backup format.
8. Windows installer, portable package and Linux Flatpak.
9. Automated release builds and compatibility testing.

## Architecture direction

The repository's `core` module is Kotlin/JVM with a Java 17 toolchain and contains reusable M3U, XMLTV, Xtream, Stalker, matching and catch-up logic. The desktop implementation should evaluate reusing this module via a JVM desktop UI before duplicating parsers and provider logic. The media player is platform-specific and needs a desktop playback backend.

The initial UI/player prototype may use Qt and LibVLC if Windows 7 compatibility proves better, but this decision must be validated with a working build on the target operating systems.

## Compatibility and safety rules

- Do not change the existing Android app or its release workflow as part of desktop development.
- Preserve the Android backup JSON schema; add versioned migration only when required.
- Never commit playlist URLs, provider credentials, signing keys or personal backups.
- Preserve upstream licence, NOTICE and attribution requirements.
- Do not advertise a feature or OS as supported until it has been built and tested.
