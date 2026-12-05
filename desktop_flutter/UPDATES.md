# Tiviate Desktop updates

Tiviate's Windows and Linux desktop builds use the signed in-app updater
integrated into the Flutter player.

## What users get

- A startup update check, throttled to once every six hours.
- An update dialog showing the new version and release notes.
- A download progress indicator and SHA-256 verification.
- Windows: a detached helper safely stages the portable ZIP, waits for Tiviate
  to close, replaces the installed files and relaunches the app.
- Linux: the same flow replaces and relaunches the running AppImage, with
  rollback to the previous image if the new one cannot start.
- A manual **Check for updates** action is also available in the app.

The Linux in-app installer is supported when Tiviate is running as an AppImage.
An extracted Flutter bundle or distro-managed package falls back to the GitHub
release page. On Windows, install the portable folder somewhere the current
user can write (rather than a protected Program Files directory) so the updater
can replace it.

## Release process

Desktop releases are separate from Android releases. Push a tag in this form:

```text
desktop-v1.0.1
```

The `release-desktop.yml` workflow builds the Windows x64 portable ZIP and
Linux x86-64 AppImage, creates a signed manifest, and publishes both binaries,
the manifest and its detached signature. The updater accepts only
`desktop-vX.Y.Z` tags and the expected Tiviate artifact filenames.

## One-time signing identity provisioning

The release signer uses one long-lived Ed25519 key. The public key is embedded
in the application; the encrypted private key is used only by the protected
GitHub release environment. Do not generate a fresh key for each build: users
would reject updates signed by a different key.

Generate the key pair on a trusted Windows or Linux machine:

```sh
python desktop_flutter/provision_update_signing.py
```

The script requires OpenSSL and prompts for a strong passphrase (at least 20
characters). It generates an encrypted private key locally and writes protected
files under `~/.tiviate-update-signing`:

- `UPDATE_MANIFEST_PUBLIC_KEY.txt` — public key; configure as the repository
  Actions variable `UPDATE_MANIFEST_PUBLIC_KEY`.
- `UPDATE_MANIFEST_PRIVATE_KEY_BASE64.txt` — encrypted private key encoded as
  Base64; configure as the `release` environment secret
  `UPDATE_MANIFEST_PRIVATE_KEY_BASE64`.
- The passphrase you chose — configure as the `release` environment secret
  `UPDATE_MANIFEST_PRIVATE_KEY_PASSWORD`.
- `tiviate-update-ed25519-private.pem` — encrypted private key; retain a
  secure offline backup.

The script refuses to overwrite an existing non-empty key directory. It does
not upload keys, print private key material, or place secrets in the repository.
Copy each value directly into the named GitHub setting. Restrict who can approve
and run the `release` environment. The workflow verifies that the private and
public keys match before signing any release.

**Never commit, email, or upload the private PEM or Base64 private-key file to
the repository.** Anyone who obtains the private key and its passphrase can
sign malicious updates. Keep an offline backup. If the key is lost, existing
installations cannot verify future update manifests unless a trusted key
rotation mechanism is shipped first.

No release is published automatically from ordinary branch builds. Android
sources, APK workflows and Android release tags are not modified by this
desktop updater.
