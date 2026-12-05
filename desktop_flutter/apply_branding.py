#!/usr/bin/env python3
"""Apply Tiviate's desktop-only brand layer to the pinned upstream checkout.

The upstream project is a git submodule, so we keep our integration as a
reviewable, repeatable patch in the parent repository instead of editing the
submodule working tree or touching Android/iOS sources.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent / "upstream"


def replace(path: str, old: str, new: str) -> None:
    file = ROOT / path
    text = file.read_text(encoding="utf-8")
    if new in text:
        return
    if old not in text:
        raise SystemExit(f"Brand patch expected text not found in {path}: {old!r}")
    file.write_text(text.replace(old, new), encoding="utf-8")


def main() -> None:
    if not ROOT.is_dir():
        raise SystemExit(f"Upstream checkout missing: {ROOT}")

    # Flutter window/app metadata and the visible home-screen wordmark.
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

    # Linux binary identity, window title and launcher metadata.
    replace('linux/CMakeLists.txt', 'set(BINARY_NAME "iptvs")', 'set(BINARY_NAME "tiviate")')
    replace(
        'linux/CMakeLists.txt',
        'set(APPLICATION_ID "com.gchofficial.iptvs")',
        'set(APPLICATION_ID "com.tiviate.desktop")',
    )
    replace('linux/runner/my_application.cc', '"IPTVS Player"', '"Tiviate"')
    replace(
        'linux/com.gchofficial.iptvs.desktop',
        'Name=IPTVS Player',
        'Name=Tiviate',
    )
    replace(
        'linux/com.gchofficial.iptvs.desktop',
        'Comment=Cross-platform IPTV player',
        'Comment=Live TV, movies and series',
    )
    replace('linux/com.gchofficial.iptvs.desktop', 'Exec=iptvs', 'Exec=tiviate')
    replace(
        'linux/com.gchofficial.iptvs.desktop',
        'Icon=com.gchofficial.iptvs',
        'Icon=com.tiviate.desktop',
    )
    replace(
        'linux/com.gchofficial.iptvs.desktop',
        'StartupWMClass=com.gchofficial.iptvs',
        'StartupWMClass=com.tiviate.desktop',
    )

    # Windows executable name and Explorer's product/file metadata. The
    # upstream launcher artwork remains the purple play mark used by Tiviate.
    replace('windows/CMakeLists.txt', 'project(iptvs LANGUAGES CXX)', 'project(tiviate LANGUAGES CXX)')
    replace('windows/CMakeLists.txt', 'set(BINARY_NAME "iptvs")', 'set(BINARY_NAME "tiviate")')
    replace('windows/runner/Runner.rc', 'VALUE "CompanyName", "GCHOfficial" "\\0"', 'VALUE "CompanyName", "Tiviate" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "FileDescription", "iptvs" "\\0"', 'VALUE "FileDescription", "Tiviate IPTV Player" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "InternalName", "iptvs" "\\0"', 'VALUE "InternalName", "tiviate" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "OriginalFilename", "iptvs.exe" "\\0"', 'VALUE "OriginalFilename", "tiviate.exe" "\\0"')
    replace('windows/runner/Runner.rc', 'VALUE "ProductName", "iptvs" "\\0"', 'VALUE "ProductName", "Tiviate" "\\0"')

    print("Applied Tiviate desktop branding.")
    

if __name__ == "__main__":
    main()
