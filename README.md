<div align="center">

# Vivate

**A TiviMate-style IPTV player for Android TV, Google TV, Fire TV and Android devices.**

A community mod of [Tiviate](https://github.com/Amitk2108/tiviate), rebuilt as **Vivate** with extra playback options, Private Internet Access VPN integration, multi-playlist tools and a distinct app identity.

[![Latest release](https://img.shields.io/github/v/release/Dex1337x/tiviate?label=latest%20release&color=7255cc)](https://github.com/Dex1337x/tiviate/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Dex1337x/tiviate/total?label=downloads&color=brightgreen)](https://github.com/Dex1337x/tiviate/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android%207.0%2B-compatible-informational)](https://github.com/Dex1337x/tiviate)

[**Download Vivate APK**](https://github.com/Dex1337x/tiviate/releases/latest/download/tiviate-mod.apk) · [What's changed](CHANGELOG.md) · [Report a bug](https://github.com/Dex1337x/tiviate/issues) · [Upstream Tiviate](https://github.com/Amitk2108/tiviate)

</div>

---

## What is Vivate?

Vivate is a **TiviMate-style IPTV player** designed around the big-screen TV experience: channel lists, groups, an electronic programme guide (EPG), remote-friendly navigation and playback controls.

This is not just a renamed copy. The fork takes the original open-source Tiviate project and adds its own set of modifications focused on playback flexibility, VPN connectivity, account management and TV usability. The app name and launcher identity have been changed from **Tiviate** to **Vivate**, and the mod uses a separate Android application ID suffix so it can be installed alongside the original app.

Vivate is a player only. It does not include IPTV subscriptions, playlists, channels or streams. You must add details from a provider you are authorised to use.

## Main features

### IPTV and playlists
- **Multiple playlists:** add and manage more than one provider playlist.
- **M3U / M3U8:** add a playlist by URL or local file.
- **Xtream Codes:** connect with server address, username and password.
- **Stalker portal:** connect using the portal URL and registered MAC address.
- **Playlist switching:** keep playlists organised and move between them.
- **Backup accounts:** configure alternate accounts for fallback when the active account cannot play a channel.
- **Channel line-ups:** create and use custom channel line-ups with their own numbering.
- **TV guide / EPG:** browse programme information from supported guide sources.
- **Catch-up and VOD:** use these features when they are provided and supported by your IPTV service.

### VPN and privacy
- **Private Internet Access (PIA) VPN integration** using WireGuard.
- Configure VPN credentials and region through the app's VPN controls.
- Option to connect the VPN automatically when Vivate starts.
- VPN status can be shown beside the TV clock.
- The VPN connection requires Android's VPN permission/confirmation.
- The VPN feature is optional; you can use Vivate without it.

### Playback improvements in this fork
- **Media3 / ExoPlayer** playback inherited from upstream.
- **VLC playback engine** added as an alternative playback path.
- **Vivate Lite** playback path for supported live MPEG-TS streams.
- Additional account fallback behaviour for busy or denied accounts.
- Buffer handling adjusted with device memory limits in mind.
- Audio passthrough behaviour adjusted from the upstream defaults.
- Playback engine choice gives another option when a stream or device does not work well with the default player.

### TV experience and extra tools
- **Simple Mode:** a simplified TV interface with a PIN-controlled exit.
- Remote navigation improvements, including list wrap-around and focus recovery.
- Optional weather information beside the clock.
- Account status and expiry indicators, with visual warnings as expiry approaches.
- Extended phone-to-TV organiser and backup tools.
- Transfer playlist settings, guide configuration, line-ups and supported VPN/account details when moving a setup between devices.
- Separate Vivate branding, app label, launcher artwork and visual identity.

### Features inherited from Tiviate
Vivate also retains many features from the original Tiviate project, including its TV guide, channel groups, favourites, search, parental controls, recording and catch-up support where available, multi-view, Movies & Series support, remote customisation, playlist organisation and backup/restore. Availability depends on the provider, device and upstream version.

See the [upstream Tiviate project](https://github.com/Amitk2108/tiviate) for its original feature set and development history.

---

## Download and install

<div align="center">

### [Download the latest Vivate APK](https://github.com/Dex1337x/tiviate/releases/latest/download/tiviate-mod.apk)

<sub>Or browse the <a href="https://github.com/Dex1337x/tiviate/releases">GitHub Releases</a>.</sub>

</div>

1. Download `tiviate-mod.apk` to your Android TV, Google TV, Fire TV or Android device.
2. Allow installation from your file manager or Downloader app if Android asks.
3. Install the APK and launch **Vivate**.
4. Add your playlist using M3U, Xtream Codes or a Stalker portal.

**Installing alongside Tiviate:** Vivate is configured with a separate mod application ID suffix, allowing it to coexist with the upstream app when the build is signed and packaged as intended.

> **Update note:** Install updates using the same signing identity as the previous Vivate build. If a build was produced without the repository's persistent signing secrets, Android may require the old build to be uninstalled before installing the new one.

## Building from source

The repository contains the upstream source plus the fork's `tiviate-mod.patch`. The GitHub Actions workflow applies that patch and builds the modified APK.

Requirements:
- JDK 17
- Android SDK (the workflow uses GitHub-hosted Ubuntu runners)
- Gradle wrapper included in the repository

To build locally:

```bash
git clone https://github.com/Dex1337x/tiviate.git
cd tiviate
git apply --whitespace=nowarn tiviate-mod.patch
./gradlew :app:assembleRelease
```

The automated build is available under **Actions → Build Tiviate Mod** and publishes the APK to the [Releases page](https://github.com/Dex1337x/tiviate/releases).

## What makes this fork different?

The key difference is the combination of **Vivate branding, PIA VPN support, alternate playback engines, backup provider accounts, channel line-ups, account expiry information and an expanded phone-to-TV setup flow**.

The fork is intended to make the player more flexible on Android TV devices and IPTV setups, particularly where a different playback engine, VPN connection or backup account can help.

For a detailed list of the fork-specific additions and changes, see **[CHANGELOG.md](CHANGELOG.md)**.

## Screenshots

Screenshots are intentionally not included yet. The images previously present in the upstream README showed the original Tiviate interface and test content, not the current Vivate mod. New screenshots should be added only when they are captured from an actual Vivate build.

## Support and bug reports

- **Vivate-specific issues:** [Open an issue in this repository](https://github.com/Dex1337x/tiviate/issues).
- **Original Tiviate issues and upstream development:** [Amitk2108/tiviate](https://github.com/Amitk2108/tiviate).

When reporting a problem, include your Vivate build version, device model, Android version and the playback engine selected. Never post IPTV passwords, playlist URLs, MAC addresses or other provider credentials in an issue.

## Credits and licence

Vivate is a community modification of [Tiviate](https://github.com/Amitk2108/tiviate), created by Amit Kumar and its contributors. Credit for the original project belongs to its upstream authors. This repository maintains the Vivate-specific patch and build workflow.

The project is distributed under the **GNU General Public License v3.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for licence and third-party component information.

Vivate is an independent project. It is not affiliated with, endorsed by or connected to TiviMate, AR Mobile Dev, Private Internet Access or any IPTV provider. “TiviMate-style” describes the general TV-oriented IPTV player experience; it does not imply a connection to TiviMate.

---

**Vivate does not provide IPTV content.** You are responsible for adding and using playlists and services that you are legally entitled to access.
