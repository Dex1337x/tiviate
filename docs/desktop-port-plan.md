# Desktop port plan

## Repository baseline

The desktop port is being developed on the `desktop-port` branch, based on `main`. The current Android app and its release process remain untouched.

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
