#!/usr/bin/env python3
"""Apply Tiviate's repeatable, desktop-only integration to the pinned upstream."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent / "upstream"


def replace(path: str, old: str, new: str) -> None:
    file = ROOT / path
    text = file.read_text(encoding="utf-8")
    if new in text:
        return
    if old not in text:
        raise SystemExit(f"Desktop patch expected text not found in {path}: {old!r}")
    file.write_text(text.replace(old, new), encoding="utf-8")


def replace_all(path: str, old: str, new: str, count: int | None = None) -> None:
    file = ROOT / path
    text = file.read_text(encoding="utf-8")
    if old not in text:
        if new in text:
            return
        raise SystemExit(f"Desktop patch expected text not found in {path}: {old!r}")
    file.write_text(text.replace(old, new, -1 if count is None else count), encoding="utf-8")


def main() -> None:
    if not ROOT.is_dir():
        raise SystemExit(f"Upstream checkout missing: {ROOT}")

    # Visible Tiviate identity.
    replace("lib/main.dart", "title: 'IPTV Player',", "title: 'Tiviate',")
    replace(
        "lib/screens/home_shell.dart",
        "title: const Text('IPTV Player'),",
        """title: const Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.play_circle_filled_rounded,
                color: AppColors.accent, size: 25),
            SizedBox(width: 9),
            Text('Tiviate'),
          ],
        ),""",
    )
    replace(
        "pubspec.yaml",
        'description: "Cross-platform IPTV player with true HDR and Android TV support."',
        'description: "Tiviate — live TV, movies and series for desktop and more."',
    )

    # Linux binary identity and launcher metadata.
    replace('linux/CMakeLists.txt', 'set(BINARY_NAME "iptvs")', 'set(BINARY_NAME "tiviate")')
    replace('linux/CMakeLists.txt', 'set(APPLICATION_ID "com.gchofficial.iptvs")',
            'set(APPLICATION_ID "com.tiviate.desktop")')
    replace('linux/runner/my_application.cc', '"IPTVS Player"', '"Tiviate"')
    replace('linux/com.gchofficial.iptvs.desktop', 'Name=IPTVS Player', 'Name=Tiviate')
    replace('linux/com.gchofficial.iptvs.desktop', 'Comment=Cross-platform IPTV player',
            'Comment=Live TV, movies and series')
    replace('linux/com.gchofficial.iptvs.desktop', 'Exec=iptvs', 'Exec=tiviate')
    replace('linux/com.gchofficial.iptvs.desktop', 'Icon=com.gchofficial.iptvs',
            'Icon=com.tiviate.desktop')
    replace('linux/com.gchofficial.iptvs.desktop',
            'StartupWMClass=com.gchofficial.iptvs', 'StartupWMClass=com.tiviate.desktop')

    # Windows executable and Explorer product metadata.
    replace('windows/CMakeLists.txt', 'project(iptvs LANGUAGES CXX)',
            'project(tiviate LANGUAGES CXX)')
    replace('windows/CMakeLists.txt', 'set(BINARY_NAME "iptvs")',
            'set(BINARY_NAME "tiviate")')
    replace('windows/runner/Runner.rc', 'VALUE "CompanyName", "GCHOfficial" "\\0"',
            'VALUE "CompanyName", "Tiviate" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "FileDescription", "iptvs" "\\0"',
            'VALUE "FileDescription", "Tiviate IPTV Player" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "InternalName", "iptvs" "\\0"',
            'VALUE "InternalName", "tiviate" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "OriginalFilename", "iptvs.exe" "\\0"',
            'VALUE "OriginalFilename", "tiviate.exe" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "ProductName", "iptvs" "\\0"',
            'VALUE "ProductName", "Tiviate" "\\0"')

    # AppImage packaging must follow the renamed Linux binary and icon identity.
    replace('tool/package_linux_appimage.sh',
            'output="${OUTPUT:-iptvs-$version-linux-x86_64.AppImage}"',
            'output="${OUTPUT:-tiviate-$version-linux-x86_64.AppImage}"')
    replace('tool/package_linux_appimage.sh', '"$bundle/iptvs"', '"$bundle/tiviate"')
    replace('tool/package_linux_appimage.sh', 'iptvs-appdir.', 'tiviate-appdir.')
    replace('tool/package_linux_appimage.sh',
            'com.gchofficial.iptvs.png', 'com.tiviate.desktop.png')
    replace('test/linux_packaging_test.dart',
            "expect(cmake, contains('com.gchofficial.iptvs'));",
            "expect(cmake, contains('com.tiviate.desktop'));")
    replace('test/linux_packaging_test.dart',
            "expect(desktop, contains('StartupWMClass=com.gchofficial.iptvs'));",
            "expect(desktop, contains('StartupWMClass=com.tiviate.desktop'));")

    # Point the signed updater at Tiviate's own desktop releases. Desktop
    # releases use desktop-vX.Y.Z tags so they cannot collide with Android tags.
    replace('lib/data/update_service.dart',
            "const String kGithubOwner = 'GCHOfficial';",
            "const String kGithubOwner = 'Dex1337x';")
    replace('lib/data/update_service.dart',
            "const String kGithubRepo = 'iptvs';",
            "const String kGithubRepo = 'tiviate';")
    replace('lib/data/update_service.dart',
            "static const _userAgent = 'iptvs-updater';",
            "static const _userAgent = 'tiviate-updater';")
    replace('lib/data/update_service.dart',
            "'iptvs-$version-manifest.json'", "'tiviate-$version-manifest.json'")
    replace('lib/data/update_service.dart',
            "'IPTVS Player $version'", "'Tiviate $version'")
    replace_all('lib/data/update_service.dart',
                "r'^v\\d+\\.\\d+\\.\\d+$'",
                "r'^desktop-v\\d+\\.\\d+\\.\\d+$'")
    replace_all('lib/data/update_service.dart', "tag.substring(1)",
                "tag.substring('desktop-v'.length)")

    # The manifest's exact artifact names are checked before any download.
    replace('lib/data/update_manifest.dart',
            "'iptvs-$version-windows-x64.zip'",
            "'tiviate-$version-windows-x64.zip'")
    replace('lib/data/update_manifest.dart',
            "'iptvs-$version-linux-x86_64.AppImage'",
            "'tiviate-$version-linux-x86_64.AppImage'")

    # Brand detached update helpers and their diagnostic files.
    replace_all('lib/data/update_installer.dart', 'iptvs_update', 'tiviate_update')
    replace_all('lib/data/update_installer.dart', '.iptvs-update-', '.tiviate-update-')
    replace_all('lib/data/update_installer.dart', 'iptvs-updater', 'tiviate-updater')

    # Inno Setup creates its uninstaller inside the install directory. The
    # Windows updater swaps that directory as a unit, so carry the uninstaller
    # into the staged update or Windows' installed-app entry would become stale.
    replace(
        "lib/data/update_installer.dart",
        r"  Move-Item -LiteralPath \\\\$installDir -Destination \\\\$backupDir",
        r"""  foreach (\\$installerFile in @('unins000.exe', 'unins000.dat')) {
    \\$installedUninstaller = Join-Path \\$installDir \\$installerFile
    if (Test-Path -LiteralPath \\$installedUninstaller -PathType Leaf) {
      Copy-Item -LiteralPath \\$installedUninstaller -Destination \\$stageDir -Force
    }
  }
  Move-Item -LiteralPath \\\\$installDir -Destination \\\\$backupDir""",
    )

    # Inno Setup creates its uninstaller inside the install directory. The
    # Windows updater swaps that directory as a unit, so carry the uninstaller
    # into the staged update or Windows' installed-app entry would become stale.
    replace(
        "lib/data/update_installer.dart",
        r"  Move-Item -LiteralPath \\$installDir -Destination \\$backupDir",
        r"""  foreach (\$installerFile in @('unins000.exe', 'unins000.dat')) {
    \$installedUninstaller = Join-Path \$installDir \$installerFile
    if (Test-Path -LiteralPath \$installedUninstaller -PathType Leaf) {
      Copy-Item -LiteralPath \$installedUninstaller -Destination \$stageDir -Force
    }
  }
  Move-Item -LiteralPath \\$installDir -Destination \\$backupDir""",
    )

    # Keep upstream updater tests aligned with the Tiviate release namespace.
    replace_all('test/update_service_test.dart', 'GCHOfficial/iptvs', 'Dex1337x/tiviate')
    replace_all('test/update_service_test.dart', "'v$version'", "'desktop-v$version'")
    replace_all('test/update_service_test.dart', "'iptvs $version'", "'Tiviate $version'")
    for old_tag, new_tag in (
        ("v1.2.3", "desktop-v1.2.3"),
        ("v1.2.4", "desktop-v1.2.4"),
        ("v1.3.0", "desktop-v1.3.0"),
    ):
        # The test fixture contains quoted tag-name values only. Keep the
        # test rewrite limited to those exact values; don't search for regexes
        # that are not present in the test file.
        replace_all('test/update_service_test.dart', f"'{old_tag}'", f"'{new_tag}'")
    replace_all('test/update_manifest_test.dart',
                'iptvs-1.4.2-linux-x86_64.AppImage',
                'tiviate-1.4.2-linux-x86_64.AppImage')
    replace_all('test/update_installer_test.dart',
                'iptvs_update.log', 'tiviate_update.log')
    replace_all('test/update_installer_test.dart',
                'iptvs_update.ps1', 'tiviate_update.ps1')
    replace_all('test/update_installer_test.dart',
                "'iptvs.exe'", "'tiviate.exe'")
    replace_all('test/update_installer_test.dart',
                r'C:\Apps\IPTVS Player', r'C:\Apps\Tiviate')


    replace(
        "test/update_installer_test.dart",
        "    test('records a transcript so a failed helper is diagnosable', () {",
        """    test('preserves the Inno Setup uninstaller during an update', () {
      expect(
        script,
        contains(r"foreach ($installerFile in @('unins000.exe', 'unins000.dat'))"),
      );
      expect(
        script,
        contains(r'Copy-Item -LiteralPath $installedUninstaller -Destination $stageDir -Force'),
      );
    });

    test('records a transcript so a failed helper is diagnosable', () {""",
    )

    replace(
        "test/update_installer_test.dart",
        "    test('records a transcript so a failed helper is diagnosable', () {",
        """    test('preserves the Inno Setup uninstaller during an update', () {
      expect(
        script,
        contains(r"foreach ($installerFile in @('unins000.exe', 'unins000.dat'))"),
      );
      expect(
        script,
        contains(r'Copy-Item -LiteralPath $installedUninstaller -Destination $stageDir -Force'),
      );
    });

    test('records a transcript so a failed helper is diagnosable', () {""",
    )

    # Provider/playlist EPG can be disabled per source without disabling
    # user-added XMLTV top-up guides. This preference lives in SourceConfig's
    # existing settings blob, preserving backwards compatibility and cloud sync.
    replace(
        "lib/sources/source_config.dart",
        "  /// Extra XMLTV guide URLs, one per line in `fields['epgUrls']`.",
        """  /// Whether to ingest the provider/playlist-owned guide. Defaults to true
  /// for old configs; user-added XMLTV guides are independent of this switch.
  bool get useBuiltInEpg => settings['useBuiltInEpg'] != false;

  /// Extra XMLTV guide URLs, one per line in `fields['epgUrls']`.""",
    )
    replace(
        "lib/sources/source_config.dart",
        "          mac: fields['mac']!,\n          extraEpgUrls: extraEpgUrls,",
        "          mac: fields['mac']!,\n          extraEpgUrls: extraEpgUrls,\n          useBuiltInEpg: useBuiltInEpg,",
    )
    replace(
        "lib/sources/source_config.dart",
        "          extraEpgUrls: extraEpgUrls,\n          playlistExpiryHint:",
        "          extraEpgUrls: extraEpgUrls,\n          useBuiltInEpg: useBuiltInEpg,\n          playlistExpiryHint:",
    )
    replace(
        "lib/sources/source_config.dart",
        "          epgUrl: _opt('epgUrl'),\n          extraEpgUrls: extraEpgUrls,",
        "          epgUrl: _opt('epgUrl'),\n          extraEpgUrls: extraEpgUrls,\n          useBuiltInEpg: useBuiltInEpg,",
    )

    replace(
        "lib/sources/m3u_source.dart",
        "  final String? epgUrl;\n",
        "  final String? epgUrl;\n\n  /// Whether the playlist's own EPG URL/header is used. Extra guides remain active.\n  final bool useBuiltInEpg;\n",
    )
    replace(
        "lib/sources/m3u_source.dart",
        "    this.epgUrl,\n    this.extraEpgUrls = const [],",
        "    this.epgUrl,\n    this.extraEpgUrls = const [],\n    this.useBuiltInEpg = true,",
    )
    replace(
        "lib/sources/m3u_source.dart",
        "    final primary = epgUrl ?? _headerEpgUrl;",
        "    final primary = useBuiltInEpg ? (epgUrl ?? _headerEpgUrl) : null;",
    )
    replace(
        "lib/sources/m3u_source.dart",
        "    final names = epgNameIndexFor(channels, extraCount: urls.length - 1);",
        "    final names = epgNameIndexFor(\n      channels,\n      extraCount: urls.length - (hasPrimary ? 1 : 0),\n    );",
    )

    replace(
        "lib/sources/xtream_source.dart",
        "  final List<String> extraEpgUrls;\n",
        "  final List<String> extraEpgUrls;\n\n  /// Whether the panel's own xmltv.php guide is used. Extra guides remain active.\n  final bool useBuiltInEpg;\n",
    )
    replace(
        "lib/sources/xtream_source.dart",
        "    this.extraEpgUrls = const [],\n    this.catchupTimezone,",
        "    this.extraEpgUrls = const [],\n    this.useBuiltInEpg = true,\n    this.catchupTimezone,",
    )
    replace(
        "lib/sources/xtream_source.dart",
        "    final urls = <String>[\n      _xmltvUri.toString(),",
        "    final urls = <String>[\n      if (useBuiltInEpg) _xmltvUri.toString(),",
    )
    replace(
        "lib/sources/xtream_source.dart",
        "    final names = epgNameIndexFor(channels, extraCount: urls.length - 1);",
        "    final names = epgNameIndexFor(\n      channels,\n      extraCount: urls.length - (useBuiltInEpg ? 1 : 0),\n    );",
    )
    replace(
        "lib/sources/xtream_source.dart",
        "          nameToChannelIds: i == 0 ? const {} : names,",
        "          nameToChannelIds: useBuiltInEpg && i == 0 ? const {} : names,",
    )

    replace(
        "lib/sources/stalker_source.dart",
        "  final List<String> extraEpgUrls;\n",
        "  final List<String> extraEpgUrls;\n\n  /// Whether the portal's own guide is used. Extra XMLTV guides remain active.\n  final bool useBuiltInEpg;\n",
    )
    replace(
        "lib/sources/stalker_source.dart",
        "    this.extraEpgUrls = const [],\n    this.profile = MagProfile.mag250,",
        "    this.extraEpgUrls = const [],\n    this.useBuiltInEpg = true,\n    this.profile = MagProfile.mag250,",
    )
    replace(
        "lib/sources/stalker_source.dart",
        "    final feeds = <EpgGuideFeed>[\n      EpgGuideFeed(\n        open: () async* {\n          yield await _portalEpg();\n        },\n      ),\n    ];",
        "    final feeds = <EpgGuideFeed>[\n      if (useBuiltInEpg)\n        EpgGuideFeed(\n          open: () async* {\n            yield await _portalEpg();\n          },\n        ),\n    ];",
    )
    replace(
        "lib/sources/stalker_source.dart",
        "    for (final url in extraEpgUrls.take(kMaxEpgGuides - 1)) {",
        "    for (final url in extraEpgUrls.take(\n      kMaxEpgGuides - (useBuiltInEpg ? 1 : 0),\n    )) {",
    )
    replace(
        "lib/sources/stalker_source.dart",
        "    if (feeds.length <= 1) return null;",
        "    if (feeds.isEmpty) return null;\n    if (useBuiltInEpg && feeds.length == 1) return null;",
    )

    replace(
        "lib/screens/source_settings_screen.dart",
        "  void _addEpgGuide() {",
        """  bool get _useBuiltInEpg => _config.useBuiltInEpg;
  bool get _hasBuiltInGuide =>
      _builtInGuideLabel != null && _useBuiltInEpg;

  Future<void> _setUseBuiltInEpg(bool enabled) async {
    final settings = <String, dynamic>{..._config.settings};
    if (enabled) {
      settings.remove('useBuiltInEpg');
    } else {
      settings['useBuiltInEpg'] = false;
    }
    await _save(_config.copyWith(settings: settings));
    await widget.db.invalidateEpg(_config.id);
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          enabled
              ? 'Provider/playlist guide enabled — applied on next reload'
              : 'Provider/playlist guide disabled — extra guides remain enabled',
        ),
      ),
    );
  }

  void _addEpgGuide() {""",
    )
    replace(
        "lib/screens/source_settings_screen.dart",
        "                            if (_builtInGuideLabel != null)\n                              Padding(",
        """                            if (_builtInGuideLabel != null)
                              SwitchListTile.adaptive(
                                contentPadding: const EdgeInsets.symmetric(
                                  horizontal: 6,
                                ),
                                title: const Text('Use playlist/provider EPG'),
                                subtitle: const Text(
                                  'Turn this off to ignore the playlist or provider guide. '
                                  'Your extra XMLTV guides will continue to work.',
                                ),
                                value: _useBuiltInEpg,
                                onChanged: _setUseBuiltInEpg,
                              ),
                            if (_hasBuiltInGuide)
                              Padding(""",
    )
    replace_all(
        "lib/screens/source_settings_screen.dart",
        "_builtInGuideLabel == null ? 1 : 2",
        "_hasBuiltInGuide ? 2 : 1",
    )
    replace_all(
        "lib/screens/source_settings_screen.dart",
        "_builtInGuideLabel == null\n                                                    ? 0\n                                                    : 1",
        "_hasBuiltInGuide ? 1 : 0",
    )

    replace(
        "test/source_config_test.dart",
        "    test('build applies persisted catch-up overrides', () {",
        """    test('provider EPG defaults on and can be disabled persistently', () {
      expect(base.useBuiltInEpg, isTrue);
      final disabled = base.copyWith(
        settings: const {'useBuiltInEpg': false},
      );
      expect(disabled.useBuiltInEpg, isFalse);
      expect(
        SourceConfig.fromJson(disabled.toJson()).useBuiltInEpg,
        isFalse,
      );
      expect((disabled.build() as XtreamSource).useBuiltInEpg, isFalse);
      expect((base.build() as XtreamSource).useBuiltInEpg, isTrue);
    });

    test('the built-in EPG preference reaches M3U and Stalker sources', () {
      final m3u = SourceConfig(
        id: 'm3u',
        kind: SourceKind.m3u,
        label: 'M3U',
        fields: const {'playlistUrl': 'https://example.invalid/list.m3u'},
        settings: const {'useBuiltInEpg': false},
      ).build();
      expect((m3u as dynamic).useBuiltInEpg, isFalse);

      final stalker = SourceConfig(
        id: 'stalker',
        kind: SourceKind.stalker,
        label: 'Stalker',
        fields: const {
          'portal': 'https://example.invalid/c/',
          'mac': '00:1A:79:00:00:00',
        },
        settings: const {'useBuiltInEpg': false},
      ).build();
      expect((stalker as dynamic).useBuiltInEpg, isFalse);
    });

    test('build applies persisted catch-up overrides', () {""",
    )


    print("Applied Tiviate desktop branding and signed-updater integration.")


if __name__ == "__main__":
    main()
