# Development Status — Conduit DM

**Active Phase:** Phase 9 — Final Integration, Performance, Security and Release (**Completed**)  
**Release Status:** **RELEASE CANDIDATE — Pending Physical-Device QA**  
**Last Updated:** 2026-12-20

## Completed Features (Phase 1 – Phase 9)
- **Foundation (Phase 1):** Unique `applicationId` (`com.aistudio.conduitdm.kxvptr`), custom adaptive launcher icon, offline Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), modular package boundaries, `StorageMonitor`, `NetworkMonitor`, `TcpProxyProbe`, `CredentialVault` (Android Keystore AES-256-GCM), `ErrorHandler`/`AppError`, and adaptive 9-screen Material 3 UI shell.
- **TDLib Engine & Auth (Phase 2):** `minSdk 26`, prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost 1.0) & `com.google.zxing:core:3.5.4`, Keystore-wrapped 32-byte per-account DB keys, `noBackupFilesDir/tdlib/` isolation, `SetLogVerbosityLevel(0)`, `TelegramAuthDialog` (country picker, dynamic delivery channel, resend, expired/invalid/`FLOOD_WAIT`, 2FA, ZXing QR, Test DC toggle), 7 observable connection states, Room **v3** (`MIGRATION_2_3`).
- **Chunked Download Engine (Phase 3):** `ConduitDownloadEngine`, `ChunkPlanner` (4 KiB aligned, `<= 1024` row cap), `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer` (contiguous zero-gap check, exact size verification, `128 KiB` streaming **local SHA-256**, atomic `.part` → final move), TDLib `1.8.72` `TelegramFileGateway`, `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker` (`WorkManager`), `DownloadsExporter` (`MediaStore.Downloads` / SAF), Room **v4** (`MIGRATION_3_4`).
- **Advanced Download Management (Phase 4):** Persistent queue pause/resume/reorder (`UP`/`DOWN`/`TOP`), `FairQueueScheduler` (age-boosted priority), `globalMaxChunkRequests` (`2–32`), live per-task speed/chunk controls, dual current/average speed telemetry, 6 app-scoped category subfolders + optional SAF `OpenDocumentTree` copy hooks, conservative `DuplicateDetector` (never filename alone), non-exported `FileProvider` Open/Share, orphaned `.part` cleanup, Room **v5** (`MIGRATION_4_5`).
- **Embedded Proxy & Tunnel Engine (Phase 5):** TDLib proxy adapters (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`), bundled `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core, **GNU GPLv3**, 16 KB aligned on 64-bit ABIs) supporting `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard`, per-app non-exported `ConduitVpnService` (`addAllowedApplication` + `protect(fd)` + dual-stack IPv4/IPv6 + configurable DNS/MTU), `ProxyConfigCodec`, `QrCodeDecoder` (Photo Picker + ZXing), hardened HTTPS-only `SubscriptionFetcher`, and Room **v6** (`MIGRATION_5_6`).
- **Intelligent Proxy Management & Automatic Failover (Phase 6):**
  - Two-stage health monitoring (`DNS_FAILURE`/`TIMEOUT`/`PROXY_UNREACHABLE` vs `TELEGRAM_VERIFIED`/`TELEGRAM_UNREACHABLE`), `ProxySelectorEngine` (`AUTO_BEST`, `LOWEST_LATENCY`, `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, `PREFERRED_GROUP`), cross-fallback scopes, 7-step `IntelligentProxyCoordinator` + `DownloadFailoverGate` recovery preserving completed chunks, `RotationPolicyEvaluator` anti-flap cooldowns, and Room **v7** (`MIGRATION_6_7`).
- **Download Scheduling & Automation (Phase 7):**
  - `ScheduleCalculator` (`ONE_TIME`, `DAILY`, `WEEKLY`, `REPEATING`), timezone/reboot reconciliation, `NetworkMonitor`/`BatteryStatusMonitor`/`StorageMonitor` conditions, `DownloadAutomationCoordinator` (`automation_rules`, `scheduler_execution_history`, Room **v8** `MIGRATION_7_8`), `ScheduledDownloadWorker` (`WorkManager`), and non-exported `ScheduleSystemBroadcastReceiver` (zero exact alarm permissions).
- **Final UI/UX, Logging & Monitoring (Phase 8):**
  - Curated accent presets (`Cyan-Teal`, `Indigo`, `Emerald`, `Amber`) + dynamic color toggle alongside Light/Dark/System themes, `ConduitSpacing` tokens, `LoadingStatePanel`/`InlineErrorBanner`, real-time `DashboardScreen`, 9-category structured logging (`MIGRATION_8_9`, Room **v9**) with redacted `.log`/`.json` SAF export & multi-select copy (`LogsScreen`), deduplicated `StatisticsAggregator` + `Daily`/`Weekly`/`Monthly` Canvas bar charts + avg/peak speed persistence (`StatisticsScreen`), and 3-channel / 7-event throttled/redacted notifications (`ConduitNotificationCoordinator`).
- **Final Integration, Performance, Security & Release (Phase 9):**
  - **Dynamic CI-Driven Versioning:** `app/build.gradle.kts` strictly requires `-PversionCode` and `-PversionName` (or `VERSION_CODE` / `VERSION_NAME`) on release tasks with zero hardcoded release version strings. Non-release local debug previews keep a neutral `0.0.0-dev` / `1` fallback.
  - **R8 Shrinking & Release Packaging:** Enabled `isMinifyEnabled = true` and `isShrinkResources = true` in `release` with strict keep rules (`org.drinkless.tdlib.**`, `io.nekohasekai.libbox.**`, `com.google.zxing.**`, Room, WorkManager, manifest components, line numbers). Separated `assembleRelease -PenableAbiSplits=true` (Universal + 4 per-ABI APKs) and `bundleRelease -PenableAbiSplits=false` (AAB) to avoid AGP 9.1.1 R8 resource-shrinking conflict (`issuetracker.google.com/402800800`).
  - **Security & Label Hardening:** Added IPv6 ULA/link-local & CGNAT blocking and dynamic `BuildConfig.VERSION_NAME` `User-Agent` to `SubscriptionFetcher`; added `LogRedactor.redact(...)` scrubbing to `ConduitVpnService` errors; replaced stale `"P8"`, `"PHASE 8"`, `"PHASE 4"`, and `"Phase 2/4/5 Active"` labels with dynamic version/operational labels; audited release merged manifest and verified `libbox.so`/`libtdjni.so` packaging and 64-bit `0x4000` ELF alignment.
  - **Performance, Stress & Docs:** Added `ConduitReleaseReadinessTest` (5 tests: 1/2/4/8 chunk concurrency matrix, 50-task queue stress, failover flap stress, security/manifest audit, cold DI timing). Added `PRIVACY.md` and `RELEASE_REPORT.md`, refreshed `THIRD_PARTY_LICENSES.md`, `.github/RELEASE_NOTES.md`, and `.github/workflows/release.yml`.

## Known Technical Limitations & Honest Disclosures
- **Best-Effort Scheduling (No Exact Alarms):** Conduit DM intentionally omits `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM` and executes schedules via `WorkManager`. Missed runs skip to the next scheduled occurrence.
- **No Mid-Socket Connection Migration:** Active TCP/UDP/MTProto sockets cannot transparently migrate across proxies mid-stream; failover pauses cleanly preserving completed chunks, verifies Telegram reachability on the replacement route, and resumes incomplete chunks.
- **GNU GPLv3 & Binary Size Impact:** Bundling `net.clever-vpn:libbox-android:2.1.6` subjects distributed binaries to **GNU GPLv3** source-disclosure obligations. Uncompressed native payloads total `70.20 MiB` (`arm64-v8a`), `63.44 MiB` (`armeabi-v7a`), `77.17 MiB` (`x86_64`), and `70.23 MiB` (`x86`). Use per-ABI APKs or the AAB bundle for optimal download size.
- **Offline Tests vs. Live Device Verification:** Automated tests and release compiler/R8/manifest/ELF audits run offline. Live TDLib handshakes, R8-shrunk JNI runtime smoke tests, `libbox` TUN packet forwarding, VPN consent dialogs, OEM Doze wakeups, `POST_NOTIFICATIONS` prompts, notification shade channels, SAF export pickers, and physical CPU/battery/thermal profiling require verification on real Android hardware.
- **Local vs. Source Checksum:** Displayed SHA-256 hashes are explicitly labeled as local SHA-256 because Telegram does not provide a source checksum.
- **Room `exportSchema = false`:** Schema JSON snapshots are not yet exported for `MigrationTestHelper` diffs (all 8 migrations `MIGRATION_1_2`–`MIGRATION_8_9` are verified directly via Robolectric SQLite tests).

## Known Bugs
- None open across compilation, R8 minification, `lintVitalRelease`, or automated test suites. (See `RELEASE_REPORT.md` Section 6 for resolved Phase 9 issues and the monitored failover flap timing note.)

## Current Build Status
- **PASSING (Release Candidate)** — Debug build, unit/Robolectric tests, R8 shrinking (`minifyReleaseWithR8`), `optimizeReleaseResources`, `lintVitalRelease`, release merged manifest audit, and 64-bit 16 KB ELF alignment checks all pass (Kotlin 2.4.21, AGP 9.1.1, KSP 2.3.14, Room 2.7.0 **v9**, WorkManager 2.10.0, `minSdk 26`, `targetSdk 37`, TDLib `0.1.6`, `libbox-android 2.1.6`, ZXing `3.5.4`). Final signed APK/AAB archive sizes and checksums are emitted by `.github/workflows/release.yml`.

## Test Results
- **PASSING** — `./gradlew :app:testDebugUnitTest --no-daemon --console=plain && python3 scripts/parse_test_results.py --fail-on-error` (**84 / 84 tests passing**, `0` failures, `0` skipped, `28.10 s`):
  - `ConduitCoreUnitTest` (6/6)
  - `ConduitDatabaseTest` (11/11 — includes `MIGRATION_1_2` through `MIGRATION_8_9`)
  - `ConduitDownloadEngineTest` (10/10 — 8 MiB offline benchmark: `98 ms`, `81.6 MB/s`)
  - `ConduitDownloadManagementTest` (9/9)
  - `ConduitMonitoringAndUiTest` (6/6)
  - `ConduitNavigationTest` (2/2)
  - `ConduitProxyFailoverTest` (6/6)
  - `ConduitProxyTunnelTest` (10/10)
  - `ConduitReleaseReadinessTest` (5/5 — 1/2/4/8 chunk concurrency matrix `26.49→50.00 MiB/s`, 50-task queue stress `50/50` SHA-256 match, failover flap stress, security/manifest/SSRF audit, `AppContainer` cold DI `4 ms`)
  - `ConduitRepositoryAndDiTest` (3/3)
  - `ConduitSchedulerAutomationTest` (8/8)
  - `ConduitTelegramAuthTest` (6/6)
  - `ExampleRobolectricTest` (1/1) & `ExampleUnitTest` (1/1)

## Next Required Tasks (Before Promoting RC to Stable GA)
1. Push a release candidate tag (e.g., `v0.9.0-rc.1`) from `main` so GitHub Actions builds, signs, checksums, and publishes Universal + 4 per-ABI APKs + AAB.
2. Execute physical-device QA checklist from `RELEASE_REPORT.md` Section 13 (R8-shrunk TDLib/libbox JNI smoke test, live Telegram auth & multi-GB downloads, VPN consent & failover, Doze/reboot scheduling, `POST_NOTIFICATIONS`, SAF export, CPU/battery profiling).
3. Enable Room `exportSchema = true` snapshot tracking in a post-RC maintenance release.
