# Development Status — Conduit DM

**Active Phase:** Phase 3 — High-Performance Telegram Download Engine (**Completed**)  
**Next Phase:** Phase 4 — Embedded Tunnel Engine (`sing-box`, **Not Started**)  
**Last Updated:** 2026-12-19

## Completed Features (Phase 1 – Phase 3)
- **Foundation (Phase 1):** Unique `applicationId` (`com.aistudio.conduitdm.kxvptr`), custom adaptive launcher icon, offline Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), modular package boundaries, `StorageMonitor`, `NetworkMonitor`, `TcpProxyProbe`, `CredentialVault` (Android Keystore AES-256-GCM), `ErrorHandler`/`AppError`, and adaptive 9-screen Material 3 UI shell.
- **TDLib Engine & Auth (Phase 2):** `minSdk 26`, prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost 1.0) & `com.google.zxing:core:3.5.4`, Keystore-wrapped 32-byte per-account DB keys, `noBackupFilesDir/tdlib/` isolation, `SetLogVerbosityLevel(0)`, `TelegramAuthDialog` (country picker, dynamic delivery channel, resend, expired/invalid/`FLOOD_WAIT`, 2FA, ZXing QR, Test DC toggle), 7 observable connection states, Room **v3** (`MIGRATION_2_3`).
- **Chunked Download Engine (Phase 3):**
  - `ConduitDownloadEngine` + `ChunkPlanner` (4 KiB aligned, `<= 1024` row cap) + `TokenBucketRateLimiter` + `DynamicConcurrencyController` + `FileFinalizer` (contiguous zero-gap check, exact size verification, `128 KiB` streaming **local SHA-256**, atomic `.part` → final move).
  - Real TDLib `1.8.72` `TelegramFileGateway` (`GetMessageLinkInfo`, Saved Messages `GetChatHistory`, `GetRemoteFile`, `DownloadFile`, `ReadFilePart(fileId, offset, count: Long) -> TdApi.Data`, `CancelDownloadFile`, `DeleteFile`).
  - `DownloadForegroundService` (`foregroundServiceType="dataSync"`) with live progress/speed notification & `Pause All` action, plus constrained `DownloadRecoveryWorker` (`WorkManager 2.10.0`).
  - `DownloadsExporter` (`MediaStore.Downloads` API 29+ `IS_PENDING` / SAF `CreateDocument` API 26–28) — zero broad storage permissions added.
  - Room **v4** (`MIGRATION_3_4` adding 8 `downloads` columns and 3 `download_chunks` columns).
  - UI wired: `AddTelegramDownloadDialog` (`t.me` Link | Saved Messages + manual note), `DownloadsScreen` (live speed/ETA, Pause/Resume All, `ChunkProgressStrip`, expandable local SHA-256 details, export), `FileManagerScreen` (`PARTIAL` badge + export), `DashboardScreen` (`PHASE 3 · DOWNLOADS` + live speed), TopAppBar `P3`.

## Incomplete / Deferred Features (By Design)
- **Phase 4 — Embedded VPN Tunnel Engine (`sing-box` `libbox.aar`, GNU GPLv3):** Not started. VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard remain labeled pending until GPLv3 review and `VpnService` integration.
- **Active TDLib Proxy Routing & Failover:** TCP probing works; applying selected `MTProto`/`SOCKS5`/`HTTP`/`HTTPS` proxies directly inside TDLib sessions is queued alongside Phase 4.

## Known Technical Limitations & Honest Disclosures
- **Local vs. Source Checksum:** Telegram does not supply a trustworthy source SHA-256 checksum; Conduit DM computes and displays a **local SHA-256** explicitly labeled `"Size & range verified · Local SHA-256 (no source hash provided by Telegram)"`.
- **Offline Tests vs. Live Telegram Transfers:** Automated tests and the 8 MiB benchmark (`111 ms`, `72.1 MB/s`, bounded `128 KiB` buffers) run offline against a disk-backed fake `TelegramFileGateway`. Real-world throughput, `t.me` link resolution, and Saved Messages browsing require an authorized Telegram account on a device or streaming emulator using your own API ID and API Hash from `my.telegram.org`.
- **Restart Behavior:** `reconcileAfterRestart()` intentionally marks interrupted `ACTIVE` tasks as `PAUSED` so cold boots never silently consume metered data without user or constrained-worker action.

## Known Bugs
- None identified in Phase 3 compilation or unit test suites.

## Current Build Status
- **PASSING** — Debug APK compiled cleanly via `compile_applet` (Kotlin 2.4.21, AGP 9.1.1, KSP 2.3.14, Room 2.7.0 v4, WorkManager 2.10.0, `minSdk 26`, TDLib `0.1.6`, ZXing `3.5.4`).

## Test Results
- **PASSING** — `./gradlew :app:testDebugUnitTest` (`BUILD SUCCESSFUL in 22s`, **35 / 35 tests passing**, `0` failures, `0` skipped):
  - `ConduitCoreUnitTest` (6/6)
  - `ConduitDatabaseTest` (6/6 — includes `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`)
  - `ConduitDownloadEngineTest` (10/10 — includes 8 MiB offline benchmark: `elapsed=111ms throughput=72.1MB/s heapDelta=-29112KiB`)
  - `ConduitNavigationTest` (2/2)
  - `ConduitRepositoryAndDiTest` (3/3)
  - `ConduitTelegramAuthTest` (6/6)
  - `ExampleRobolectricTest` (1/1) & `ExampleUnitTest` (1/1)

## Next Recommended Tasks (Only After User Approval)
1. Smoke-test live `t.me` link resolution, Saved Messages picking, pause/resume, and `Downloads/ConduitDM/` export on device with a real Telegram account.
2. Decide on **GNU GPLv3** compliance for `sing-box` (`libbox.aar`) before starting Phase 4.
