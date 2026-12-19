# Changelog

All notable changes to **Conduit DM** are documented here.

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
