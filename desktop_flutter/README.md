# Tiviate Desktop — new playback foundation

The replacement desktop client is being built from the cross-platform Flutter + libmpv
codebase in [GCHOfficial/iptvs](https://github.com/GCHOfficial/iptvs), pinned as a
Git submodule at `upstream`.

This is deliberately separate from the existing Qt prototype in `desktop/`.
The new client targets **Windows and Linux only**. Do not change Android sources,
manifests, workflows, or release configuration as part of this desktop migration.

## Why this foundation

The upstream project already has working desktop implementations for Windows and
Linux and supports M3U/M3U8, Xtream Codes, Stalker/Ministra, XMLTV EPG, live TV,
movies, series, favourites, and a libmpv-based playback stack. This is a much better
starting point than extending the current Qt Multimedia/libVLC split.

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

This is the migration foundation, not a release build. The next steps are to apply
Tiviate branding, review desktop-only settings and provider behaviour, run the
Windows/Linux CI builds, and test playback against representative authorised streams.
No Android code is changed and no release is published by this workflow.
