# Tiviate Desktop — feature parity roadmap

This roadmap uses the Android Tiviate feature set in the repository's `main`
branch as the reference. The desktop client should bring over as much of the
Android functionality as makes sense for Windows and Linux, while using desktop
patterns (mouse, keyboard, controller, resizable windows) rather than copying
Android-only UI or platform APIs.

This is a product backlog and acceptance specification, not a claim that these
features are already implemented.

## P0 — Core desktop experience

- A real, navigable Settings area with a persistent category sidebar and detail
  panel. Settings must be searchable where practical, saved persistently, and
  grouped rather than presented as one long form.
- Settings categories: General, Playlists/Sources, TV Guide & EPG, Playback,
  Appearance, Keyboard/Remote, Library, Parental Controls, Profiles, Network,
  Backup & Restore, Diagnostics, and About.
- Multiple sources: M3U/M3U8 URL and local file, Xtream Codes, and Stalker/MAG.
  Per-source edit, enable/disable, reorder, refresh, remove, User-Agent and
  category visibility.
- Per-source content loading switches for Live TV, Movies and Series.
- Reliable search, groups, channel list, favourites, global favourites, recent
  channels, manual sorting, hidden/renamed channels and groups.
- Clear in-app sync progress and actionable errors for playlist and guide loads.

## P0 — TV guide and EPG controls

The Android app supports the provider/playlist guide plus user-added XMLTV guides.
The desktop app must expose all of those controls, not just silently use whichever
EPG URL came with a playlist.

- A per-source **Use playlist/provider EPG** switch. It must be possible to turn
  off the playlist's `url-tvg` / `x-tvg-url` guide, an M3U source's configured
  EPG URL, an Xtream panel's `xmltv.php` guide, or a Stalker portal guide.
- When the built-in guide is disabled, any user-added guide URLs must continue
  to work normally.
- Add multiple external XMLTV URLs per source (plain XML, gzip `.gz`, and xz
  `.xz` where supported), with add, edit, rename, remove, reorder and refresh.
- Merge guide sources by priority: first source with a matching programme wins;
  later guides fill gaps and must not overwrite an earlier match.
- Match channels by `tvg-id` first and then channel name. Offer the Android
  options for loose name matching and ID-only matching.
- Manual channel-to-guide assignment, explicit **No guide**, per-channel guide
  time offset, and a global guide time offset.
- Show channels without guide data, clear cached guide data, refresh now, configure
  automatic refresh, and report the last successful update and source errors.
- Handle large XMLTV feeds safely, including compressed feeds, without blocking
  the UI or exhausting memory.

## P1 — Playback and player controls

Port desktop-appropriate Android playback options into a proper settings and
player-options experience:

- Buffer presets (small/fast start through very large/stable), hardware decoding
  with safe fallback, and audio/video decoder preferences where supported.
- Audio track selection, preferred audio language, surround/passthrough controls
  where the OS/device supports them.
- Subtitle selection, preferred language, subtitle delay and subtitle styling.
- Audio synchronisation, aspect/display modes (fit, fill, stretch, 16:9, 4:3),
  zoom, stream quality selection and playback speed.
- Codec, resolution, bitrate, FPS, buffer and dropped-frame statistics overlay.
- Live pause/time-shift where the stream supports it, go-to-live, catch-up/archive,
  sleep timer and resilient auto-reconnect with clear recovery choices.
- Automatic stream-format fallback and per-channel remembered playback choices.
- Keep the player embedded in Tiviate; do not launch external player or console
  windows for normal playback.

## P1 — EPG browsing and library

- Full timeline EPG grid with now/next, programme details, descriptions, progress,
  past/future navigation and jump-to-now.
- Catch-up playback from past programmes when the provider supports it.
- Reminders for upcoming programmes.
- Movies and Series library for compatible Xtream and M3U sources: posters,
  metadata, search, genres, Continue Watching, resume, watchlist/favourites,
  seasons/episodes and next-episode playback.
- Per-source hide/show categories and a way to choose which content types load.

## P1 — Personalisation and organisation

- Appearance settings: accent colour, background, font scaling, density, logo
  style, clock/date options, animations and a desktop-appropriate theme.
- Channel and group management: hide/show, rename, reorder, custom channel
  numbers, favourites and custom groups.
- Profiles with separate favourites, history, watch progress and optional
  restricted/kids profile.
- Parental PIN protection for selected channels, groups and settings.
- Keyboard shortcuts and configurable key bindings for channel up/down, guide,
  favourites, search, fullscreen, volume, playback and navigation.

## P2 — Power-user and maintenance features

- Backup and restore of sources, settings, favourites, history, guide links and
  channel/group customisation. Credentials must be protected and clearly warned
  about when exported.
- Diagnostics export with playlist URLs, usernames, passwords, MAC addresses,
  tokens and other secrets redacted.
- Optional metadata/subtitle API keys, stored securely.
- Optional cloud sync/profile transfer, disabled unless explicitly configured.
- Recording, multi-view, downloads and live rewind are candidates for later
  desktop work, subject to reliable resource handling and platform support.

## Desktop auto-updater

- Check for signed desktop releases at startup, with a six-hour throttle and a manual check action.
- Show version and release notes before installing; never silently replace a running app.
- Verify the Ed25519-signed release manifest and SHA-256/size of the downloaded artifact.
- Windows portable ZIP: stage, wait for app exit, replace files and relaunch.
- Linux AppImage: stage beside the current image, replace atomically, relaunch and roll back if startup fails.
- Publish desktop-only `desktop-vX.Y.Z` releases with Windows x64 ZIP and Linux x86-64 AppImage assets.

## Network and VPN

The Android feature list in this repository does **not** document a bundled VPN
service. Tiviate Desktop should not pretend to provide a VPN without an actual VPN
provider, servers, credentials and a supported client protocol.

- Windows and Linux must work correctly when the operating system is already
  connected to a VPN; Tiviate should use the system network route normally.
- Add network diagnostics that make it easier to tell DNS, routing, proxy,
  TLS/certificate and provider-side failures apart.
- Evaluate configurable HTTP and SOCKS5 proxy support (global and/or per source),
  including whether the embedded player and EPG downloader both honour it.
- A built-in VPN connection feature is a separate product decision and requires
  the user to select a VPN provider/protocol. Do not bundle a paid VPN or claim
  privacy/anonymity guarantees.

## Acceptance checklist

A feature is complete only when it has:

1. A working UI in Tiviate (not just a setting stored but ignored).
2. Persistent settings and sensible defaults.
3. Automated tests for parsing, matching, state and edge cases.
4. Windows and Linux builds passing.
5. A manual runtime check on both platforms for the affected workflow.
6. No regressions to the Android app or its existing build/release workflow.

## Implementation order

1. Build the Settings shell and persistent desktop settings model.
2. Add the provider/playlist EPG enable switch and multi-XMLTV source management.
3. Port the remaining guide matching, refresh and diagnostics controls.
4. Port core player settings and keyboard controls.
5. Port library, favourites, organisation, appearance, profiles and parental
   controls in manageable slices.
6. Add network diagnostics and proxy support; revisit a bundled VPN only after a
   provider/protocol is specified.

Android-only items (Android TV home-screen rows, notification playback, Android
Picture-in-Picture APIs, boot receiver, APK self-updater and touch-only navigation)
should be replaced with native desktop equivalents or omitted where no useful
desktop equivalent exists.
