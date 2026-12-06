# Tiviate Desktop

An experimental desktop companion for Tiviate, intended to match the Android app's visual identity and playlist capabilities.

## Required playlist sources

Desktop must support all four source types currently available in Android Tiviate:

- **Xtream Codes** — server, username and password; live TV, Movies & Series and provider EPG.
- **M3U/M3U8 URL** — remote playlist address, optional XMLTV/EPG address and User-Agent.
- **Local M3U/M3U8 file** — import from disk, with optional external EPG.
- **Stalker/Ministra portal** — portal address and registered MAC address.

These are product requirements for a usable desktop release. The current prototype only imports local M3U/M3U8 files. It does not yet implement the other three source types, provider authentication/synchronisation, XMLTV guide ingestion, or full VOD support. Do not treat this preview as feature complete.

## Current prototype

- Tiviate-inspired dark navy/cyan desktop layout.
- Local M3U/M3U8 import, channel browsing, basic group filtering and name search.
- Basic stream preview through Qt Multimedia.

## Remaining work before a feature-complete release

- Implement all four playlist sources and account/source management.
- Port the Android Xtream and Stalker flows and shared M3U/XMLTV parsing.
- Add EPG sync/matching and real Now/Next programme data.
- Add favourites, recent channels, Movies & Series, catch-up, settings and Android-compatible backup/restore.
- Replace the temporary Qt Multimedia baseline with the planned embedded libVLC backend and validate playback compatibility.
- Produce Windows installer and portable packages and Linux Flatpak; test supported OS versions.

The current Qt 6.8 build targets Windows 10 (1809) and newer and macOS 12 and newer. It does not meet the requested Windows 7/8.1 or macOS 10.11 minimums; those require a separate legacy toolchain and playback validation. The Linux Flatpak is x86_64.

Android sources and the Android release workflow remain separate and untouched by this desktop branch.
