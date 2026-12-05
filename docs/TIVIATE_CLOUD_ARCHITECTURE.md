# Tiviate Cloud: Accounts, Sync, Administration and Remote Support

Status: architecture proposal; not deployed. This document records the agreed product direction. It does not claim that cloud accounts, sync, administration or remote support currently exist.

## Product goal

Provide one optional Tiviate account that works across Android, Windows and Linux. A user can configure their library once and synchronise selected configuration between devices. The service synchronises configuration and state only; it must not proxy, host or relay IPTV or Stremio media streams.

Local-only use remains fully supported when a user does not want an account or cloud sync.

## Proposed hosting architecture

- **GitHub Pages**: static public website and account portal frontend (or another static host). GitHub Pages is not an authentication service, database or API backend.
- **Supabase (provisional recommendation)**: Auth, Postgres and narrowly scoped API/RLS policies. Confirm current pricing, region availability, data processing terms and operational limits before production.
- **Client apps**: Android and desktop authenticate to the same API and share a versioned sync contract.
- **No media proxy**: stream playback remains direct from the user's configured provider/add-on.

Before production, compare Supabase with Firebase and Cloudflare Workers + D1. Select the backend after reviewing costs, EU data residency, backup/restore, rate limits, support burden and security controls.

## Account capabilities

- Registration, sign-in, email verification, password reset and session management.
- Optional account mode; all core app features work locally without login.
- Device inventory with friendly name, platform, app version and last sync time.
- Revoke a device/session remotely.
- Selective sync by category and by individual playlist/add-on.
- Sync preferences, favourites, watch history and playback position where enabled.
- Offline-first local changes with a retry queue.
- Versioned records, deterministic conflict handling and migration.
- User export, account deletion and clear privacy/data-retention controls.

## Data classification and encryption

Sensitive fields include Xtream server/user/password, M3U URLs (which may contain embedded tokens), Stalker portal/MAC configuration, Stremio add-on URLs and private add-on configuration. Treat all of these as secrets.

- Encrypt sensitive configuration on the client before upload; the service stores ciphertext, not provider credentials or decrypted playlist URLs.
- Use authenticated encryption and a documented versioned envelope format with nonce, algorithm/version and key identifier.
- Derive or unwrap encryption keys using a reviewed password-based key derivation/key-wrapping design. Do not equate the login password directly with an encryption key.
- Password reset must not silently make old encrypted data readable or destroy it. Design explicit recovery-key/device-transfer flows and explain the consequences to users.
- Keep non-sensitive metadata minimal. Do not put secret URLs, usernames, passwords, access tokens or decrypted payloads in logs, analytics, crash reports or admin views.
- Store local secrets in Android Keystore and platform-appropriate secure storage on desktop; protect database files and backups.
- TLS in transit, strict row-level authorization, least privilege, rate limits, abuse protection and security testing are mandatory.

The precise cryptographic protocol must be reviewed before implementation and must not be improvised from custom primitives.

## Sync contract

Use a versioned schema with stable IDs and per-record revisions. Each client maintains a local change journal and sync cursor. Server writes are authenticated and scoped to the current account. Conflict rules should be explicit:
- User edits to the same setting: last-write-wins by server revision, with conflict visibility for important configuration.
- Playlist/add-on additions and removals: merge by stable ID; deletion tombstones prevent old devices resurrecting removed items.
- Favourites/history: merge sets/events; allow user-controlled history sync.
- Secrets: encrypted blobs only; clients decrypt locally.
- Device revocation: reject subsequent sync requests from revoked sessions.

## Owner and admin portal

Separate the owner identity from normal user accounts. Use MFA and least-privilege roles:
- **Owner**: platform-wide user/device/support administration.
- **Administrator**: account status and device management.
- **Support**: approved troubleshooting sessions and redacted diagnostics only.
- **User**: own devices and data.

Admin functions:
- Search users by account identifier.
- Suspend/reactivate accounts subject to documented policy.
- Inspect device/app version and sync health metadata.
- Revoke sessions/devices.
- View redacted diagnostics and support history.
- Audit every privileged action.

Administrators must never be able to read decrypted IPTV credentials or private add-on configuration. Avoid collecting more personal data than needed.

## Consent-based remote support

Remote support must never be unattended or covert.

1. User explicitly opens Remote Support in Tiviate.
2. App creates a cryptographically random, single-use pairing code with a short expiry (target: five minutes).
3. Admin enters the code in the authenticated admin portal.
4. App displays the administrator identity, requested permissions and session duration.
5. User explicitly approves each requested scope.
6. Session is established over an authenticated, encrypted channel.
7. User sees a persistent support indicator and can terminate immediately.
8. Session expires automatically; all starts, approvals, scope changes and termination are audited.

Separate permissions:
- **Diagnostics**: user-approved, redacted app/device logs and connection test results.
- **Screen viewing**: explicit approval; no hidden capture.
- **Remote UI control**: separate explicit approval, limited to Tiviate UI; never general OS control, shell, file access or credential reveal.

No remote session should be possible from the pairing code alone. Codes must be rate-limited, bound to a specific user/device/session, replay-resistant and invalidated on use or expiry.

## Stremio add-on integration

Treat Stremio add-ons as an optional catalog source. Sync add-on configuration as encrypted data where it contains private URLs/tokens. Add-on requests and media playback remain client-side. Provide catalog/detail/episode/stream choice UI, and clearly indicate when a specific file choice is not exposed by the add-on. Respect add-on terms, privacy, content rights and DRM; do not bundle or scrape media.

## Delivery plan

1. Inventory Android and desktop data models and every sensitive field.
2. Complete backend comparison and threat model; select region/provider and schema.
3. Define/review encryption envelope, device enrolment and recovery UX.
4. Implement backend auth, RLS/access rules, versioned sync API and tests.
5. Build static web account/device portal.
6. Integrate desktop client on `cloud-sync-admin` / desktop development branch.
7. Integrate Android on a separate feature branch, isolated from the APK release workflow.
8. Add sync, export/delete, device revocation and migration tests across platforms.
9. Add owner/admin portal and consent-based support sessions.
10. Security review, privacy documentation, operational monitoring and staged deployment.

## Acceptance criteria

- Local-only mode is complete and unaffected by cloud outages.
- A user can sign in on Android and desktop and selectively sync the same configuration.
- Provider secrets and private add-on configuration are ciphertext at rest on the service and never visible to admins.
- Account recovery behavior is explicit and tested.
- Revoked devices cannot continue syncing.
- Users can export and delete their account data.
- Support pairing requires explicit per-session/per-scope approval, shows a persistent indicator and can be stopped instantly.
- No remote support capability grants general computer access.
- Automated tests cover authorization boundaries, encryption/decryption, sync conflicts, offline retry, migrations, revocation, account deletion and support-session expiry/replay.
- No production claim until deployment and independent security review are complete.

## Repository safety

- Development must not be pushed to `main`.
- Do not modify or trigger the existing Android APK release workflow.
- Android integration belongs on a separate feature branch and must be tested independently.
- GitHub Issues are disabled in this repository; this architecture document is the initial tracked design artifact.
