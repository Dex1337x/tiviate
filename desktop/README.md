# Tiviate Desktop

An experimental desktop companion for Tiviate, intended to match the Android app's visual identity and playlist capabilities.

## Required playlist sources

Desktop must support all four source types currently available in Android Tiviate:

- **Xtream Codes** — server, username and password; live TV, Movies & Series and provider EPG.
- **M3U/M3U8 URL** — remote playlist address, optional XMLTV/EPG address and User-Agent.
- **Local M3U/M3U8 file** — import from disk, with optional external EPG.
- **Stalker/Ministra portal** — portal address and registered MAC address.

These are product requirements for a usable desktop release. The desktop branch now implements M3U/M3U8 file and URL imports, Xtream Codes live login/loading, and Stalker/Ministra live portal login/loading. XMLTV guide ingestion, VOD, persistent source management, and several other Android features remain outstanding. Provider-specific Stalker behavior still needs live testing against representative portals. Do not treat this preview as feature complete.

## Current prototype

- Tiviate-inspired dark navy/cyan desktop layout.
- Local and remote M3U/M3U8 import, channel browsing, provider-group filtering and name search.
- Xtream Codes login, account authorization check, live category/channel loading and provider stream URL generation.
- Stalker/Ministra MAG handshake, portal profile request, channel lineup loading and fresh on-demand playback-link requests.
- Basic stream preview through Qt Multimedia.

## Remaining work before a feature-complete release

- Implement all four playlist sources and account/source management.
- Port the Android Xtream and Stalker flows and shared M3U/XMLTV parsing.
- Add EPG sync/matching and real Now/Next programme data.
- Add favourites, recent channels, Movies & Series, catch-up, settings and Android-compatible backup/restore.
- Replace the temporary Qt Multimedia baseline with the planned embedded libVLC backend and validate playback compatibility.
- Produce Windows installer and portable packages and Linux Flatpak; test supported OS versions.

Windows builds currently target Windows 10/11. Windows 7/8.1 needs a separate compatibility build and testing.

Android sources and the Android release workflow remain separate and untouched by this desktop branch.
