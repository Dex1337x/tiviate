# Tiviate Desktop — new playback foundation

The replacement desktop client is being built from the cross-platform Flutter + libmpv
codebase in [GCHOfficial/iptvs](https://github.com/GCHOfficial/iptvs), pinned as a
Git submodule at `upstream`.

This is deliberately separate from the existing Qt prototype in `desktop/`.
The new client targets **Windows and Linux only**. Do not change Android sources,
manifests, workflows, or release configuration as part of this desktop migration.

## Product requirement: a proper standalone desktop app

Tiviate must feel and behave like a finished desktop application:

- One normal Tiviate application window. No terminal, command prompt, PowerShell,
  separate FFmpeg/mpv window, browser window, or helper UI appearing during launch
  or playback.
- Video plays inside Tiviate's own player surface. Playback must not depend on
  launching an external FFmpeg or mpv executable for each channel.
- Use the native playback engine as an embedded library (libmpv/media_kit) inside
  the app process where supported. FFmpeg components may be used internally by the
  playback engine, but must never appear as a user-facing window.
- Package the required runtime libraries with the Windows build. On Linux, provide
  a self-contained application bundle where licensing and platform dependencies
  allow it; clearly document any unavoidable system runtime dependency.
- Launching Tiviate from its desktop shortcut or application launcher must open the
  app directly, without requiring the user to open a terminal or install a separate
  media player.
- Provide normal desktop polish: application name and icon, sensible window sizing,
  working minimize/maximize/close and fullscreen behaviour, clean shutdown, and
  readable in-app error messages instead of flashing console windows.
- Do not silently fall back to spawning external player processes. If embedded
  playback cannot initialise, show a clear in-app diagnostic.

These are acceptance requirements, not claims that the current migration foundation
already satisfies them. Verify them on clean Windows and Linux machines before
calling the desktop app finished.

## Feature parity

The Android feature reference and desktop implementation priorities are tracked in
[FEATURE_PARITY.md](FEATURE_PARITY.md). This includes a full settings experience,
multiple EPG feeds and an explicit switch to disable a playlist/provider's built-in
guide, playback controls, library features, organisation, profiles, parental
controls, diagnostics and network support.

A built-in VPN service is not assumed: the Android feature reference does not list
one, and a real VPN client requires a provider and supported protocol. Tiviate will
first support normal OS-level VPN routing and investigate HTTP/SOCKS5 proxy settings.

## Branding

The desktop integration applies the Tiviate name consistently to the Flutter
application title, home-screen wordmark, Windows executable/product metadata,
and Linux window/launcher metadata. The existing purple accent and play-mark
launcher artwork are retained as the initial visual identity. The patch is kept
in `apply_branding.py` and runs after the upstream submodule is checked out in
all desktop CI jobs; this avoids editing or forking the upstream submodule and
does not touch Android sources.

## Automatic desktop updates

Windows portable builds and Linux AppImages include a signed in-app updater. It checks for new desktop releases at startup (at most once every six hours), verifies the signed manifest and downloaded SHA-256, then offers a one-click install and restart. Linux in-app installation requires the AppImage format; other Linux packaging falls back to the release page. The signing identity can be generated locally with `provision_update_signing.py`; see [UPDATES.md](UPDATES.md) for secure provisioning and release instructions.

## Why this foundation

The upstream project already has desktop implementations for Windows and Linux and
supports M3U/M3U8, Xtream Codes, Stalker/Ministra, XMLTV EPG, live TV, movies, series,
favourites, and a libmpv-based playback stack. This is a much better starting point
than extending the current Qt Multimedia/libVLC split.

## Checkout

Clone with submodules:

```sh
git clone --recurse-submodules https://github.com/Dex1337x/tiviate.git
```

If already cloned:

```sh
git submodule update --init --recursive
```

The upstream is GPL-3.0. Its copyright and licence notices are retained. Tiviate
changes will be maintained as a separate desktop integration layer and the upstream
revision is pinned so updates are deliberate and reviewable.

## Status

This is the migration foundation, not a release build. The desktop feature parity
backlog is documented in FEATURE_PARITY.md. Branding is now applied by the desktop
build workflow; next steps are to implement the settings/EPG backlog, review
desktop-only provider behaviour, run Windows/Linux CI builds, and test playback
against representative authorised streams.
No Android code is changed and no release is published by this workflow.
