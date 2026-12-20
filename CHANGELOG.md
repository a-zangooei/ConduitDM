# Changelog

All notable changes to **Conduit DM** are documented here.

## [Phase 9 — Release Candidate] — 2026-12-20

### Added
- **CI-Driven Release Versioning & Guard**: Updated `app/build.gradle.kts` so release builds strictly require CI-injected `-PversionCode` / `-PversionName` (or `VERSION_CODE` / `VERSION_NAME`), keeping zero hardcoded release versions in source control while preserving a neutral `0.0.0-dev` / `1` fallback for local debug previews.
- **R8 Shrinking & Strict JNI Keep Rules**: Enabled `isMinifyEnabled = true` and `isShrinkResources = true` in `release` with explicit keep rules for TDLib (`org.drinkless.tdlib.**`), `libbox` (`io.nekohasekai.libbox.**`), ZXing, Room, WorkManager workers, manifest components, and line-number metadata.
- **Full Release Artifact Matrix (`release.yml`)**: Configured `-PenableAbiSplits=true` for Universal + 4 per-ABI APKs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) followed by a separate `:app:bundleRelease -PenableAbiSplits=false` AAB build (avoiding AGP 9.1.1 R8 resource-shrinking conflict), signature verification (`apksigner` + `jarsigner`), native library verification (`libbox.so` + `libtdjni.so`), unified `SHA256SUMS.txt`, and `release-metadata.json`.
- **Performance, Stress & Release Audit Suite**: Added `ConduitReleaseReadinessTest` (5 tests: 1/2/4/8 chunk concurrency matrix, 50-task queue stress, failover flap stress, security/manifest/SSRF audit, cold DI timing) — **84 / 84 tests passing**.
- **Privacy, Licenses & Final Report**: Added `PRIVACY.md` and `RELEASE_REPORT.md` (all 13 sections, honestly marked **Release Candidate — Pending Physical-Device QA**), corrected `libtdjni.so` filename in `THIRD_PARTY_LICENSES.md`, and refreshed `.github/RELEASE_NOTES.md`, `DEVELOPMENT_STATUS.md`, `BUILD.md`, `SECURITY.md`, `TESTING.md`, `ROADMAP.md`, and `README.md`.

### Hardened & Fixed
- **SSRF & Header Hardening (`SubscriptionFetcher`)**: Blocked IPv6 ULA/link-local (`fc00::/7`, `fe80::/10`) and CGNAT (`100.64.0.0/10`) hosts and replaced hardcoded `ConduitDM/1.0` `User-Agent` with `BuildConfig.VERSION_NAME`.
- **Tunnel Error Redaction (`ConduitVpnService`)**: Scrubbed `libbox` exception text with `LogRedactor.redact(...)` before publishing `TunnelState.Error`.
- **Release Copy Hygiene**: Replaced stale `"P8"`, `"PHASE 8"`, `"PHASE 4"`, and `"Phase 2/4/5 Active"` labels with dynamic version and `"Operational"` status labels.
- **AGP 9.1.1 Split + Bundle Fix**: Prevented `buildReleasePreBundle` duplicate shrunk-resources failure by separating `assembleRelease` and `bundleRelease` invocations.

## [8.0.0-phase8] — 2026-12-20

### Added
- **Design System & Reusable Components**: Added curated accent presets (`Cyan-Teal` default, `Indigo`, `Emerald`, `Amber`) with live swatches and Material You dynamic color toggle alongside Light/Dark/System themes (`Color.kt`, `Theme.kt`), centralized `ConduitSpacing` tokens, reusable `LoadingStatePanel` and `InlineErrorBanner`, and TopAppBar `P8` pill.
- **Real-Time Dashboard (`DashboardScreen`)**: Displays live active, queued, completed, and failed counts, current & peak speed, deduplicated total & today transferred data, active account, active proxy, connection status, schedules, storage, vault health, quick actions, and engine readiness from real application state.
- **Structured Logging & Log Viewer (`ConduitLogger`, `LogFormatterAndFilter`, `LogsScreen`)**: Upgraded Room to **v9** (`MIGRATION_8_9`) adding 9 `LogCategory` values (`Application`, `Telegram`, `Authentication`, `Download Engine`, `Proxy Engine`, `Scheduler`, `Storage`, `Database`, `Android Services`), `component`, `event`, `errorCode`, `diagnosticContext`, and `index_logs_category`. Scrubs sensitive values across all structured fields and exports. Rebuilt `LogsScreen` with search, severity/category/date filters (incl. custom `DateRangePicker`), multi-select clipboard copy, SAF `.log`/`.json` export, and clear confirmation.
- **Statistics Charts & Speed Telemetry (`StatisticsAggregator`, `StatisticsScreen`)**: Added `peakSpeedBps`, `avgSpeedSumBps`, `avgSpeedSamples`, and `totalTransferDurationMillis` to `stats_daily` (sampled in `ConduitDownloadEngine` and preserved in `recordDailyStat(...)`). Rebuilt `StatisticsScreen` with deduplicated KPIs, interactive `Daily` / `Weekly` / `Monthly` Compose `Canvas` bar chart with accessibility semantics, smoothed proxy RTT bars, and proxy reliability/health history.
- **Event Notification System (`ConduitNotificationCoordinator`)**: Added 3 channels (`conduit_events_downloads`, `conduit_events_proxy`, `conduit_events_scheduler`) covering 7 events (`DOWNLOAD_COMPLETED`, `DOWNLOAD_FAILED`, `QUEUE_COMPLETED`, `PROXY_DISCONNECTED`, `PROXY_SWITCHED`, `SCHEDULED_DOWNLOAD_STARTED` enabled by default; `DOWNLOAD_STARTED` off by default) with `POST_NOTIFICATIONS` runtime flow, master + per-event toggles in `SettingsScreen`, `10s` per-key throttling, and `LogRedactor` scrubbing.
- **Tests & Docs**: Added `ConduitMonitoringAndUiTest` (6 tests) and `migration8To9AddsStructuredLogsAndSpeedStatsColumns` in `ConduitDatabaseTest` (**79 / 79 tests passing**); updated `DEVELOPMENT_STATUS.md`, `ARCHITECTURE.md`, `ROADMAP.md`, `TESTING.md`, `SECURITY.md`, `README.md`, and `CHANGELOG.md`.

### Fixed
- **Statistics Triple-Counting Bug**: Replaced raw summation across `downloads + downloadHistory + dailyStats` in `StatisticsScreen` (and `DashboardScreen`) with `StatisticsAggregator`, preventing completed transfer bytes from being triple-counted and completed/failed counts from being double-counted.
- **Daily Stats Speed Preservation**: Updated `ConduitDownloadEngine.recordDailyStat(...)` to preserve persisted `peakSpeedBps`, `avgSpeedSumBps`, `avgSpeedSamples`, and `totalTransferDurationMillis` when updating daily byte/outcome rollups.

## [7.0.0-phase7] — 2026-12-20

### Added
- **Download Scheduling Engine (`ScheduleCalculator`)**: Supports `ONE_TIME`, `DAILY`, `WEEKLY`, and `REPEATING` (>=15 min) schedules with start/end windows (incl. overnight), timezone ID tracking, missed-schedule detection (skipping and waiting for next run), and idempotent duplicate execution prevention (`windowKey`).
- **Condition Monitoring & Automation Engine (`DownloadAutomationCoordinator` + `BatteryStatusMonitor`)**: Monitors Android `ConnectivityManager`, `BatteryManager`, `PowerManager.isPowerSaveMode`, `StatFs`, and daily stats; enforces `WIFI_ONLY` / `UNMETERED_ONLY` / `ANY`, charging-only, Battery Saver pause/resume, min storage, daily transfer limit (pausing until local midnight reset), and per-schedule `autoPauseOutsideWindow`.
- **Rule-Based Automation**: Added `automation_rules` (`Trigger -> Conditions -> Action`) and `scheduler_execution_history` in Room **v8** (`MIGRATION_7_8`, preserving existing schedules and backfilling `networkMode`), driving real `ConduitDownloadEngine` policy hooks (`holdByPolicy`, `resumeByPolicy`, `pauseActiveByPolicy`).
- **Background Execution & Reboot/TZ Handling**: Added `ScheduledDownloadWorker` (`WorkManager` periodic 15-min + next-window one-time), non-exported `ScheduleSystemBroadcastReceiver` (`BOOT_COMPLETED`, `TIMEZONE_CHANGED`, `TIME_SET`, `MY_PACKAGE_REPLACED`), and normal install-time `RECEIVE_BOOT_COMPLETED` permission (zero exact alarm permissions).
- **UI & Settings**: Upgraded `SchedulerScreen` (`Schedules` / `Rules` / `History` tabs, `ScheduleEditorDialog`, `AutomationRuleEditorDialog`, live next-run/condition telemetry, honest WorkManager notice), `DashboardScreen` (`PHASE 7 · AUTOMATION`), `SettingsScreen` (**Download Policies & Automation** section), and TopAppBar `P7` pill.
- **Tests & Docs**: Added `ConduitSchedulerAutomationTest` (8 tests) and `migration7To8_extendsSchedulesAndCreatesAutomationTables` in `ConduitDatabaseTest` (**72 / 72 tests passing**); updated `DEVELOPMENT_STATUS.md`, `ARCHITECTURE.md`, `ROADMAP.md`, `TESTING.md`, `SECURITY.md`, `README.md`, and `CHANGELOG.md`.

## [6.0.1] — 2026-12-20

### Fixed & Hardened (CI / Release Engineering)
- **Offline Gradle-Cached Robolectric SDK Resolution**: Added `robolectric-android-all` (`org.robolectric:android-all-instrumented:16-robolectric-13921718-i7`) in `gradle/libs.versions.toml` and `prepareRobolectricDependencies` (`Sync` task + Configuration-Cache-safe `RobolectricOfflineArgsProvider` setting `-Drobolectric.offline=true` and `-Drobolectric.dependency.dir=...`) in `app/build.gradle.kts`. Eliminates runtime `MavenArtifactFetcher` `HttpURLConnection` `IOException` failures in GitHub Actions `ci.yml` and `release.yml`, while persisting the SDK JAR inside `actions/setup-java@v6` (`cache: gradle`).
- **Release Workflow Signing & Notes Consistency**: Hardened mixed-case `"Upload"` alias handling across PKCS12 and JKS keystores in `.github/workflows/release.yml`, and updated `.github/RELEASE_NOTES.md` to highlight Phase 6 Intelligent Proxy Management & Automatic Failover.
- **Documentation Sync**: Aligned `TESTING.md`, `BUILD.md`, `THIRD_PARTY_LICENSES.md`, `DEVELOPMENT_STATUS.md`, and `CHANGELOG.md` around Room v7, 63/63 verified tests, offline Robolectric caching, and unified GitHub Secrets.

## [6.0.0-phase6] — 2026-12-19

### Added
- **Two-Stage Proxy & Telegram Health Monitoring**: Extended `TcpProxyProbe` and `CompositeProxyEngine.probeDetailed()` to classify Stage 1 DNS/socket/timeout failures (`DNS_FAILURE`, `TIMEOUT`, `PROXY_UNREACHABLE`) separately from Stage 2 actual Telegram connectivity (`TELEGRAM_VERIFIED` vs `REACHABLE` / `TELEGRAM_UNREACHABLE`).
- **Multi-Strategy Proxy Selection (`ProxySelectorEngine`)**: Implemented `AUTO_BEST` (default), `LOWEST_LATENCY`, `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, and `PREFERRED_GROUP` with Bayesian reliability smoothing, EMA latency averaging, latency sample confidence factors, and configurable cross-fallback scopes (`PREFER_TELEGRAM_ALLOW_FALLBACK`, `TELEGRAM_ONLY`, `UNIFIED_POOL`).
- **7-Step Automatic Failover & Download Recovery (`IntelligentProxyCoordinator` + `ConduitDownloadEngine`)**: Integrated `DownloadFailoverGate` hold/resume coordination so active transfers pause cleanly with `FAILOVER_HOLD_PREFIX` preserving all completed chunks in Room + `.part`, switch and verify Telegram connectivity on replacement proxies (or consented `libbox` tunnels as fallback), and auto-resume incomplete chunks with zero duplicate writes.
- **Rotation Policies & Anti-Flap Guard (`RotationPolicyEvaluator`)**: Configurable rotation on failure, repeated timeouts (`2` default), optional time interval and transferred-data caps (disabled by default), manual rotation, and cooldown protection (`20s` default).
- **Room Database v7 (`MIGRATION_6_7`)**: Added 10 proxy telemetry columns to `proxies` plus the indexed `proxy_health_events` audit table (`ON DELETE CASCADE`).
- **UI & Telemetry**: Added `IntelligentFailoverBanner`, manual Rotate action, strategy selector, and `ProxyHealthHistoryDialog` on `ProxiesScreen`; failover summary tile on `DashboardScreen`; smoothed RTT, success/data/uptime stats, and failure history on `StatisticsScreen`; and the **Intelligent Proxy & Failover** section in `SettingsScreen`.
- **Tests & Docs**: Added `ConduitProxyFailoverTest` (6 end-to-end failover & recovery simulation tests) and `migration6To7_addsProxyStatsColumnsAndHealthEventsTable` in `ConduitDatabaseTest` (**63 / 63 tests passing**), and updated `DEVELOPMENT_STATUS.md`, `ARCHITECTURE.md`, `ROADMAP.md`, `TESTING.md`, `SECURITY.md`, `README.md`, and `CHANGELOG.md`.

## [5.0.0-phase5] — 2026-12-19

### Added
- **TDLib Telegram Proxy Adapters**: Implemented real `AddProxy`, `EditProxy`, `EnableProxy`, `DisableProxy`, `RemoveProxy`, `TestProxy`, and `PingProxy` adapters in `TdlibRealTransport` & `TdlibEngineManager` supporting `MTProto`, `SOCKS5`, `HTTP`, and `HTTPS` proxies with live Telegram verification (`TELEGRAM_VERIFIED`).
- **Embedded `libbox` Native Tunnel Engine**: Integrated `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core, **GNU GPLv3**, 4 ABIs, 16 KB aligned, 0 transitive deps) via `SingBoxTunnelEngine` and `SingBoxConfigBuilder` supporting `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard`.
- **Per-App `VpnService` Integration**: Added non-exported `ConduitVpnService` (`BIND_VPN_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`) routing **only Conduit DM traffic** by default via `addAllowedApplication`, with `VpnService.protect(fd)` loop prevention, persistent Stop-capable notification, dual-stack IPv4+IPv6, configurable DNS/MTU, and restart state reconciliation (`TunnelRuntimeBus`).
- **Configuration Import, Export & Encryption**: Added `ProxyConfigCodec` (all 11 protocols, `sing-box` JSON files, WireGuard `.conf` INI, Base64 lists, redacted vs full credential export, strict validation rejecting script markers), `QrCodeDecoder` (zero-permission Photo Picker QR image decoding), and hardened HTTPS-only `SubscriptionFetcher` (blocking private/loopback targets & bounded redirects) with Keystore-encrypted payload persistence in Room **v6** (`MIGRATION_5_6`).
- **Proxy Management UI & Settings**: Added full CRUD (`AddEditProxyDialog`), 4-tab import (`ImportProxyDialog`), `ExportProxyDialog`, `TunnelNetworkDialog`, grouping, search, duplicate, manual enable/disable/connect controls (`ProxiesScreen`), `DashboardScreen` tunnel telemetry, TopAppBar `P5` badge, and GPLv3 / manual-only disclosures in `SettingsScreen`. Intentionally excluded automatic proxy rotation.
- **Tests & Docs**: Added `ConduitProxyTunnelTest` (10 tests) and `migration5To6_addsPhase5ProxyColumnsAndIndex` in `ConduitDatabaseTest` (**56 / 56 tests passing**), and updated `SECURITY.md`, `BUILD.md`, `THIRD_PARTY_LICENSES.md`, `DEVELOPMENT_STATUS.md`, `ARCHITECTURE.md`, `TESTING.md`, `ROADMAP.md`, and `README.md`.

## [4.0.0-phase4] — 2026-12-19

### Added
- **Persistent Download Queue & Controls**: Added global Pause/Resume Queue (persisted across restarts), Retry All Failed, Clear Done, Queue Order default sort, and persistent `UP` / `DOWN` / `TOP` reordering in `ConduitDownloadEngine` and `DownloadsScreen`.
- **Fair Age-Based Scheduling**: Added `FairQueueScheduler` with configurable aging steps (`0–60` min) boosting effective priority of waiting lower-priority tasks (capped at `+4`) to prevent starvation, surfaced with `BOOSTED` / `AGE-BOOSTED` indicators.
- **Global & Per-Task Controls**: Added `globalMaxChunkRequests` (`2–32`) in-flight TDLib read limiter across concurrent files, explicit Unlimited Speed toggle, live per-task speed cap & chunk limit sliders in `DownloadDetailsSheet`, and dual current/average speed telemetry with ETA fallback.
- **Categories & Optional SAF Copies**: Added `DownloadCategoryResolver` (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`) storing finalized and `.part` files inside app-scoped category subfolders, plus optional persistable `OpenDocumentTree` SAF copy hooks per category after finalization.
- **Reliable Duplicate Detection**: Added `DuplicateDetector` checking `uniqueFileId`, optional local SHA-256 checksum, and conservative `totalBytes + mimeType` metadata (never matching identical filenames alone), defaulting to `DuplicatePolicy.WARN` with Skip / Download Anyway prompt.
- **File Manager & `FileProvider` Integration**: Registered non-exported `androidx.core.content.FileProvider` (`res/xml/file_paths.xml`) and `FileActionsHelper` for external Open (`ACTION_VIEW`) & Share (`ACTION_SEND`) without broad storage permissions; added search, sort, category/partial filters, file details sheet (with local SHA-256), and safe orphaned `.part` cleanup protecting resumable tasks.
- **Room Database v5 (`MIGRATION_4_5`)**: Added `averageBytesPerSecond`, `queueOrder`, `category`, `queuedAtMillis`, `startedAtMillis`, and `exportedSafUri` to `downloads`, backfilling `queueOrder = id` and `queuedAtMillis = createdAtMillis`.
- **Tests**: Added `ConduitDownloadManagementTest` (9 tests) and `migration4To5_addsPhase4ManagementColumnsAndBackfillsOrder` in `ConduitDatabaseTest` (**45 / 45 tests passing**).

## [3.0.0-phase3] — 2026-12-19

### Added
- Standalone, UI-independent **`ConduitDownloadEngine`** coordinating priority dispatch, global file concurrency (`Semaphore`), per-file dynamic chunk concurrency (`DynamicConcurrencyController`), token-bucket speed throttling (`TokenBucketRateLimiter`), `StatFs` storage headroom guards, retry backoff (`FIXED` / `LINEAR` / `EXPONENTIAL`), and throttled `350 ms` Room/`StateFlow` progress flushes.
- **`ChunkPlanner`** enforcing MTProto 4 KiB alignment, adaptive chunk sizing (`256 KiB` / `512 KiB` / `1 MiB`+, capped at `<= 1024` SQLite rows for multi-GB files), gap/overlap verification, safe filename sanitization, and collision avoidance.
- Real TDLib `1.8.72` **`TelegramFileGateway`** implementation in `TdlibRealTransport` & `TdlibEngineManager` (`GetMessageLinkInfo`, `CreatePrivateChat` + `GetChatHistory` for Saved Messages, `GetRemoteFile`, synchronous `DownloadFile`, `ReadFilePart(fileId, offset, count: Long) -> TdApi.Data`, `CancelDownloadFile`, `DeleteFile`).
- Positional `FileChannel` writes into temporary `.part` files and **`FileFinalizer`** performing zero-gap verification, exact byte-size validation, streaming `128 KiB` **local SHA-256** (explicitly labeled as local, since Telegram does not provide a source hash), and atomic `.part` → final rename.
- **`DownloadForegroundService`** (`foregroundServiceType="dataSync"`) with live aggregate progress/speed notification and `Pause All` action, plus **`DownloadRecoveryWorker`** (`androidx.work:work-runtime-ktx:2.10.0`) with network/storage constraints.
- **`DownloadsExporter`** supporting zero-permission `MediaStore.Downloads` (`Downloads/ConduitDM/`, `IS_PENDING`) export on API 29+ with Storage Access Framework (`CreateDocument`) fallback on API 26–28.
- Room database upgraded to **v4** with non-destructive `MIGRATION_3_4` adding 8 TDLib/transfer columns to `downloads` and 3 retry/error/timestamp columns to `download_chunks`.
- Two-tab **`AddTelegramDownloadDialog`** (`t.me` Link resolver | Saved Messages picker + optional manual metadata note), upgraded `DownloadsScreen` (live speed/ETA, Pause/Resume All, `ChunkProgressStrip` with expandable local SHA-256 & chunk stats, Export button), `FileManagerScreen` (`PARTIAL` badge + Export button), `DashboardScreen` (`PHASE 3 · DOWNLOADS` + live speed), and TopAppBar `P3` pill.
- Comprehensive offline test suite `ConduitDownloadEngineTest` (10 tests incl. 8 MiB throughput benchmark) and `MIGRATION_3_4` test in `ConduitDatabaseTest` (**35 / 35 tests passing**).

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
- Room database v1–v2 (`MIGRATION_1_2` adding `download_history`), Android Keystore `AES/GCM/NoPadding` `CredentialVault`, `LogRedactor`, `StorageMonitor`, `NetworkMonitor`, `TcpProxyProbe`, adaptive 9-screen Material 3 UI shell, and Phase 1 docs + unit/Robolectric tests.
