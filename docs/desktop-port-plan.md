# Desktop port plan

## Repository baseline

The desktop port is being developed on the `desktop-port` branch, based on `main`. The current Android app and its release process remain untouched.

## Required playlist-source parity

The desktop app must support every playlist source offered by the Android app. This is a release requirement, not an optional later enhancement:

1. **Xtream Codes** — server URL, username and password; authenticate through `player_api.php`; load live categories/channels, VOD categories/movies, series and provider XMLTV; preserve stream format preferences and provider user-agent settings.
2. **M3U/M3U8 URL** — remote HTTP(S) playlist, optional separate XMLTV URL, optional User-Agent, and playlist-provided EPG metadata.
3. **Local M3U/M3U8 file** — file picker, local playlist parsing and optional separate XMLTV file/URL.
4. **Stalker/Ministra portal** — portal URL and registered MAC address; authenticate with the portal and retrieve groups/channels and playable stream links.

The Add Playlist experience should present these four source types clearly, matching the Android app's terminology and expected fields. Saved sources must be editable, refreshable, removable, and retain credentials securely. Common playlist import/export and the Android backup JSON format must be handled without silently dropping data.

### Implementation order

- Build one source/provider abstraction so the guide and player do not care whether a channel came from Xtream, M3U URL, local M3U or Stalker.
- Port/reuse the existing M3U, Xtream, Stalker and XMLTV parsing and URL logic from the repository's `core` module where practical. Do not reimplement provider URL rules from memory.
- Implement account validation, category retrieval, channel sync, refresh/error reporting, and secure credential storage for each provider.
- Implement EPG ingestion and matching; an empty/placeholder programme column is not an acceptable final guide.
- Add integration fixtures and tests for each source type, including malformed responses, expired credentials and network failures.
- Verify backup/restore round-trips against the Android schema.

## Existing reusable code

The current `core` Gradle module uses Kotlin/JVM (Java 17) and includes:
- M3U models and parser
- XMLTV models, parser and time handling
- Xtream models, URL helpers and VOD parsing
- Stalker portal support
- Catch-up helpers
- Channel/EPG matching and metadata utilities

The Android backup implementation is `app/src/main/java/app/tiviate/data/backup/Backup.kt`. Its JSON format contains app/format/version metadata, selected database tables, channel customisations, guide source mappings and exported settings. Desktop import/export should be designed against this exact schema rather than an unrelated new format.

## Important release-workflow issue

The existing `.github/workflows/build-apk.yml` runs on every push to `main`, applies `tiviate-mod.patch`, and deletes existing GitHub Releases before publishing the latest APK. This behavior must be redesigned before a unified multi-platform release process is enabled; otherwise older releases and desktop assets could be removed. Do not trigger or modify that workflow casually.

## Proposed CI separation

- Keep Android stable-build behavior isolated while desktop is developed.
- Add desktop CI on the `desktop-port` branch for compile/test/package validation.
- Later, create one tag-driven release workflow that builds Android, Windows installer, Windows portable ZIP and Linux Flatpak, then publishes all assets to one release without deleting historical releases.

## Open engineering decisions

- Choose a desktop UI stack after validating Java/Kotlin core reuse and Windows 7 requirements.
- Choose and test the desktop media backend separately from Android Media3.
- Verify backup compatibility with real anonymised sample backups before claiming round-trip support.
- Test Windows 7, 8.1, 10 and 11 separately; test Flatpak on supported Linux runtimes.
