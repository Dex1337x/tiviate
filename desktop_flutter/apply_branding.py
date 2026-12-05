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

    print("Applied Tiviate desktop branding and signed-updater integration.")


if __name__ == "__main__":
    main()
