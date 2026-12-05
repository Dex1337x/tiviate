# Tiviate Delivery Order and Release Gates

This is the agreed execution order for the Tiviate ecosystem. It is intentionally sequential: finish and validate the PC application first, then deliver the website/cloud/admin services, and only then begin Android client integration.

## Non-negotiable sequencing

1. **PC application first.** Do not start Android feature changes or cloud sync integration in Android while the desktop client is incomplete.
2. **Website and backend second.** Build, configure, secure and deploy the public site, account service, cloud API and owner/admin portal after the PC client has passed its feature and packaging gates.
3. **Android integration last.** Only after PC + website/backend are deployed and tested should Android be updated to consume the same stable API and sync contract.
4. Keep all development on feature branches. Do not merge to `main`, change the existing APK workflow, or publish a production Android APK as part of this sequence.

## Phase A — Complete the PC application

### A1. Make the current application honest and navigable
- Replace every dead navigation action with a real screen or a clearly disabled item with an explanation.
- Make playlist add/edit/remove, active selection, refresh, loading and error states first-class.
- Add persistent local storage and secure credential storage.
- Fix selection/search/group filtering so they operate on stable channel IDs rather than relying on table row indices.
- Add automated UI and parser tests.

### A2. Provider support
- Local M3U/M3U8 file.
- Remote M3U/M3U8 URL, User-Agent and optional XMLTV URL.
- Xtream Codes login, account validation, live categories/channels, VOD categories/items/details and provider EPG.
- Stalker/Ministra portal and MAC login, with the same endpoint/handshake behavior as Android.
- Edit, delete, rename, enable/disable, refresh and per-source error handling.

Use Android's shared `core` Kotlin/JVM implementation where possible. If desktop cannot consume it directly, port behavior with golden fixtures and tests against the Android implementation. Never invent provider protocol details.

### A3. Actual guide and library
- XMLTV ingestion, timezone normalization, channel matching, now/next and programme detail.
- Real EPG only; no placeholder programme data presented as real.
- Movies and Series catalog, search, categories, pagination, metadata, seasons/episodes and playback.
- Favourites, recent/history, continue watching, catch-up and supported recording behavior.
- Backup/restore compatible with Android's documented export schema.

### A4. Playback, controls and settings
- Replace the temporary playback backend with the agreed embedded libVLC backend behind a player abstraction.
- Test HLS, MPEG-TS, common codecs, audio tracks, subtitles, aspect ratio, buffering and error recovery.
- Couch-first navigation: keyboard, media keys, Xbox/XInput controller hotplug, D-pad/left stick, focus rings, back/select, configurable mappings and on-screen legends.
- Port all applicable Android settings and screen behaviors; mark genuinely mobile-only functions as not applicable with a reason.
- Keep resource use low: asynchronous network, lazy/paged lists, bounded caches, no needless polling.

### A5. PC release gate
Do not call the PC version complete until:
- All four playlist types work end-to-end.
- Real EPG and VOD flows are tested.
- All applicable parity audit rows are implemented or explicitly justified as not applicable.
- Controller/keyboard navigation works through every shipped screen.
- Windows x64 installer and portable package are present in the release; Linux Flatpak installs and launches.
- Playback and persistence tests pass on clean machines.
- README and release notes accurately state supported OS versions and known limitations.
- Windows 7/8.1 support is either genuinely built/tested or clearly excluded; do not imply support without validation.

## Phase B — Website, backend, cloud and owner/admin portal

Only begin production configuration after Phase A passes.

- Static public website hosted on GitHub Pages or another selected static host.
- Separately hosted backend for identity, database and APIs; GitHub Pages itself cannot host backend logic.
- Select backend after evaluating EU region/data residency, cost, backups, RLS/access controls, rate limits and operational burden.
- Account registration, verification, login, reset, sessions and device inventory.
- Client-side encryption for provider secrets and private add-on configuration; documented key recovery and device enrolment.
- Selective offline-first sync, conflict handling, schema migration, export and account deletion.
- Owner/admin roles, MFA, user/device/session controls and audited actions.
- Consent-based remote support with single-use short-lived pairing code, explicit scope approval, visible session state, immediate stop and automatic expiry.
- No admin access to decrypted IPTV credentials; no silent or unattended remote access.
- Deployment secrets, domain/DNS, email sender and provider billing must be configured by the account owner. Never commit secrets.

### Website/cloud release gate
- Production HTTPS and domain verified.
- Auth, access policies and encryption reviewed and tested.
- Account recovery, export, deletion, device revocation and sync conflict tests pass.
- Admin privilege boundaries and audit trail tested.
- Remote support pairing/replay/expiry/consent tests pass.
- Privacy notice, retention policy, support process and operational monitoring published.

## Phase C — Android integration (last)

Only after Phase A and Phase B gates pass:
- Add optional sign-in; local-only mode remains fully functional.
- Integrate the stable versioned cloud sync API and encryption/recovery contract.
- Add device list and user-controlled sync selections.
- Add the consent-based remote-support screen and scope approval UI.
- Integrate Stremio add-on configuration sync where supported.
- Keep all Android changes on a separate feature branch.
- Do not modify or trigger the existing APK release workflow until the owner explicitly approves a release.
- Run Android regression tests, backup compatibility tests and cross-device sync tests before release.

## Current verified starting point

The existing desktop source is still a prototype:
- It imports local M3U/M3U8 files and uses Qt Multimedia.
- The navigation buttons for Movies & Series, Search, Recordings and Settings currently only update a status label saying the section is on the roadmap.
- Xtream and Stalker login flows are not implemented.
- The current guide uses placeholder programme text.
- The current desktop README explicitly lists these limitations.

The cloud architecture and parity audit documents are design artifacts, not deployed services or implemented functionality. Every milestone must be verified by code review, CI and test evidence before being marked complete.
