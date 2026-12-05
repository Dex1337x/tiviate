# Vivate Mod changelog

This file records **fork-specific changes only**. Changes inherited from upstream Tiviate are listed separately in the upstream project's [CHANGELOG](https://github.com/Amitk2108/tiviate/blob/main/CHANGELOG.md). The mod patch is applied by the GitHub Actions build workflow.

## Current mod snapshot — based on upstream 0.7.9 (2026-12-05)

### Added
- **Alternate playback engines:** VLC integration and a lightweight live MPEG-TS player path alongside Media3.
- **PIA VPN:** WireGuard-based Private Internet Access integration, including the CA certificate and automatic-connect flow.
- **Backup provider accounts:** extra account entries, account ordering and fallback selection when the active provider account is busy or denies playback.
- **Channel line-ups:** custom channel collections with section-specific channel numbering and remote navigation.
- **Weather display:** optional local weather information beside the TV clock.
- **Simple mode:** a simplified TV-only interface with a PIN-controlled exit flow.
- **Phone transfer additions:** transfer line-ups, playlist guide configuration, backup accounts and VPN login/configuration details as part of the extended setup/backup flow.
- **Account status display:** expiry date/state indicators, including warning colours as expiry approaches.
- **Fork branding:** Vivate app name, distinct purple/dark launcher presentation and separate package identity.

### Changed
- **Playback buffering:** buffer limits are additionally constrained by available device memory to reduce pressure on low-memory TV boxes.
- **Audio passthrough default:** changed so passthrough is not the default and supported audio can be decoded inside the app.
- **Refresh-rate handling:** avoids sending frame-rate hints to the display unless refresh-rate matching is enabled.
- **Remote navigation:** channel list and line-up navigation gain wrap-around behaviour and focus recovery after rapid movement.
- **Video presentation:** the video layer is kept full-screen while the displayed picture is repositioned.
- **Image caching:** cache sizes are reduced on devices with limited memory/storage.

### Build and distribution
- **GitHub Actions release workflow:** applies `tiviate-mod.patch`, builds a minified release APK with JDK 17 and publishes the latest APK as `tiviate-mod.apk`.
- **Versioning:** workflow run numbers are appended to the upstream version for unique mod build versions.
- **In-app update source:** mod builds check this fork's GitHub Releases.
- **Bug-report destination:** optional report token/repository configuration routes reports to the fork.
- **Supported native ABIs:** `armeabi-v7a` and `arm64-v8a`.
- **Signing:** uses repository secrets when configured; without them the workflow warns that the generated signing key is temporary and updates may require uninstalling the previous build.

### Notes
- These items are identified from the current `tiviate-mod.patch` and `.github/workflows/build-apk.yml`; they describe what the source/build configuration implements, not a claim that every optional feature has been exercised on every device.
- The latest fork commit currently updates the patch; upstream release notes such as 0.7.9 Android 7 fixes remain upstream changes and are not listed as original Vivate features.

---

## Upstream version history

For the complete upstream Tiviate release history, see [the upstream CHANGELOG](https://github.com/Amitk2108/tiviate/blob/main/CHANGELOG.md).
