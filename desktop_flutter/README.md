# Viviate Desktop — new playback foundation

The replacement desktop client is being built from the cross-platform Flutter + libmpv
codebase in [GCHOfficial/iptvs](https://github.com/GCHOfficial/iptvs), pinned as a
Git submodule at `upstream`.

This is deliberately separate from the existing Qt prototype in `desktop/`.
The new client targets **Windows and Linux only**. Do not change Android sources,
manifests, workflows, or release configuration as part of this desktop migration.

## Product requirement: a proper standalone desktop app

Viviate must feel and behave like a finished desktop application:

- One normal Viviate application window. No terminal, command prompt, PowerShell,
  separate FFmpeg/mpv window, browser window, or helper UI appearing during launch
  or playback.
- Video plays inside Viviate's own player surface. Playback must not depend on
  launching an external FFmpeg or mpv executable for each channel.
- Use the native playback engine as an embedded library (libmpv/media_kit) inside
  the app process where supported. FFmpeg components may be used internally by the
  playback engine, but must never appear as a user-facing window.
- Package the required runtime libraries with the Windows build. On Linux, provide
  a self-contained application bundle where licensing and platform dependencies
  allow it; clearly document any unavoidable system runtime dependency.
- Launching Viviate from its desktop shortcut or application launcher must open the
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
one, and a real VPN client requires a provider and supported protocol. Viviate will
first support normal OS-level VPN routing and investigate HTTP/SOCKS5 proxy settings.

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

The upstream is GPL-3.0. Its copyright and licence notices are retained. Viviate
changes will be maintained as a separate desktop integration layer and the upstream
revision is pinned so updates are deliberate and reviewable.

## Status

This is the migration foundation, not a release build. The next steps are to apply
Viviate branding, review desktop-only settings and provider behaviour, run the
Windows/Linux CI builds, and test playback against representative authorised streams.
No Android code is changed and no release is published by this workflow.
