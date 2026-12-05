# Tiviate Desktop — feature parity roadmap

The authoritative reference is the modified Android application represented by
the root-level `tiviate-mod.patch` (68 changed Android files in the current
reference patch), not the unmodified upstream app and not a generic IPTV feature
list. The desktop client must reproduce the mod's actual settings, behaviours and
workflows on Windows and Linux, adapting Android-only UI and platform APIs to
native desktop patterns without silently dropping the feature. When this file
and the patch disagree, inspect the patch and update this checklist to match it.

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
- Preserve playlist order as the backup-account failover order; support fallback
  to matching channels from another usable playlist when an account is busy,
  refused or expired, when failover is enabled.
- Surface Xtream account expiry/status and avoid expired, banned or disabled
  accounts during failover.
- Reliable search, groups, channel list, favourites, global favourites, recent
  channels, manual sorting, hidden/renamed channels and groups.
- Port the mod's custom channel line-ups: built-in and user-defined line-ups,
  country identification, channel numbering, line-up sections and custom
  line-up editing.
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
- Match the mod's guide management model: automatic playlist guides appear in
  the same ordered guide list as manual feeds; every guide can be enabled,
  disabled, moved up/down or moved to the top. Higher-priority guide wins when
  channels overlap; disabling a guide removes its programme/channel records and
  the next update relinks from remaining guides.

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
- Reproduce the mod's player choices (Tiviate Lite, VLC and built-in Media3 on
  Android) with suitable desktop playback backends and equivalent fallback
  behaviour; the desktop implementation must not pretend Android Media3 or
  LibVLC bindings are already portable.
- Preserve player volume and simple-mode volume routing preferences where a
  desktop equivalent exists.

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
- Port the mod's Simple Mode as an optional simplified TV-first interface:
  channel up/down, info banner, selectable channel scope (favourites/all/
  line-up), size and banner duration, startup option, and PIN-protected exit.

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
- Weather beside the clock, with a manually selected town or desktop location
  source where permitted; refresh and location permissions must be transparent.
- Phone companion/control-panel workflows: playlist/key transfer, guide and
  settings control, line-up management, backup export and VPN control, adapted
  to a secure desktop companion mechanism rather than exposing an unauthenticated
  local control endpoint.
- Device/system information appropriate to Windows and Linux in About.

## Desktop auto-updater

- Check for signed desktop releases at startup, with a six-hour throttle and a manual check action.
- Show version and release notes before installing; never silently replace a running app.
- Verify the Ed25519-signed release manifest and SHA-256/size of the downloaded artifact.
- Windows portable ZIP: stage, wait for app exit, replace files and relaunch.
- Linux AppImage: stage beside the current image, replace atomically, relaunch and roll back if startup fails.
- Publish desktop-only `desktop-vX.Y.Z` releases with Windows x64 ZIP and Linux x86-64 AppImage assets.

## Network and VPN

The modded Android reference includes an actual Private Internet Access (PIA)
WireGuard VPN implementation: account login/token, region selection, server
selection and ping ranking, WireGuard key registration, connection state and
auto-connect. This is a real feature-parity requirement, not a generic VPN
wishlist. Android's WireGuard tunnel library cannot simply be reused on desktop;
a Windows/Linux-native implementation must be selected and tested.

- Implement PIA WireGuard on desktop only if the PIA manual-connection flow and
  native tunnel lifecycle can be safely supported on both operating systems.
  Do not ship embedded credentials or weaken certificate validation.
- Windows and Linux must also work correctly when the OS is already connected
  to a VPN; use the system network route normally.
- Add network diagnostics that distinguish DNS, routing, proxy,
  TLS/certificate and provider-side failures.
- Evaluate configurable HTTP and SOCKS5 proxy support, including whether the
  embedded player and EPG downloader both honour it.
- Never claim privacy/anonymity guarantees beyond the actual tunnel behaviour.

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
