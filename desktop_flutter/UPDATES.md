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

## One-time signing configuration

The updater verifies the release manifest with Ed25519 before trusting the
artifact metadata. The private key must never be committed to the repository.

Create an encrypted Ed25519 private key locally:

```sh
openssl genpkey -algorithm ED25519 -aes-256-cbc -pass pass:'CHOOSE-A-LONG-UNIQUE-PASSPHRASE' -out tiviate-update-private.pem
```

Derive the public key (32 raw bytes, Base64) and encode the encrypted private
key for GitHub Actions:

```sh
openssl pkey -in tiviate-update-private.pem -passin pass:'CHOOSE-A-LONG-UNIQUE-PASSPHRASE' -pubout -outform DER | tail -c 32 | base64 -w0
base64 -w0 tiviate-update-private.pem
```

Configure these repository settings:

- Repository **Variable** `UPDATE_MANIFEST_PUBLIC_KEY`: the first command's
  Base64 output.
- Protected **release environment Secret** `UPDATE_MANIFEST_PRIVATE_KEY_BASE64`:
  the second command's Base64 output.
- Protected **release environment Secret** `UPDATE_MANIFEST_PRIVATE_KEY_PASSWORD`:
  the passphrase used when creating the key.

The workflow checks that the public and private keys match before publishing.
Keep a secure offline backup of the private key. If it is lost, existing
installations cannot verify future update manifests unless a trusted key
rotation mechanism is shipped first.

No release is published automatically from ordinary branch builds. Android
sources, APK workflows and Android release tags are not modified by this
desktop updater.
