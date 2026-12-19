# Development Status — Conduit DM

**Active Phase:** Phase 1 — Foundation, Room DB, Security Vault, 9-Screen UI Shell, Docs  
**Last Updated:** 2026-12-19

## Completed Features (Phase 1)
- Project branding (`Conduit DM`), synced `metadata.json` / `strings.xml` / `settings.gradle.kts`, unique `applicationId`, custom adaptive launcher icon (all 5 densities + adaptive layers), bundled offline Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`).
- Modular architecture boundaries (`ui`, `domain`, `data`, `security`, `engine`, `storage`, `monitoring`).
- Room database v1 with 9 entities, reactive `Flow` DAOs, and repositories.
- Android Keystore AES-256-GCM `CredentialVault` with health probe and `LogRedactor`.
- Real `StorageMonitor` (`StatFs`, app-scoped directory listing & path-confined deletion).
- Real `NetworkMonitor` (`ConnectivityManager.NetworkCallback`).
- Real `TcpProxyProbe` (TCP socket connect RTT probing on `Dispatchers.IO`).
- Complete adaptive Material 3 UI shell for all 9 sections (Dashboard, Downloads, Telegram Accounts, Proxies, Scheduler, File Manager, Statistics, Logs, Settings) with Dark/Light/System themes and dynamic color toggle.
- Required 9 documentation files and Phase 1 JVM unit tests.

## Incomplete / Deferred Features (By Design)
- **Live Telegram Authentication & Downloads (Phase 2):** Phone/code/QR/2FA auth and actual chunked MTProto file downloads await `io.github.tdlib-android:core` linking.
- **Foreground Download Service & WorkManager Scheduling (Phase 2):** Download execution service and background schedule triggers attach alongside TDLib.
- **Embedded VPN Tunnel Protocols (Phase 3):** VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard execution awaits `sing-box` (`libbox.aar`) integration and `VpnService`.

## Known Technical Limitations & Decision Gates
- `io.github.tdlib-android:core` requires **`minSdk 26`** (currently `24`). Requires confirmation before Phase 2.
- `sing-box` (`libbox.aar`) is **GNU GPLv3** and ~20–40+ MB compressed. Requires license acceptance before Phase 3.
- Android Keystore round-trip checks require an Android runtime (not executable inside pure JVM unit tests).

## Known Bugs
- None identified in Phase 1 compilation or unit tests.

## Current Build Status
- **PASSING** — Debug APK compiled cleanly via `compile_applet` (Kotlin 2.4.21, AGP 9.1.1, KSP 2.3.14, Room 2.7.0, Compose BOM 2026.06.01).

## Test Results
- **PASSING** — `ConduitCoreUnitTest` executed via `./gradlew :app:testDebugUnitTest --tests "com.example.ConduitCoreUnitTest"` (`BUILD SUCCESSFUL in 15s`, all 6 unit test suites passed covering `LogRedactor`, `ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`, and `Formatters`).

## Next Recommended Tasks (Phase 2 Entry)
1. Approve bumping `minSdk` from `24` to `26` for prebuilt `io.github.tdlib-android:core`.
2. Add TDLib Maven dependency + consumer ProGuard keep rules and implement `TdlibTelegramEngine`.
3. Implement real phone/code/QR/2FA login UI flows and multi-account session isolation.
4. Build `DownloadForegroundService` (`dataSync`) with notification controls and real chunked recovery.
