# Development Status — Conduit DM

**Active Phase:** Phase 5 — Embedded Proxy & Tunnel Engine (**Completed**)  
**Next Phase:** Phase 6 — Production Hardening & Release Testing (**Planned**)  
**Last Updated:** 2026-12-19

## Completed Features (Phase 1 – Phase 5)
- **Foundation (Phase 1):** Unique `applicationId` (`com.aistudio.conduitdm.kxvptr`), custom adaptive launcher icon, offline Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), modular package boundaries, `StorageMonitor`, `NetworkMonitor`, `TcpProxyProbe`, `CredentialVault` (Android Keystore AES-256-GCM), `ErrorHandler`/`AppError`, and adaptive 9-screen Material 3 UI shell.
- **TDLib Engine & Auth (Phase 2):** `minSdk 26`, prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost 1.0) & `com.google.zxing:core:3.5.4`, Keystore-wrapped 32-byte per-account DB keys, `noBackupFilesDir/tdlib/` isolation, `SetLogVerbosityLevel(0)`, `TelegramAuthDialog` (country picker, dynamic delivery channel, resend, expired/invalid/`FLOOD_WAIT`, 2FA, ZXing QR, Test DC toggle), 7 observable connection states, Room **v3** (`MIGRATION_2_3`).
- **Chunked Download Engine (Phase 3):** `ConduitDownloadEngine`, `ChunkPlanner` (4 KiB aligned, `<= 1024` row cap), `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer` (contiguous zero-gap check, exact size verification, `128 KiB` streaming **local SHA-256**, atomic `.part` → final move), TDLib `1.8.72` `TelegramFileGateway`, `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker` (`WorkManager`), `DownloadsExporter` (`MediaStore.Downloads` / SAF), Room **v4** (`MIGRATION_3_4`).
- **Advanced Download Management (Phase 4):** Persistent queue pause/resume/reorder (`UP`/`DOWN`/`TOP`), `FairQueueScheduler` (age-boosted priority), `globalMaxChunkRequests` (`2–32`), live per-task speed/chunk controls, dual current/average speed telemetry, 6 app-scoped category subfolders + optional SAF `OpenDocumentTree` copy hooks, conservative `DuplicateDetector` (never filename alone), non-exported `FileProvider` Open/Share, orphaned `.part` cleanup, Room **v5** (`MIGRATION_4_5`).
- **Embedded Proxy & Tunnel Engine (Phase 5):**
  - **TDLib Telegram Proxy Adapters:** `MTProto`, `SOCKS5`, `HTTP`, and `HTTPS` tested directly against Telegram (`PingProxy` / `TestProxy`) and manually applied (`AddProxy` / `EditProxy` / `EnableProxy` / `DisableProxy` / `RemoveProxy`).
  - **Embedded `libbox` Tunnel Engine:** Bundled `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core, **GNU GPLv3**, 16 KB aligned, 0 transitive deps) supporting `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard` via script-free `SingBoxConfigBuilder` JSON and `Libbox.checkConfig`.
  - **Per-App `ConduitVpnService`:** Non-exported `VpnService` (`BIND_VPN_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`) routing **only Conduit DM traffic** by default (`addAllowedApplication`), with `VpnService.protect(fd)` loop prevention, persistent Stop-capable notification, dual-stack IPv4/IPv6, configurable DNS/MTU, and restart reconciliation (`reconcileAfterRestart()`).
  - **Import, Export & Encrypted Storage:** `ProxyConfigCodec` (share links, clipboard, WireGuard INI `.conf`, `sing-box` JSON), `QrCodeDecoder` (zero-permission Photo Picker), hardened HTTPS-only `SubscriptionFetcher` (private/loopback host block + bounded redirects + interactive preview), Keystore-encrypted payloads (`configEncrypted`, `subscriptionUrlEncrypted`), Room **v6** (`MIGRATION_5_6` with `groupName` index).
  - **UI & Controls:** `ProxiesScreen`, `AddEditProxyDialog`, `ImportProxyDialog`, `ExportProxyDialog` (redacted default + explicit full export), `TunnelNetworkDialog`, `DashboardScreen` live tunnel tile, TopAppBar `P5` pill, and `SettingsScreen` GPLv3 / manual-only routing disclosures.

## Incomplete / Deferred Features (By Design)
- **Automatic Proxy Rotation / Failover:** Intentionally **not** implemented in Phase 5; all Telegram proxy and tunnel selection is explicit and manual.
- **Release Shrinking & Store Packaging (Phase 6):** Room `exportSchema = true` snapshot checks and R8 release bundle verification remain scheduled for Phase 6.

## Known Technical Limitations & Honest Disclosures
- **GNU GPLv3 & Binary Size Impact:** Bundling `net.clever-vpn:libbox-android:2.1.6` subjects distributed binaries to **GNU GPLv3** source-disclosure obligations and adds ~72 MB to the universal APK (`~50–56 MB` `.so`/ABI; use `./gradlew :app:bundleRelease` AAB splits for distribution). Fork CRM/provider APIs inside `libbox-android` are never called.
- **Offline Tests vs. Live Network / JNI Tunneling:** JVM/Robolectric tests verify config parsing, `sing-box` JSON generation, security validation, `VpnService.Builder` planning, QR decoding, and Room persistence offline. Actual `libbox` TUN packet forwarding, Android VPN consent dialogs, and live TDLib proxy handshakes over real networks must be verified on a physical device or streaming emulator.
- **Local vs. Source Checksum:** Telegram does not supply a trustworthy source SHA-256 checksum; Conduit DM computes and displays a **local SHA-256** explicitly labeled `"Size & range verified · Local SHA-256 (no source hash provided by Telegram)"`.

## Known Bugs
- None identified in Phase 5 compilation or unit/Robolectric test suites.

## Current Build Status
- **PASSING** — Debug APK & unit test sources compiled cleanly (Kotlin 2.4.21, AGP 9.1.1, KSP 2.3.14, Room 2.7.0 **v6**, WorkManager 2.10.0, `minSdk 26`, TDLib `0.1.6`, `libbox-android 2.1.6`, ZXing `3.5.4`).

## Test Results
- **PASSING** — `./gradlew :app:testDebugUnitTest --console=plain` (**56 / 56 tests passing**, `0` failures, `0` skipped):
  - `ConduitCoreUnitTest` (6/6)
  - `ConduitDatabaseTest` (8/8 — includes `MIGRATION_1_2` through `MIGRATION_5_6`)
  - `ConduitDownloadEngineTest` (10/10 — includes 8 MiB offline benchmark)
  - `ConduitDownloadManagementTest` (9/9)
  - `ConduitProxyTunnelTest` (10/10 — all 11 protocols, `sing-box` config & dual-stack DNS/MTU, subscription security, per-app VPN plan, restart reconciliation, QR decoder, manifest & zero-`CAMERA`/storage check)
  - `ConduitNavigationTest` (2/2)
  - `ConduitRepositoryAndDiTest` (3/3)
  - `ConduitTelegramAuthTest` (6/6)
  - `ExampleRobolectricTest` (1/1) & `ExampleUnitTest` (1/1)

## Next Recommended Tasks (Only After User Approval)
1. Smoke-test live Android `VpnService` consent, per-app Conduit DM routing, dual-stack DNS, Photo Picker QR import, and TDLib `TestProxy`/`EnableProxy` handshakes on a real device or streaming emulator.
2. Begin **Phase 6** when ready: Room `exportSchema = true` verification and R8 release AAB packaging.
