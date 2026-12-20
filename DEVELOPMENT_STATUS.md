# Development Status — Conduit DM

**Active Phase:** Phase 6 — Intelligent Proxy Management & Automatic Failover (**Completed**)  
**Next Phase:** Phase 7 — Production Hardening & Release QA (**Planned**)  
**Last Updated:** 2026-12-20

## Completed Features (Phase 1 – Phase 6)
- **Foundation (Phase 1):** Unique `applicationId` (`com.aistudio.conduitdm.kxvptr`), custom adaptive launcher icon, offline Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), modular package boundaries, `StorageMonitor`, `NetworkMonitor`, `TcpProxyProbe`, `CredentialVault` (Android Keystore AES-256-GCM), `ErrorHandler`/`AppError`, and adaptive 9-screen Material 3 UI shell.
- **TDLib Engine & Auth (Phase 2):** `minSdk 26`, prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost 1.0) & `com.google.zxing:core:3.5.4`, Keystore-wrapped 32-byte per-account DB keys, `noBackupFilesDir/tdlib/` isolation, `SetLogVerbosityLevel(0)`, `TelegramAuthDialog` (country picker, dynamic delivery channel, resend, expired/invalid/`FLOOD_WAIT`, 2FA, ZXing QR, Test DC toggle), 7 observable connection states, Room **v3** (`MIGRATION_2_3`).
- **Chunked Download Engine (Phase 3):** `ConduitDownloadEngine`, `ChunkPlanner` (4 KiB aligned, `<= 1024` row cap), `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer` (contiguous zero-gap check, exact size verification, `128 KiB` streaming **local SHA-256**, atomic `.part` → final move), TDLib `1.8.72` `TelegramFileGateway`, `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker` (`WorkManager`), `DownloadsExporter` (`MediaStore.Downloads` / SAF), Room **v4** (`MIGRATION_3_4`).
- **Advanced Download Management (Phase 4):** Persistent queue pause/resume/reorder (`UP`/`DOWN`/`TOP`), `FairQueueScheduler` (age-boosted priority), `globalMaxChunkRequests` (`2–32`), live per-task speed/chunk controls, dual current/average speed telemetry, 6 app-scoped category subfolders + optional SAF `OpenDocumentTree` copy hooks, conservative `DuplicateDetector` (never filename alone), non-exported `FileProvider` Open/Share, orphaned `.part` cleanup, Room **v5** (`MIGRATION_4_5`).
- **Embedded Proxy & Tunnel Engine (Phase 5):** TDLib proxy adapters (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`), bundled `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core, **GNU GPLv3**, 16 KB aligned) supporting `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard`, per-app non-exported `ConduitVpnService` (`addAllowedApplication` + `protect(fd)` + dual-stack IPv4/IPv6 + configurable DNS/MTU), `ProxyConfigCodec`, `QrCodeDecoder` (Photo Picker + ZXing), hardened HTTPS-only `SubscriptionFetcher`, and Room **v6** (`MIGRATION_5_6`).
- **Intelligent Proxy Management & Automatic Failover (Phase 6):**
  - **Two-Stage Health Monitoring:** `CompositeProxyEngine.probeDetailed()` explicitly separates Stage 1 (`DNS_FAILURE` / `TIMEOUT` / `PROXY_UNREACHABLE`) from Stage 2 actual Telegram connectivity (`TELEGRAM_VERIFIED` vs `REACHABLE` / `TELEGRAM_UNREACHABLE`). Persists per-profile telemetry (total/successful/failed connections, consecutive timeouts, EMA-smoothed latency + sample count, transferred bytes, uptime, last failure kind) and `ProxyHealthEventEntity` audit logs in Room **v7** (`MIGRATION_6_7`).
  - **Multi-Strategy Selection (`ProxySelectorEngine`):** Supports `AUTO_BEST` (default composite reliability + multi-sample smoothed latency + priority + preferred group), `LOWEST_LATENCY`, `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, and `PREFERRED_GROUP`. Confidence factors (`0.30`–`1.0`) and single-sample penalties prevent choosing an unproven 1-probe fluke over reliable routes.
  - **Routing Scope & Cross-Fallback:** Supports `PREFER_TELEGRAM_ALLOW_FALLBACK` (default — prefers Telegram proxies, falls back to consented `libbox` VPN tunnels only when no healthy Telegram proxy remains), `TELEGRAM_ONLY`, and `UNIFIED_POOL`.
  - **7-Step Failover & Download Recovery (`IntelligentProxyCoordinator` + `ConduitDownloadEngine`):** Detect failure → hold new chunk requests (`DownloadFailoverGate`) & cleanly cancel/join in-flight transfers preserving all completed chunks in Room + `.part` → rank candidates → apply replacement proxy/tunnel → verify Telegram connectivity → notify download engine → auto-resume only failover-held incomplete transfers (never touches user-paused tasks, zero duplicate writes).
  - **Configurable Rotation Policies (`RotationPolicyEvaluator`):** Failure + repeated-timeout threshold (`2` default), optional interval & data-volume policies (disabled by default), manual rotation, and anti-flap cooldown (`20s` default).
  - **UI & Telemetry:** `ProxiesScreen` live `IntelligentFailoverBanner` + Rotate button + Strategy chips + per-card reliability/bytes/uptime stats + `ProxyHealthHistoryDialog`, `DashboardScreen` failover badge/metric tile, `StatisticsScreen` smoothed RTT + proxy success/data/uptime + failure history cards, `SettingsScreen` Intelligent Proxy & Failover section, and TopAppBar `P6` pill.

## Known Technical Limitations & Honest Disclosures
- **No Mid-Socket Connection Migration:** Active TCP/UDP/MTProto sockets cannot transparently migrate across proxies mid-stream. Conduit DM honestly discloses this and instead holds new requests, cancels in-flight chunk workers cleanly without corrupting `.part` files, switches and verifies Telegram connectivity over the replacement route, and resumes incomplete chunks without re-downloading completed ones.
- **GNU GPLv3 & Binary Size Impact:** Bundling `net.clever-vpn:libbox-android:2.1.6` subjects distributed binaries to **GNU GPLv3** source-disclosure obligations and adds ~72 MB to the universal APK (`~50–56 MB` `.so`/ABI; use `./gradlew :app:bundleRelease` AAB splits for distribution). Fork CRM/provider APIs inside `libbox-android` are never called.
- **Offline Tests vs. Live Network / JNI Tunneling:** JVM/Robolectric tests verify health/failover state transitions, multi-chunk `.part` download recovery, schema migration, config parsing, `sing-box` JSON generation, and Room persistence offline using deterministic simulated gateways/probes. Real `libbox` TUN packet forwarding, Android VPN consent dialogs, and live TDLib proxy handshakes over real networks must be verified on a physical device or streaming emulator.
- **Local vs. Source Checksum:** Telegram does not supply a trustworthy source SHA-256 checksum; Conduit DM computes and displays a **local SHA-256** explicitly labeled `"Size & range verified · Local SHA-256 (no source hash provided by Telegram)"`.

## Known Bugs
- None identified across compilation or unit/Robolectric test suites.

## Current Build Status
- **PASSING** — Debug APK & unit test sources compile cleanly (`compile_applet` + `./gradlew :app:testDebugUnitTest --no-daemon --stacktrace`, Kotlin 2.4.21, AGP 9.1.1, KSP 2.3.14, Room 2.7.0 **v7**, WorkManager 2.10.0, `minSdk 26`, TDLib `0.1.6`, `libbox-android 2.1.6`, ZXing `3.5.4`). Gradle resolves and caches Robolectric's SDK 36 JAR (`robolectricRuntimeDeps`) and runs unit tests with `robolectric.offline=true` under Gradle Configuration Cache.

## Test Results
- **PASSING** — `./gradlew :app:testDebugUnitTest --no-daemon --stacktrace --console=plain` (**63 / 63 tests passing**, `0` failures, `0` skipped):
  - `ConduitCoreUnitTest` (6/6)
  - `ConduitDatabaseTest` (9/9 — includes `MIGRATION_1_2` through `MIGRATION_6_7` + cascade delete)
  - `ConduitDownloadEngineTest` (10/10 — includes 8 MiB offline benchmark)
  - `ConduitDownloadManagementTest` (9/9)
  - `ConduitProxyFailoverTest` (6/6 — TG-blocked vs proxy-reachable failover, DNS failure, slow/multi-sample selection & EMA smoothing, repeated timeouts + anti-flap cooldown + interval/data/manual rotation, multi-proxy unavailability + consented tunnel fallback + exhaustion, and end-to-end multi-chunk download recovery preserving completed chunks & exact SHA-256)
  - `ConduitProxyTunnelTest` (10/10)
  - `ConduitNavigationTest` (2/2)
  - `ConduitRepositoryAndDiTest` (3/3)
  - `ConduitTelegramAuthTest` (6/6)
  - `ExampleRobolectricTest` (1/1) & `ExampleUnitTest` (1/1)

## Next Recommended Tasks
1. Smoke-test live automatic failover on a real device / streaming emulator by disconnecting an active MTProto/SOCKS5 endpoint mid-transfer while backups are enabled.
2. Begin **Phase 7 — Production Hardening & Release QA**: Room `exportSchema = true` verification and R8 release AAB packaging.
