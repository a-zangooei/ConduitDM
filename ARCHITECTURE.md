# Architecture — Conduit DM

## Modular Layer & Conceptual Module Mapping

Conduit DM keeps a single fast-building `:app` Gradle module optimized for AGP 9.1.1 built-in Kotlin and KSP, with strict internal package boundaries matching the planned multi-module architecture (zero empty placeholder modules):

| Conceptual Module | Package Boundary | Responsibility |
| --- | --- | --- |
| `app` | `com.example` | `ConduitApplication`, `AppContainer` DI root, `MainActivity`, adaptive navigation shell |
| `core` | `com.example.domain.*` | Domain models (`TelegramAuthModels`), `AppConfig`, `ErrorHandler`/`AppError`, `RepositoryInterfaces`, `EngineContracts`, `CountryCodeCatalog`, `TelegramErrorParser`, `QrMatrixEncoder` |
| `core-database` | `com.example.data.local`, `com.example.data.repository` | Room `ConduitDatabase` (v3 with `MIGRATION_1_2`, `MIGRATION_2_3`), 10 entities, reactive `Flow` DAOs, repository implementations |
| `core-network` | `com.example.engine`, `com.example.monitoring` | `TdlibEngineManager`, `TdlibRealTransport` (`org.drinkless.tdlib.Client`), `SessionKeyManager`, `TelegramSessionReducer`, `TcpProxyProbe`, `NetworkMonitor` |
| `core-storage` | `com.example.storage` | `StorageProvider` contract & `StorageMonitor` (`StatFs`, app-scoped folder, `PathConfinement`) |
| `core-security` | `com.example.security` | `SecretCipher` contract, Android Keystore AES-256-GCM `CredentialVault`, expanded `LogRedactor` |
| `core-logging` | `com.example.monitoring.ConduitLogger` | Automatically redacted asynchronous structured logger persisting to Room with retention trimming |
| `feature-dashboard` | `com.example.ui.screens.dashboard` | Active Telegram account status (7 connection states), live storage, network, vault health, queue counts, engine readiness |
| `feature-downloads` | `com.example.ui.screens.downloads` | Persistent queue management, filtering, sorting, priority & retry controls (transfer engine deferred past Phase 2) |
| `feature-accounts` | `com.example.ui.screens.accounts` | Encrypted API ID/Hash profiles, isolated multi-account cards, `TelegramAuthDialog` (phone/dynamic delivery/resend/2FA/ZXing QR/Test DC toggle) |
| `feature-proxies` | `com.example.ui.screens.proxies` | Telegram proxies (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`), tunnel profiles tab, URI import, failover priority, TCP probe |
| `feature-scheduler` | `com.example.ui.screens.scheduler` | Recurring/overnight windows, Wi-Fi/charging constraints, speed caps |
| `feature-files` | `com.example.ui.screens.files` | App-scoped directory browser & path-confined deletion |
| `feature-statistics` | `com.example.ui.screens.statistics` | DB-derived totals, measured TCP RTT chart, download history records |
| `feature-logs` | `com.example.ui.screens.logs` | Filterable, redacted diagnostic stream with clipboard snapshot export |
| `feature-settings` | `com.example.ui.screens.settings` | Theme, concurrency/chunk/speed/retry defaults, retention, vault & license diagnostics |

## Engine Evaluation Summary

### Telegram Engine (Phase 2 Gate)

| Option | Status / Compatibility | Size | License | Assessment |
| --- | --- | --- | --- | --- |
| **`io.github.tdlib-android:core:0.1.6`** | Prebuilt Maven Central AAR (TDLib `1.8.72`), 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`), 16 KB page-aligned, **`minSdk 26`** | ~38.9 MB universal AAR (smaller via AAB ABI splits) | Boost Software License 1.0 | **Integrated in Phase 2** using direct `org.drinkless.tdlib.Client` + `TdApi` |
| **`kotlin-telegram/ktproto`** | Pure Kotlin/JVM | Small | MIT | Experimental/WIP; lacks production CDN redirects, full TL schema, and hardened session management |

### Embedded Tunnel Engine (Phase 3 Gate)

| Option | Protocol Coverage | Size | License | Assessment |
| --- | --- | --- | --- | --- |
| **`sing-box` (`libbox.aar`)** | VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, WireGuard | ~20–40+ MB compressed | **GNU GPLv3** (strong copyleft) | Requires public source-code disclosure review and Android `VpnService` integration before Phase 3 |

## Room Schema Overview (v3)

1. `api_profiles` — Reusable Telegram API ID & Keystore-encrypted API Hash metadata.
2. `accounts` — Multi-account isolation slots referencing `api_profiles(id)` (`ON DELETE SET NULL`), extended in `MIGRATION_2_3` with `dbKeyEncrypted`, `useTestDc`, `telegramUserId`, `displayName`, `username`, `lastConnectionState`, `lastConnectedAtMillis`.
3. `downloads` — Persistent queue tasks, status, priority, chunk limit, speed cap, retry counts, checksum.
4. `download_chunks` — Byte-range chunk tracking (`taskId`, `chunkIndex` composite PK, `ON DELETE CASCADE`).
5. `download_history` — Completed/finalized download history records (added in `MIGRATION_1_2`).
6. `proxies` — Telegram proxy and tunnel endpoint records with encrypted secrets, failover priority, and probe results.
7. `schedules` — Time-of-day windows, day-of-week bitmask, Wi-Fi/charging flags, concurrency & speed caps.
8. `logs` — Redacted structured diagnostic entries indexed by timestamp, severity, and tag.
9. `stats_daily` — Real daily bytes/completed/failed rollups.
10. `app_settings` — Typed key-value configuration persistence.
