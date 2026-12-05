# Desktop framework compatibility spike

Status: investigation / prototype recommendation (not a final platform lock)

## Decision drivers

The desktop port must produce a 64-bit Windows application for Windows 7 SP1 through Windows 11, plus a Linux x86-64 Flatpak. It must not destabilise the existing Android application. Playback must cover ordinary IPTV streams and the formats currently supported by the Android app as closely as practical.

## Findings from the repository

- The shared `:core` module is Kotlin/JVM and currently declares a Java 17 toolchain. It contains useful playlist, XMLTV/EPG, Xtream and related domain logic.
- The Android `:app` module is built around Android Jetpack Compose, AndroidX, Room, WorkManager and Android Media3/ExoPlayer. Those Android UI and playback dependencies are not a desktop application runtime.
- The current Compose Multiplatform desktop platform table lists Windows 10+ and Linux Ubuntu 20.04+, and its desktop runtime requires JDK 11+ (JDK 17+ for native packaging). It is therefore not a valid single-stack solution for the Windows 7 requirement.
- Qt 5.15 documentation lists Windows 7, Windows 8.1 and Windows 10 configurations, and provides a deployment tool for collecting Qt runtime dependencies. However, the Windows 7 x64 toolchain/runtime combination still needs a real build and machine test; documentation for the Qt 5.15 line is not enough to claim that the final x64 package will run on every Windows 7 SP1 machine.

## Candidate architecture for a proof of concept

Prototype a Qt 5.15 desktop shell with a native playback backend such as libVLC 3, keeping UI, playback, persistence and IPTV provider adapters behind interfaces.

- Windows: x64 Qt application, bundled runtime/dependencies, installer and portable ZIP from the same staged application directory.
- Linux: same Qt UI and playback abstraction, packaged as an x86-64 Flatpak.
- Android: leave the current Android app, Media3 player and Android build workflow untouched.
- Shared behaviour: port or reimplement the required pure domain functionality behind tests. Do not force the current Java 17 Kotlin module into the Windows 7 process until its runtime and dependency compatibility have been proven.
- Backup: implement the existing Android JSON backup format as an explicit compatibility contract; preserve unknown fields where possible and test import/export round trips.

This is a candidate, not an irrevocable framework choice. A Qt/libVLC proof of concept must demonstrate HLS, MPEG-TS, common codecs, subtitles, audio track selection, seeking, catch-up playback and hardware-decoding behaviour before the stack is accepted.

## Windows 7 x64 release gate

Do not label Windows 7 as supported until a clean Windows 7 SP1 x64 test verifies:

1. Application starts without a separately installed runtime.
2. TLS/network requests work with current IPTV endpoints and certificates.
3. Qt plugins and graphics backend initialise on a clean machine.
4. Playback works with representative HLS and MPEG-TS streams.
5. Installer, portable ZIP, upgrade and uninstall all work.
6. No dependency silently raises the minimum OS above Windows 7.

If any mandatory dependency fails this gate, report the limitation clearly and decide whether to maintain a separate legacy build or revise the supported OS range with the user.

## Risks and open questions

- Qt 5.15 is an older toolkit line. Its Windows 7 compatibility does not guarantee current TLS, codec, GPU-driver or third-party library compatibility.
- libVLC packaging, codec licensing and redistribution notices need a dedicated review before release.
- The existing Android app's Media3 feature set will not map one-to-one to libVLC. DRM-protected services in particular need a separate capability assessment; do not promise parity without testing.
- Reusing the Kotlin core may be possible for a newer-OS build or as a separate process, but it is not assumed for the Windows 7 target.
- Linux Flatpak runtime and Qt plugin versions must be pinned and tested independently of Windows packaging.

## References

- Qt 5.15 Windows supported configurations: https://qthub.com/static/doc/qt5/qtdoc/windows.html
- Qt 5.15 supported platforms: https://qthub.com/static/doc/qt5/qtdoc/supported-platforms.html
- Qt 5.15 deployment guidance: https://qthub.com/static/doc/qt5/qtdoc/windows-deployment.html
- Compose Multiplatform supported platforms and desktop JDK requirements: https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html

## Next engineering step

Create a minimal Qt/libVLC playback spike and run the Windows 7 x64 compatibility gate before building the full desktop UI. Keep all work on `desktop-port`; do not trigger or modify the Android release workflow.


## Confirmed Android player code to use as the behavioural reference

Inspection of the Android source confirms the player architecture already has a useful separation:

- `app/src/main/java/app/tiviate/player/PlaybackEngine.kt` defines a `PlaybackEngine` interface rather than exposing Media3 directly to the player logic. It covers play requests, headers and user-agent, channel identity, DRM/manifest hints, alternative URLs, subtitles, pause/retry/stop, audio/text/video track selection, statistics, seek information and playback speed.
- `Media3Engine.kt` is the current Android implementation. It contains IPTV-specific behaviour such as reconnect/watchdog handling, alternate TS/HLS URL attempts, live-stream handling, audio/subtitle preferences and live buffering.
- `ExternalPlayer.kt` currently hands a stream to an Android-installed external player through an Android intent (for example VLC or MX Player). That is an Android hand-off, not a desktop VLC integration.
- `ui/player/PlayerScreen.kt`, `VideoSurface.kt` and `OptionsPanel.kt` contain the player interaction and controls, but depend on Android/Jetpack Compose and Android views, so they are a behavioural reference rather than drop-in desktop UI.

### Desktop implementation direction

Implement a desktop `PlaybackEngine` equivalent backed by libVLC. Port the engine contract and user-visible behaviours, not the Android-specific implementation. Keep the Qt desktop player controls aligned with the existing Tiviate player: channel navigation, pause, retry/reconnect status, subtitles, audio/video track selection, stats, seek/scrub for VOD and catch-up, playback speed, and stream headers/user-agent.

Use VLC as the embedded desktop playback engine rather than requiring users to install VLC separately. Keep an optional external-player hand-off as a later convenience, not the main playback path. Preserve the existing Android implementation unchanged.

The current Android player includes DRM-aware request fields and DASH support. Treat protected DRM playback as a separately tested capability: libVLC cannot be assumed to reproduce Android Media3/DRM behaviour simply because both can play HLS or MPEG-TS.


## Playback decision and performance baseline

The desktop port will proceed with embedded libVLC as the first playback backend. The existing Tiviate Lite player is reported by the project owner to be extremely fast and works well in the Android app; preserve it as a performance and responsiveness reference when tuning the desktop player. Do not remove, replace or regress the Android Lite player.

Keep the desktop playback interface backend-neutral so a second, lightweight desktop engine can be evaluated later if there is a suitable implementation and a measurable benefit. For the initial milestone, avoid splitting effort across multiple desktop engines: validate libVLC playback first, then compare startup time, channel tune time, memory use and stability against the Lite-player experience where comparable measurements are available.
