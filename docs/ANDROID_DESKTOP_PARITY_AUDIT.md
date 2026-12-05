# Tiviate Android-to-Desktop Feature Parity Audit

Audit basis: source files on `desktop-port` inspected on 2026-12-05, including `Navigator.kt`, `AppRoot.kt`, `AddPlaylistScreen.kt`, `PlayerScreen.kt`, `SettingsScreen.kt`, library screens, channel/group managers and the current desktop README. This is a working inventory, not a claim that every Android implementation detail has already been audited. Continue source-by-source review before declaring parity complete.

## Current desktop baseline

The desktop README confirms the current prototype imports local M3U/M3U8 files, browses channels/groups and previews streams through Qt Multimedia. It explicitly does not yet implement Xtream, Stalker, provider authentication/synchronisation, XMLTV ingestion or full VOD. Treat all other desktop feature rows below as not implemented until verified in code and tests.

## Playlist source and lifecycle

Android `AddPlaylistScreen.kt` confirms four source types and add/edit flows:

| Feature | Android source evidence | Desktop status |
|---|---|---|
| Remote M3U/M3U8 URL | URL, optional name, EPG URL, User-Agent | Partial: import exists; verify remote refresh and optional metadata |
| Local M3U/M3U8 file | file picker, optional name and EPG URL | Partial: local M3U import exists |
| Xtream Codes | server, username, password, optional name/User-Agent, prefer-HLS toggle | Missing |
| Stalker/Ministra | portal URL, MAC, optional name/User-Agent | Missing |
| Edit saved playlist | type-specific update methods | Missing |
| Remove playlist / active selection | Android playlist settings/repository | Missing / audit |
| Refresh, sync progress and error state | Android Syncing screen and SyncScheduler | Missing / audit |
| Credential masking and secure local storage | Android persistence/security paths | Must be designed and tested |

Android uses shared Kotlin/JVM core components for M3U, XMLTV, Xtream URL/JSON/VOD, Stalker, catch-up, DRM and EPG matching. Desktop should reuse these exact implementations where practical, or port them with golden tests against the Android behavior. Do not hand-recreate provider URL conventions without parity tests.

## Navigation and major screens

Android `Navigator.kt` defines these screen families:

| Android screen / flow | Desktop target | Desktop status |
|---|---|---|
| Welcome / no-playlist onboarding | Welcome and add-source wizard | Partial |
| Add playlist / edit playlist | Four provider forms with validation | Missing except local M3U |
| Syncing / reload progress | Per-playlist progress and recoverable errors | Missing |
| Live player | Integrated player, overlays and channel controls | Partial |
| TV guide | Real EPG grid and programme details | Placeholder / missing real EPG |
| Search | Search across applicable channels, movies and series | Missing / audit |
| Sports | Sports board and guide integration | Missing / audit |
| Settings | Full settings catalogue | Missing |
| Manage channels | Visibility, reorder, favourites management | Missing |
| Manage groups | Custom groups and group visibility/order | Missing |
| Manage Movies/Series groups | VOD group visibility/order | Missing |
| Option cards | Configurable player option cards | Missing |
| Remote button settings | Custom remote mappings/actions | Missing |
| Movies & Series library | Browse, filter, sort, paginated posters | Missing |
| Movie details | Metadata and playback actions | Missing |
| Series details | Seasons/episodes and playback actions | Missing |
| Person details | Cast/person detail navigation | Missing |
| VOD player | Dedicated movie/episode playback | Missing |
| Recordings | Recording list and active recording status | Missing / audit |
| MultiView | Up to four simultaneous channels | Missing |

## Settings catalogue

Android `SettingsScreen.kt` has 13 top-level sections. Desktop must audit each setting and applicable behavior, not merely reproduce section labels.

| Android section | Desktop parity work |
|---|---|
| General | Locale, startup behavior, update checks, and all controls found in GeneralSection |
| Playlists | Add/edit/remove, active source, source-specific settings, refresh and sync |
| TV guide | EPG layout, time/grid behavior, highlight and programme preferences |
| Sports | Sports leagues/teams and display preferences |
| Appearance | Theme, density, typography, logos and visual options |
| Playback | Player backend, buffer, display mode, audio/subtitles and playback controls |
| Remote control | Key/button mapping, navigation and controller behavior |
| Recording | Recording configuration and lifecycle where platform permits |
| Parental control | PIN, restrictions and kids-safe behavior |
| Profiles | Household profiles, per-profile favourites/history/continue-watching, kids groups and PIN-gated exit |
| API keys | User-managed API key configuration; secrets protected locally |
| Other | Remaining app options, backup/restore and maintenance actions |
| About | Version, credits, licenses, diagnostics and update information |

The settings file is large and contains nested dialogs and controls. This table is a section-level inventory only. Each section must be reviewed in full and converted into a setting-by-setting checklist with default values, validation, persistence, platform applicability and tests.

## Live playback and guide behavior

Android `PlayerScreen.kt` confirms advanced player behavior beyond simply opening a stream:
- channel list and category/group browsing;
- favourites and recent channel context;
- catch-up state;
- player overlays, options panel and configurable remote actions;
- long/double press handling and idle panel timeout;
- current channel and alternate working source handling;
- recording status integration;
- picture-in-picture and fullscreen/form-factor behavior;
- playback error handling and refresh-rate matching.

Desktop implementation must provide a couch-friendly controller/keyboard model, visible focus, back navigation and consistent actions across all screens. XInput hotplug, D-pad/left-stick navigation and configurable mappings are required by the product brief. Platform-specific Android behavior should be mapped to sensible desktop equivalents or explicitly marked not applicable.

EPG work must use actual provider/XMLTV data, time-zone handling, channel matching and programme records. Never ship fabricated Now/Next labels as if they were real guide data.

## Library, VOD and household features

Android source includes Movies & Series library browsing, paginated grids, categories, sorting, genre filtering, details, people/cast, series episodes, continue-watching and a dedicated VOD player. Android profiles can isolate favourites, recent channels, Continue watching, My list and teams; kids profiles have selected groups and PIN protection. Desktop parity requires data-model and behavior tests, not only similar screens.

Catch-up, recordings, multi-view, sports and any provider-specific capabilities must be audited for platform constraints. If a capability cannot reasonably exist on desktop, record it as `not applicable` with a reason rather than silently dropping it.

## Backup and compatibility

- Inventory Android backup/export format and all serialized fields.
- Implement import/export compatible with Android, with explicit schema versions and migration tests.
- Do not export plaintext credentials by default. Preserve encrypted/secure export behavior and warn before including sensitive configuration.
- Test round-trips with fixtures generated by Android and desktop.
- Keep cloud sync separate from local backup; both must be optional.

## Additional ecosystem features (not Android parity claims)

These are agreed product extensions, not evidence of existing Android functionality:
- Stremio add-on source for catalog, metadata, episode, stream and subtitle discovery; only supported protocols and lawful content, no DRM circumvention.
- Tiviate Cloud accounts and optional encrypted cross-device sync.
- Owner/admin portal and user/device management.
- Temporary single-use remote support code with user-visible identity, explicit scope approval, visible session indicator, immediate stop and audit trail.

## Completion gates

1. Finish line-by-line audit of every settings section, screen, menu, dialog and data model.
2. Build a feature matrix with Android behavior, desktop implementation, tests, and `implemented / partial / missing / not applicable` status.
3. Prioritize source management and Xtream authentication, real EPG, live playback, VOD, favorites/history, backup compatibility and controller navigation.
4. Add automated tests using shared fixtures from Android core.
5. Keep Android sources and existing APK release workflow isolated; do not merge to `main` or trigger APK publishing during desktop development.
6. Do not label desktop feature-complete until all applicable rows have implementation and acceptance tests.
