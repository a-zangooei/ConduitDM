# Architecture — Conduit DM

## Modular Layer Boundaries

Conduit DM separates UI from persistence, security, storage, and network engine concerns:

1. **Presentation (`com.example.ui.*`)**: Jetpack Compose Material 3 screens, reusable components, theme tokens, adaptive navigation shell (`NavigationBar` / `NavigationRail`), and per-feature `ViewModel`s observing `StateFlow` with `collectAsStateWithLifecycle()`. The UI never performs direct socket or database calls.
2. **Domain (`com.example.domain.*`)**: Pure Kotlin models, sealed results (`ProbeResult`), library-agnostic engine contracts (`TelegramEngine`, `DownloadEngine`, `ProxyEngine`, `TunnelEngine`), and tested validators/parsers (`ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`).
3. **Data (`com.example.data.*`)**: Room database (`ConduitDatabase`, KSP-generated), 9 normalized entities, reactive `Flow` DAOs, and repositories (`AccountRepository`, `DownloadRepository`, `ProxyRepository`, `ScheduleRepository`, `LogRepository`, `StatsRepository`, `SettingsRepository`).
4. **Security (`com.example.security.*`)**: `CredentialVault` (Android Keystore `AES/GCM/NoPadding`) and `LogRedactor` (regex-based secret scrubber).
5. **Telegram / Download / Tunnel Engines (`com.example.engine.*`)**:
   - `TcpProxyProbe`: Real non-blocking IO TCP connect RTT probe on `Dispatchers.IO`.
   - `Phase1TelegramEngine`, `Phase1DownloadEngine`, `Phase1TunnelEngine`: Honest readiness-reporting implementations keeping phase boundaries explicit.
6. **Storage (`com.example.storage.*`)**: `StorageMonitor` managing app-scoped downloads (`getExternalFilesDir(DIRECTORY_DOWNLOADS)/ConduitDM`) via `StatFs` and `PathConfinement`.
7. **Monitoring & Logging (`com.example.monitoring.*`)**: `NetworkMonitor` (`ConnectivityManager.NetworkCallback`) and `ConduitLogger` (automatically redacted asynchronous Room persistence with retention trimming).
8. **Dependency Injection**: Simple constructor injection rooted in `AppContainer` owned by `ConduitApplication`.

## Engine Evaluation Summary

### Telegram Engine (Phase 2 Gate)

| Option | Status / Compatibility | Size | License | Assessment |
| --- | --- | --- | --- | --- |
| **`io.github.tdlib-android:core` + `ktx`** | Prebuilt Maven Central AAR, 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`), 16 KB page-aligned, **requires `minSdk 26`** | ~38.9 MB universal AAR (much smaller via AAB ABI splits) | Boost Software License 1.0 | **Recommended for Phase 2** after confirming `minSdk 24 → 26` bump |
| **`kotlin-telegram/ktproto`** | Pure Kotlin/JVM | Small | MIT | Experimental/WIP; lacks production CDN redirects, full TL schema, and hardened session management |

### Embedded Tunnel Engine (Phase 3 Gate)

| Option | Protocol Coverage | Size | License | Assessment |
| --- | --- | --- | --- | --- |
| **`sing-box` (`libbox.aar`)** | VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, WireGuard | ~20–40+ MB compressed | **GNU GPLv3** (strong copyleft) | Requires public source-code disclosure obligation review and Android `VpnService` integration before Phase 3 |

## Room Schema Overview (v1)

- `api_profiles`: Reusable Telegram API ID & Keystore-encrypted API Hash metadata.
- `accounts`: Multi-account isolation slots referencing `api_profiles(id)` with `ON DELETE SET NULL`.
- `downloads`: Persistent queue tasks, state enum, priority, chunk limit, speed cap, retry counts, checksum.
- `download_chunks`: Byte-range chunk tracking (`taskId`, `chunkIndex` composite PK, `ON DELETE CASCADE`) preventing overlapping writes.
- `proxies`: Telegram proxy and tunnel endpoint records with encrypted secrets, failover priority, and measured probe results.
- `schedules`: Time-of-day windows, day-of-week bitmask, Wi-Fi/charging flags, concurrency & speed caps.
- `logs`: Redacted structured diagnostic entries indexed by timestamp, severity, and tag.
- `stats_daily`: Real daily bytes/completed/failed rollups.
- `app_settings`: Typed key-value configuration persistence.
