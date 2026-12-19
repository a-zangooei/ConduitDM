# Development Status — Conduit DM

**Active Phase:** Phase 4 — Advanced Download Management (**Completed**)  
**Next Phase:** Phase 5 — Embedded Tunnel Engine (`sing-box`, **Not Started**)  
**Last Updated:** 2026-12-19

## Completed Features (Phase 1 – Phase 4)
- **Foundation (Phase 1):** Unique `applicationId` (`com.aistudio.conduitdm.kxvptr`), custom adaptive launcher icon, offline Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), modular package boundaries, `StorageMonitor`, `NetworkMonitor`, `TcpProxyProbe`, `CredentialVault` (Android Keystore AES-256-GCM), `ErrorHandler`/`AppError`, and adaptive 9-screen Material 3 UI shell.
- **TDLib Engine & Auth (Phase 2):** `minSdk 26`, prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost 1.0) & `com.google.zxing:core:3.5.4`, Keystore-wrapped 32-byte per-account DB keys, `noBackupFilesDir/tdlib/` isolation, `SetLogVerbosityLevel(0)`, `TelegramAuthDialog` (country picker, dynamic delivery channel, resend, expired/invalid/`FLOOD_WAIT`, 2FA, ZXing QR, Test DC toggle), 7 observable connection states, Room **v3** (`MIGRATION_2_3`).
- **Chunked Download Engine (Phase 3):** `ConduitDownloadEngine`, `ChunkPlanner` (4 KiB aligned, `<= 1024` row cap), `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer` (contiguous zero-gap check, exact size verification, `128 KiB` streaming **local SHA-256**, atomic `.part` → final move), TDLib `1.8.72` `TelegramFileGateway`, `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker` (`WorkManager`), `DownloadsExporter` (`MediaStore.Downloads` / SAF), Room **v4** (`MIGRATION_3_4`).
- **Advanced Download Management (Phase 4):**
  - Extended `ConduitDownloadEngine` without rewriting it: persistent queue pause/resume (`queuePaused`), `retryAllFailed()`, `moveTask(UP|DOWN|TOP)`, live per-task speed cap & chunk limit updates, global in-flight chunk request gate (`2–32`), and dual current/average speed telemetry.
  - `FairQueueScheduler` with configurable age-based priority boost (`0–60` min) preventing starvation of lower-priority tasks, surfaced via `BOOSTED` / `AGE-BOOSTED` indicators.
  - `DownloadCategoryResolver` (6 categories: `Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`) organizing downloads into app-scoped category subfolders, with optional post-finalize SAF copy hooks via persistable `OpenDocumentTree` URIs.
  - `DuplicateDetector` (`uniqueFileId` → optional local SHA-256 → conservative `totalBytes + mimeType`; never filename alone) with default `WARN` policy and Skip / Download Anyway dialog.
  - Non-exported `FileProvider` (`res/xml/file_paths.xml`) and `FileActionsHelper` powering external Open/Share in File Manager without broad storage permissions, plus search/sort/category/partial filters, details sheet, and safe orphaned `.part` cleanup.
  - Room **v5** (`MIGRATION_4_5` adding `averageBytesPerSecond`, `queueOrder`, `category`, `queuedAtMillis`, `startedAtMillis`, `exportedSafUri` with backfill).
  - UI updated: `DownloadsScreen`, `DownloadDetailsSheet`, `FileManagerScreen`, `SettingsScreen`, `DashboardScreen` (`PHASE 4 · MANAGER`), TopAppBar `P4`.

## Incomplete / Deferred Features (By Design)
- **Phase 5 — Embedded VPN Tunnel Engine (`sing-box` `libbox.aar`, GNU GPLv3):** Not started. VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard remain labeled pending until GPLv3 review and `VpnService` integration.
- **Active TDLib Proxy Routing & Failover:** TCP probing works; applying selected `MTProto`/`SOCKS5`/`HTTP`/`HTTPS` proxies directly inside TDLib sessions is queued alongside Phase 5.

## Known Technical Limitations & Honest Disclosures
- **Local vs. Source Checksum:** Telegram does not supply a trustworthy source SHA-256 checksum; Conduit DM computes and displays a **local SHA-256** explicitly labeled `"Size & range verified · Local SHA-256 (no source hash provided by Telegram)"`.
- **Offline Tests vs. Live Telegram Transfers:** Automated tests run offline against deterministic fake `TelegramFileGateway` implementations. Real-world throughput, `t.me` link resolution, Saved Messages picking, and custom SAF folder copies require manual testing on a device or streaming emulator using your own API ID and API Hash from `my.telegram.org`.
- **Duplicate Metadata Fallback:** Size + MIME matches are explicitly labeled as *not content-verified*. Identical filenames alone are never treated as proof of duplication.
- **Restart Behavior:** `reconcileAfterRestart()` intentionally marks interrupted `ACTIVE` tasks as `PAUSED` and restores `queuePaused` from Room.

## Known Bugs
- None identified in Phase 4 compilation or unit test suites.

## Current Build Status
- **PASSING** — Debug APK compiled cleanly via `compile_applet` (Kotlin 2.4.21, AGP 9.1.1, KSP 2.3.14, Room 2.7.0 v5, WorkManager 2.10.0, `minSdk 26`, TDLib `0.1.6`, ZXing `3.5.4`).

## Test Results
- **PASSING** — `./gradlew :app:testDebugUnitTest --console=plain` (`BUILD SUCCESSFUL in 24s`, **45 / 45 tests passing**, `0` failures, `0` skipped):
  - `ConduitCoreUnitTest` (6/6)
  - `ConduitDatabaseTest` (7/7 — includes `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, `MIGRATION_4_5`)
  - `ConduitDownloadEngineTest` (10/10 — includes 8 MiB offline benchmark)
  - `ConduitDownloadManagementTest` (9/9 — categories, duplicate detector, fair aging scheduler, queue pause/resume/reorder, global chunk cap, retry all failed + SAF hook, orphan `.part` cleanup, settings round-trip, manifest `FileProvider`/zero-permission check)
  - `ConduitNavigationTest` (2/2)
  - `ConduitRepositoryAndDiTest` (3/3)
  - `ConduitTelegramAuthTest` (6/6)
  - `ExampleRobolectricTest` (1/1) & `ExampleUnitTest` (1/1)

## Next Recommended Tasks (Only After User Approval)
1. Smoke-test live queue reordering, duplicate prompts, `FileProvider` Open/Share, and custom SAF category copies on device with a real Telegram account.
2. Decide on **GNU GPLv3** compliance for `sing-box` (`libbox.aar`) before starting Phase 5.
