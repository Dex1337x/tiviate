# Tiviate Desktop updates

Tiviate's Windows and Linux desktop builds use the signed in-app updater integrated
into the Flutter player, with platform-specific installation paths.

## What users get

- A startup update check, throttled to once every six hours.
- An update dialog showing the new version and release notes.
- A download progress indicator and SHA-256 verification.
- Windows: a detached helper stages the signed portable ZIP, waits for Tiviate to
  close, replaces the installed files and relaunches the app. The helper is also
  patched to preserve Inno Setup uninstaller files when the app was installed by
  the Setup EXE.
- Linux AppImage: the helper stages and replaces the running AppImage, relaunches
  it and rolls back to the previous image if the new one cannot start.
- A manual Check for updates action is also available in the app.

## Installer formats

The desktop release workflow is intended to publish:

- **Windows Setup EXE:** per-user Inno Setup installer, Start Menu shortcut,
  optional Desktop shortcut and normal Windows uninstall registration.
- **Windows portable ZIP:** extractable portable build; the signed in-app updater
  uses this payload on Windows.
- **Linux .deb:** Debian/Ubuntu package installed under /opt/tiviate, with a
  desktop launcher and package-manager uninstall support.
- **Linux AppImage:** self-contained application image with the signed in-app
  updater enabled.

A Debian/Ubuntu installation is updated by installing a newer .deb package;
the AppImage updater must not overwrite package-manager-owned files. Other Linux
installations that are not AppImages fall back to the GitHub release page.

Windows Setup defaults to the current user's
%LOCALAPPDATA%\Programs\Tiviate directory and does not require administrator
rights. Portable Windows installations must also be in a directory writable by
the current user. App data and user settings must remain outside the application
installation directory so an update or uninstall does not remove a user's
playlists, EPG configuration or preferences.

A Flatpak artifact is not currently produced. It should only be added after the
sandbox permissions, MPV playback, portal-based file access, update path and
uninstall behaviour have been validated.

## Release process

Desktop releases are separate from Android releases. Push a tag in this form:

    desktop-v1.0.1

The release-desktop.yml workflow builds the Windows x64 portable ZIP and
Setup EXE, plus the Linux x86-64 AppImage and Debian package. The signed update
manifest currently covers the Windows ZIP and Linux AppImage; the Setup EXE and
.deb are installation media, not updater payloads. The updater accepts only
desktop-vX.Y.Z tags and the expected Tiviate artifact filenames.

## One-time signing identity provisioning

The release signer uses one long-lived Ed25519 key. The public key is embedded
in the application; the encrypted private key is used only by the protected
GitHub release environment. Do not generate a fresh key for each build: users
would reject updates signed by a different key.

Generate the key pair on a trusted Windows or Linux machine:

    python desktop_flutter/provision_update_signing.py

The script requires OpenSSL and prompts for a strong passphrase (at least 20
characters). It generates an encrypted private key locally and writes protected
files under ~/.tiviate-update-signing:

- UPDATE_MANIFEST_PUBLIC_KEY.txt — public key; configure as the repository
  Actions variable UPDATE_MANIFEST_PUBLIC_KEY.
- UPDATE_MANIFEST_PRIVATE_KEY_BASE64.txt — encrypted private key encoded as
  Base64; configure as the release environment secret
  UPDATE_MANIFEST_PRIVATE_KEY_BASE64.
- The passphrase you chose — configure as the release environment secret
  UPDATE_MANIFEST_PRIVATE_KEY_PASSWORD.
- tiviate-update-ed25519-private.pem — encrypted private key; retain a
  secure offline backup.

The script refuses to overwrite an existing non-empty key directory. It does
not upload keys, print private key material, or place secrets in the repository.
Copy each value directly into the named GitHub setting. Restrict who can approve
and run the release environment. The workflow verifies that the private and
public keys match before signing any release.

**Never commit, email, or upload the private PEM or Base64 private-key file to
the repository.** Anyone who obtains the private key and its passphrase can
sign malicious updates. Keep an offline backup. If the key is lost, existing
installations cannot verify future update manifests unless a trusted key
rotation mechanism is shipped first.

No release is published automatically from ordinary branch builds. Android
sources, APK workflows and Android release tags are not modified by this
desktop updater.
