# Desktop platform targets

## Agreed scope

- Windows: x86-64 only, targeting Windows 7, 8.1, 10 and 11.
- Windows distribution: one application executable, delivered through both an installer and a portable ZIP.
- Linux: x86-64 Flatpak.
- Android: existing app remains stable and is not modified by desktop work unless a separately reviewed shared-core change is necessary.
- Backup/import/export: preserve the existing Tiviate JSON backup format so Android and desktop can exchange backups.

## Windows compatibility policy

Windows 7 support is a requirement to validate, not an assumption. The desktop framework, compiler runtime, TLS/network stack and media backend must all be checked on a clean Windows 7 SP1 x64 environment. Newer frameworks may silently drop Windows 7 even when the application itself compiles.

A single Windows executable can be packaged in both installer and portable distributions, but native runtime dependencies may still need to ship beside it. Do not promise a fully self-contained single-file binary until the chosen stack is proven on every target OS.

## Release artifact names (proposed)

- `Tiviate-Desktop-Setup-x64.exe`
- `Tiviate-Desktop-Portable-x64.zip`
- `Tiviate-Desktop-x86_64.flatpak` (or a Flatpak repository/bundle if that is the final distribution method)
- Existing Android APK asset, retained in the same versioned release

## Acceptance checks

- Launch and close on each supported Windows version.
- Network playback and playlist/EPG loading on each supported Windows version.
- Installer install, upgrade and uninstall.
- Portable ZIP runs without an installer and stores user data outside the extracted application directory.
- Flatpak installs, launches, plays media and uses the portal file chooser.
- Import an Android-generated backup on desktop; export it and restore it on Android.
- Test malformed, older and newer backup files without silently destroying existing user data.
