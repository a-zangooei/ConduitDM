# Roadmap — Conduit DM

## Phase 1 — Foundation & UI Shell (Completed)
- Unique `applicationId`, custom adaptive launcher icon, bundled local Google Fonts.
- Modular package boundaries and engine interface contracts.
- Room database v2 (10 entities, reactive DAOs, repositories, `MIGRATION_1_2`).
- Android Keystore AES-256-GCM `CredentialVault` and automatic `LogRedactor`.
- Real `StatFs` storage monitoring, `ConnectivityManager` state, app-scoped `FileManager`, and real TCP socket latency probing.
- Adaptive Material 3 UI shell covering all 9 sections (phone `NavigationBar` + overflow sheet; tablet `NavigationRail`).

## Phase 2 — Telegram Authentication & Account Management (Completed)
- Raised `minSdk` from `24` to `26` and linked prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost Software License 1.0) plus `com.google.zxing:core:3.5.4`.
- Implemented real TDLib session isolation (`noBackupFilesDir/tdlib/`), per-account random 32-byte DB keys wrapped by Android Keystore AES-256-GCM, and `SetLogVerbosityLevel(0)`.
- Implemented Phone login, 2FA password step, ZXing QR login, per-account Test DC toggle, multi-account switching, session restore, reconnect, and targeted logout.
- Exposed exact 7 observable connection states across Accounts and Dashboard; upgraded Room DB to **v3** (`MIGRATION_2_3`).

## Phase 3 — High-Performance Telegram Download Engine (Completed)
- Implemented standalone `ConduitDownloadEngine` with aligned TDLib `offset`/`limit` chunks (`ChunkPlanner`, 4 KiB aligned, `<= 1024` row cap), positional `FileChannel` writes to `.part` files, global & dynamic per-file concurrency, `TokenBucketRateLimiter`, retry backoff, and `StatFs` storage guard.
- Implemented `TelegramFileGateway` over TDLib `1.8.72` and `FileFinalizer` (zero-gap check, exact byte-size check, streaming `128 KiB` local SHA-256, atomic `.part` → final move).
- Added `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker` (`WorkManager`), and zero-permission `DownloadsExporter`.
- Upgraded Room DB to **v4** (`MIGRATION_3_4`), built `AddTelegramDownloadDialog`, `ChunkProgressStrip`, and offline benchmark suite (**35 / 35 passing**).

## Phase 4 — Advanced Download Management (Completed)
- Persistent queue pause/resume/reorder (`UP`/`DOWN`/`TOP`), Retry Failed, Clear Done, and Room **v5** (`MIGRATION_4_5`).
- Age-boosted `FairQueueScheduler`, global concurrent chunk request cap (`2–32`), explicit Unlimited Speed toggle, dual current/average speed telemetry, and live per-task speed/chunk editing.
- Six file categories with app-scoped subfolders + optional persistable SAF copy folders (`OpenDocumentTree`), conservative `DuplicateDetector`, non-exported `FileProvider` Open/Share, and safe orphaned `.part` cleanup (**45 / 45 tests passing**).

## Phase 5 — Embedded Proxy & Tunnel Engine (Completed)
- Integrated prebuilt Maven `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core, **GNU GPLv3**, 16 KB aligned, 0 transitive deps).
- Implemented real TDLib proxy adapters (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) and non-exported per-app `ConduitVpnService` (`VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard`) with `protect(fd)`, dual-stack IPv4/IPv6, and configurable DNS/MTU.
- Added full parsing, validation, storage encryption (`MIGRATION_5_6`, Room **v6**), Photo Picker QR import, and hardened HTTPS-only subscription preview (**56 / 56 tests passing**).

## Phase 6 — Intelligent Proxy Management & Automatic Failover (Completed)
- **Two-Stage Health Monitoring:** Separates DNS resolution / proxy socket reachability / timeout detection from actual Telegram connectivity verification (`REACHABLE` vs `TELEGRAM_VERIFIED`), storing connection counts, EMA-smoothed latency, bytes transferred, uptime, and `ProxyHealthEventEntity` audit logs in Room **v7** (`MIGRATION_6_7`).
- **Configurable Selection Strategies (`ProxySelectorEngine`):** `AUTO_BEST` (default), `LOWEST_LATENCY`, `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, and `PREFERRED_GROUP` with multi-sample confidence factors so one fast probe cannot dominate proven routes.
- **7-Step Automatic Failover & Download Recovery (`IntelligentProxyCoordinator` + `ConduitDownloadEngine`):** Holds new chunk requests (`DownloadFailoverGate`), cleanly cancels in-flight transfers without losing completed chunks in Room or `.part`, switches to an alternative proxy (or consented embedded `libbox` tunnel if `PREFER_TELEGRAM_ALLOW_FALLBACK` is enabled), verifies Telegram connectivity, and auto-resumes incomplete chunks only.
- **Configurable Rotation Policies & Anti-Flap Guard (`RotationPolicyEvaluator`):** Failure + repeated-timeout threshold (`2` default), optional time interval & data-cap rotation, manual rotation, and cooldown protection.
- **Simulation & Acceptance Tests:** Added `ConduitProxyFailoverTest` (6 simulation tests) and `MIGRATION_6_7` test (**63 / 63 tests passing**).

## Phase 7 — Download Scheduling and Automation (Completed)
- **Scheduler (`ScheduleCalculator` + Room v8 `MIGRATION_7_8`):** One-time, daily, weekly, and repeating (>=15 min) schedules with start/end windows (incl. overnight), timezone tracking, missed-schedule skipping, and idempotent duplicate execution prevention.
- **Download Conditions & Automation Engine (`DownloadAutomationCoordinator` + `BatteryStatusMonitor`):** Wi-Fi / Unmetered / Any network, charging-only, Battery Saver pause/resume, min storage, daily transfer limit (pausing until local midnight reset), and `Trigger -> Conditions -> Action` automation rules executing through the real `ConduitDownloadEngine`.
- **Background Execution & UI:** `ScheduledDownloadWorker` (`WorkManager`), `ScheduleSystemBroadcastReceiver` (`RECEIVE_BOOT_COMPLETED`, timezone/time change, non-exported, zero exact alarm permissions), upgraded `SchedulerScreen` (`Schedules` / `Rules` / `History` tabs), `DashboardScreen` next-run telemetry, and `SettingsScreen` policy controls (**72 / 72 tests passing**).

## Phase 8 — Final UI/UX, Logging and Monitoring (Completed)
- **Design System & Real-Time Dashboard:** Curated accent presets (`Cyan-Teal`, `Indigo`, `Emerald`, `Amber`) + dynamic color toggle alongside Light/Dark/System themes, `ConduitSpacing` tokens, `LoadingStatePanel`/`InlineErrorBanner`, and a real-time Dashboard powered by `StatisticsAggregator`.
- **Structured Logging & Log Viewer (`MIGRATION_8_9`, Room v9):** 9 structured `LogCategory` values with `component`, `event`, `errorCode`, `diagnosticContext`, and `index_logs_category`; `LogFormatterAndFilter` providing redacted `.log`/`.json` SAF export, multi-select clipboard copy, search, severity/category/date filters (incl. custom `DateRangePicker`), and clear confirmation.
- **Deduplicated Statistics & Notifications:** Fixed triple-counting in `StatisticsScreen` via `StatisticsAggregator`, persisted avg/peak speed metrics in `stats_daily`, added `Daily`/`Weekly`/`Monthly` Compose `Canvas` bar charts, and implemented `ConduitNotificationCoordinator` (3 channels, 7 events, `POST_NOTIFICATIONS` runtime flow, Settings toggles, throttling, redaction).
- **Tests:** Added `ConduitMonitoringAndUiTest` (6 tests) and `MIGRATION_8_9` verification (**79 / 79 tests passing**).

## Phase 9 — Final Integration, Performance, Security & Release (Completed — RC)
- **CI-Driven Versioning & R8 Shrinking:** Strict release version guard (zero hardcoded release versions), R8 + resource shrinking with JNI keep rules, and release-copy cleanup.
- **Full Release Packaging Matrix:** Universal APK + 4 per-ABI APKs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) + AAB bundle via two-step `.github/workflows/release.yml` with `apksigner`, `jarsigner`, and `libbox.so`/`libtdjni.so` verification.
- **Security, Performance & Documentation:** IPv6 ULA/CGNAT & `ConduitVpnService` redaction hardening, release merged manifest & 16 KB ELF audit, `ConduitReleaseReadinessTest` (**84 / 84 tests passing**), `PRIVACY.md`, `RELEASE_REPORT.md`, and refreshed `THIRD_PARTY_LICENSES.md`.

## Promotion Gate — Stable GA (Pending Physical-Device QA)
- Tagged GitHub Actions RC release verification (final compressed APK/AAB sizes & SHA-256).
- Physical-device R8 JNI smoke tests (TDLib auth/multi-GB downloads, `libbox` VPN/failover, Doze/reboot, `POST_NOTIFICATIONS`, SAF export, CPU/battery profiling).
- Room `exportSchema = true` snapshot tracking.
