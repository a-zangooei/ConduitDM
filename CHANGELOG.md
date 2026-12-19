# Changelog

All notable changes to **Conduit DM** are documented here.

## [2.0.0-phase2] — 2026-12-19

### Added
- Prebuilt Maven Central **TDLib `1.8.72`** (`io.github.tdlib-android:core:0.1.6`, 4 ABIs, 16 KB page-aligned) with `minSdk` bumped from `24` to `26` and ProGuard keep rules.
- Pure-JVM **ZXing** (`com.google.zxing:core:3.5.4`) QR code matrix encoder rendering scannable login codes on a white quiet zone in Compose.
- `TdlibEngineManager`, `TdlibRealTransport` (direct `org.drinkless.tdlib.Client` + `TdApi`), `SessionKeyManager` (random 32-byte key wrapped by Android Keystore AES-256-GCM), and `TelegramSessionReducer`.
- Real multi-account isolation under `noBackupFilesDir/tdlib/<sessionDirName>/{db, files}` with targeted logout wiping only the signed-out account's session.
- Full `TelegramAuthDialog` supporting country code catalog search, E.164 normalization, dynamic `CodeDeliveryChannel` messaging (never assuming SMS), resend timer, expired/invalid code handling, `FLOOD_WAIT` rate-limit cooldown, 2FA password step with hint, QR refresh/copy/cancel, and per-account Production/Test DC toggle.
- Exact 7 observable `TelegramConnectionState` values exposed via `StateFlow` across Accounts and Dashboard screens.
- Room database upgraded to **v3** with non-destructive `MIGRATION_2_3` adding `dbKeyEncrypted`, `useTestDc`, `telegramUserId`, `displayName`, `username`, `lastConnectionState`, and `lastConnectedAtMillis` to `accounts`.
- Expanded `LogRedactor` rules (`login_code=`, `code=`, `encryption_key=`, `db_key=`, `tg://login?token=...`) and TDLib `SetLogVerbosityLevel(0)` suppression.
- Deterministic Robolectric tests in `ConduitTelegramAuthTest` and `MIGRATION_2_3` verification in `ConduitDatabaseTest`.

## [1.0.0-phase1] — 2026-12-19

### Added
- Initial Conduit DM project identity (`applicationId = com.aistudio.conduitdm.kxvptr`), custom adaptive launcher icon, and locally bundled `Space Grotesk`, `Inter`, and `JetBrains Mono` fonts.
- Modular architecture boundaries across Presentation, Domain, Data, Engine Contracts, Security, Storage, Monitoring, and Logging.
- Room database v1 with 9 entities (`api_profiles`, `accounts`, `downloads`, `download_chunks`, `proxies`, `schedules`, `logs`, `stats_daily`, `app_settings`), reactive `Flow` DAOs, and repositories.
- Android Keystore `AES/GCM/NoPadding` `CredentialVault` and centralized `LogRedactor`.
- Real `StorageMonitor` (`StatFs` + path-confined file operations), `NetworkMonitor` (`ConnectivityManager`), and `TcpProxyProbe` (real TCP socket RTT probing on `Dispatchers.IO`).
- Complete adaptive Material 3 UI shell for all 9 sections (Dashboard, Downloads, Telegram Accounts, Proxies, Scheduler, File Manager, Statistics, Logs, Settings) with Dark/Light/System themes.
- JVM unit tests covering `LogRedactor`, `ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`, and `Formatters`.
- Complete Phase 1 project documentation suite (9 markdown files).

### Updated (Phase 1 Infrastructure Completion)
- Upgraded Room database to **v2** with explicit `MIGRATION_1_2` adding `download_history` entity and DAO (wired into Statistics screen).
- Added explicit domain contracts (`*RepositoryContract`, `StorageProvider`, `SecretCipher`, `AppConfig`) and centralized typed `ErrorHandler`/`AppError`.
- Added lifecycle cleanup (`NetworkMonitor.close()`, `AppContainer.release()`).
- Added Robolectric test suites verifying Room database schema & migration, all 8 repositories, `ErrorHandler`, `AppContainer` DI, all 10 ViewModels, navigation routes, and `MainActivity` launch.
