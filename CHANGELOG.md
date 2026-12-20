# Changelog

All notable changes to **Conduit DM** are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and release artifacts follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
- **Per-File TDLib Download Coordinator (`TdlibFileDownloadCoordinator`):** Eliminates TDLib `"Canceled by another downloadFile request"` concurrency conflicts by coalescing all concurrent chunk workers and sibling tasks for a given TDLib `fileId` onto a single streaming `DownloadFile` (`UpdateFile`-driven) with bounded `ReadFilePart` reads, task-scoped lease counting, and independent concurrency across distinct files.
- **TDLib Concurrency Test Suite (`ConduitTdlibConcurrencyTest`):** Added 7 deterministic tests covering single-chunk image transfers, 7.4 MiB multi-chunk audio transfers, concurrent distinct file downloads, shared-`fileId` lease coalescing, isolated pause/cancel semantics, retry recovery, and offset resume after interruption (**91 / 91** Android tests passing).
- **Independent Release Artifact Distribution & Hardened Verification (`scripts/release_verify.py`):** Verified standalone publication of all 8 GitHub Release assets (`universal`, `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86` APKs, `.aab`, `SHA256SUMS.txt`, and `release-metadata.json`) with JDK `jarsigner` + `keytool` certificate fingerprint cross-checking, strict manifest/`*.SF` AAB verification, `apksigner` checks, debug-key rejection, and native library checks (`libbox.so` + `libtdjni.so`) covered by 7 Python unit tests.
- **Repository Documentation Overhaul:** Consolidated architecture, build/signing, testing, and licensing guides under `docs/` and updated root product documentation to English.

### Fixed
- **TDLib Multi-Chunk Audio Transfer Conflicts:** Fixed concurrent `DownloadFile` RPC collisions when downloading multi-chunk Telegram files and ensured canceling or pausing one task never cancels a sibling task sharing the same TDLib `fileId`.
- **AAB Signature Verification Reliability:** Replaced `jarsigner -verify -strict` streaming checks with `jarsigner -verify`, `keytool -printcert -jarfile`, strict manifest/`*.SF` entry validation, and exact SHA-256 fingerprint matching against all five signed APKs.
- **UI & Error Copy Consistency:** Replaced internal development wording in diagnostics license labels and fallback `IllegalStateException` messages with product-ready copy.

---

## [Baseline Feature Set — Release Candidate] — 2026-12-20

### Added
- **Multi-Account TDLib Authentication:** Prebuilt TDLib `1.8.72` (`io.github.tdlib-android:core:0.1.6`), phone number login with country picker, dynamic `CodeDeliveryChannel` instructions, resend timer, `FLOOD_WAIT` cooldown handling, 2FA cloud password step, ZXing QR login, per-account Test DC toggle, isolated `noBackupFilesDir/tdlib/` directories, Keystore-wrapped 32-byte DB keys, and 7 observable connection states.
- **Multi-Part Download Engine & Queue Management:** 4 KiB-aligned `ChunkPlanner` (capped at `<= 1024` SQLite chunk rows), positional `FileChannel` writes to `.part` files, global and per-file concurrency & `TokenBucketRateLimiter` speed caps, age-boosted `FairQueueScheduler`, persistent `TOP`/`UP`/`DOWN` queue reordering, conservative `DuplicateDetector` (never matching filename alone), 6 category subfolders with optional SAF copy hooks, `FileActionsHelper` (`FileProvider` Open/Share), zero-permission `MediaStore.Downloads` export (with API 26–28 SAF fallback), orphaned `.part` cleanup, and `128 KiB` streaming local SHA-256 verification.
- **Embedded Proxy & Tunnel Engine + Intelligent Failover:** Native TDLib proxy adapters (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`), bundled `libbox` (`sing-box` `2.1.6`, GNU GPLv3) supporting `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard` via non-exported per-app `ConduitVpnService`, Photo Picker QR import, hardened HTTPS-only `SubscriptionFetcher`, two-stage health monitoring (`REACHABLE` vs. `TELEGRAM_VERIFIED`), multi-strategy route selection (`ProxySelectorEngine`), `RotationPolicyEvaluator` anti-flap cooldowns, and `DownloadFailoverGate` download recovery preserving completed chunks.
- **Scheduling & Automation:** One-time, daily, weekly, and repeating schedules (`ScheduleCalculator`) with overnight windows, timezone tracking, and `windowKey` duplicate guards; `DownloadAutomationCoordinator` & `BatteryStatusMonitor` enforcing network, charging, Battery Saver, storage, and daily transfer caps (resetting at local midnight); `ScheduledDownloadWorker` (`WorkManager`), `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker`, and non-exported `ScheduleSystemBroadcastReceiver` (zero exact alarm permissions).
- **Material 3 UI, Monitoring & Notifications:** Adaptive 9-screen Material 3 shell (`NavigationBar` + overflow sheet on phones; `NavigationRail` on tablets), Light/Dark/System themes, curated accent presets + dynamic color toggle, bundled `Space Grotesk` / `Inter` / `JetBrains Mono` fonts, real-time Dashboard, deduplicated `StatisticsAggregator` KPIs & `Daily`/`Weekly`/`Monthly` Canvas bar charts, 9-category structured logging with automatic `LogRedactor` scrubbing and `.log`/`.json` SAF export, and 3-channel / 7-event notification controls (`POST_NOTIFICATIONS` runtime flow).
- **Database & Release Engineering:** Room `ConduitDatabase` **v9** (13 tables, `MIGRATION_1_2` through `MIGRATION_8_9`), CI-driven dynamic release versioning, R8 code/resource shrinking with JNI keep rules, offline Gradle-cached Robolectric SDK resolution, and automated security/manifest/16 KB ELF alignment checks.

### Security
- **Android Keystore Vault (`CredentialVault`):** Encrypts API hashes, proxy passwords, tunnel configurations, subscription URLs, and per-account TDLib DB keys with `AES/GCM/NoPadding` and random per-value IVs.
- **SSRF & Secret Scrubbing Hardening:** Enforces HTTPS-only subscription fetching while blocking loopback, RFC1918, link-local (`169.254.0.0/16`, `fe80::/10`), CGNAT (`100.64.0.0/10`), and IPv6 ULA (`fc00::/7`) targets across bounded redirects; redacts secrets from logs, exports, notifications, and `ConduitVpnService` error states.
- **Least-Privilege Manifest & Backups:** Sets `android:allowBackup="false"`, excludes sensitive databases and Keystore prefs from device backups, confines all file paths via `PathConfinement`, and omits broad storage, camera, and exact alarm permissions.
