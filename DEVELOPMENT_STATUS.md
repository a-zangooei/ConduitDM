# Development Status — Conduit DM

**Active Phase:** Phase 2 — Real TDLib Telegram Authentication & Multi-Account Management  
**Last Updated:** 2026-12-19

## Completed Features (Phase 1 & Phase 2)
- **Foundation (Phase 1):** Unique `applicationId` (`com.aistudio.conduitdm.kxvptr`), custom adaptive launcher icon, offline Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), modular package boundaries, `StorageMonitor`, `NetworkMonitor`, `TcpProxyProbe`, `CredentialVault` (Android Keystore AES-256-GCM), `ErrorHandler`/`AppError`, and adaptive 9-screen Material 3 UI shell.
- **TDLib Engine Integration (Phase 2):** Bumped `minSdk` to `26`; bundled `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, 4 ABIs, 16 KB aligned, Boost Software License 1.0) and `com.google.zxing:core:3.5.4` (Apache 2.0) with ProGuard keep rules.
- **Encrypted Multi-Account Isolation:** `SessionKeyManager` generates a random 32-byte key per account wrapped by Android Keystore AES-256-GCM. Each account stores its TDLib files inside `noBackupFilesDir/tdlib/<sessionDirName>/{db, files}` with `SetLogVerbosityLevel(0)`, suppressed log callbacks, and targeted logout directory cleanup.
- **Real Authentication Flows:** `TelegramAuthDialog` with searchable country picker, E.164 normalization, dynamic `CodeDeliveryChannel` display (never assuming SMS), resend countdown, invalid/expired code errors, `FLOOD_WAIT` cooldown timer, 2FA password step with hint, scannable ZXing QR login (expiry, refresh, copy, cancel), and per-account Production/Test DC toggle.
- **Room Database v3:** Non-destructive `MIGRATION_2_3` adds `dbKeyEncrypted`, `useTestDc`, `telegramUserId`, `displayName`, `username`, `lastConnectionState`, and `lastConnectedAtMillis` to `accounts`.
- **Observable Connection State:** Exact 7 states (`Initializing`, `Connecting`, `Connected`, `Waiting for Auth`, `Disconnected`, `Reconnecting`, `Failed`) exposed via `StateFlow` across Accounts and Dashboard.
- **Expanded Log Redaction:** Scrubs `login_code=`, `code=`, `encryption_key=`, `db_key=`, and `tg://login?token=...` in addition to API hashes, passwords, tokens, and phone numbers.

## Incomplete / Deferred Features (By Design)
- **Foreground Download Engine & Chunked Transfers (Next Phase):** Queue persistence exists; active `downloadFile` transfers, `ForegroundService` (`dataSync`), SHA-256 verification, and `WorkManager` scheduling remain deferred.
- **Embedded VPN Tunnel Protocols (Phase 4):** VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard execution awaits `sing-box` (`libbox.aar`, GPLv3) integration and `VpnService`.

## Known Technical Limitations & Notes
- Automated unit/Robolectric suites run offline using a deterministic fake `TelegramSessionTransport`. Live end-to-end Telegram authentication requires the user's own API ID and API Hash from `my.telegram.org` and interactive phone/QR confirmation on a device or streaming emulator.
- `sing-box` (`libbox.aar`) is **GNU GPLv3** and ~20–40+ MB compressed; license review required before bundling.

## Known Bugs
- None identified in Phase 2 compilation or unit test suites.

## Current Build Status
- **PASSING** — Debug APK compiled cleanly via `compile_applet` (Kotlin 2.4.21, AGP 9.1.1, KSP 2.3.14, Room 2.7.0, `minSdk 26`, TDLib `0.1.6`, ZXing `3.5.4`).

## Test Results
- **PASSING** — `./gradlew :app:testDebugUnitTest` (`BUILD SUCCESSFUL in 28s`):
  - `ConduitCoreUnitTest` (domain parsers, validators, redactor, confinement, scheduler, formatters)
  - `ConduitDatabaseTest` (Robolectric Room v3 CRUD, foreign keys, `MIGRATION_1_2`, `MIGRATION_2_3`)
  - `ConduitRepositoryAndDiTest` (all 8 repository contracts, `ErrorHandler`, `AppContainer` DI, all 10 ViewModels)
  - `ConduitNavigationTest` (9-route contract uniqueness & `MainActivity` clean launch)
  - `ConduitTelegramAuthTest` (phone/dynamic delivery/resend/2FA/GetMe sync, invalid/expired/FLOOD_WAIT/network errors, ZXing QR flow, multi-account isolation & targeted logout, session restore, expanded `LogRedactor`, E.164 normalization)

## Next Recommended Tasks
1. Smoke-test live Telegram login (Production or Test DC) on device or streaming emulator with your own API ID/Hash.
2. Implement `DownloadForegroundService` (`dataSync`) with Android 13+ notification controls and chunked TDLib `downloadFile` recovery.
3. Attach `WorkManager` scheduling and Telegram proxy routing (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) with automatic failover.
4. Review `sing-box` (`libbox.aar`) GNU GPLv3 compliance before starting embedded tunnel integration.

