# Architecture — Conduit DM

## Modular Layer & Conceptual Module Mapping

Conduit DM keeps a single fast-building `:app` Gradle module optimized for AGP 9.1.1 built-in Kotlin and KSP, with strict internal package boundaries matching the planned multi-module architecture (zero empty placeholder modules):

| Conceptual Module | Package Boundary | Responsibility |
| --- | --- | --- |
| `app` | `com.example` | `ConduitApplication`, `AppContainer` DI root, `MainActivity`, adaptive navigation shell |
| `core` | `com.example.domain.*` | Domain models (`TelegramAuthModels`, `DownloadEngineModels`, `DownloadManagementModels`), `AppConfig`, `ErrorHandler`/`AppError`, `RepositoryInterfaces`, `EngineContracts`, `ChunkPlanner`, `DownloadCategoryResolver`, `DuplicateDetector`, `FairQueueScheduler`, `CountryCodeCatalog`, `TelegramErrorParser`, `QrMatrixEncoder` |
| `core-database` | `com.example.data.local`, `com.example.data.repository` | Room `ConduitDatabase` (**v5** with `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, `MIGRATION_4_5`), 10 entities, reactive `Flow` DAOs, repository implementations |
| `core-network` | `com.example.engine`, `com.example.monitoring` | `TdlibEngineManager`, `TdlibRealTransport` (`org.drinkless.tdlib.Client`), `SessionKeyManager`, `TelegramSessionReducer`, `TcpProxyProbe`, `NetworkMonitor` |
| `download-engine` | `com.example.engine.download`, `com.example.service` | `ConduitDownloadEngine` (fair age-boosted queue, global request cap, live per-task speed/chunk controls), `TelegramFileGateway`, `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer`, `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker` (`WorkManager`) |
| `core-storage` | `com.example.storage` | `StorageProvider`, `StorageMonitor` (`StatFs`, app-scoped category folders, `PathConfinement`, safe orphaned `.part` cleanup), `DownloadsExporter` (`MediaStore.Downloads` API 29+ / SAF fallback API 26–28), `FileActionsHelper` (`FileProvider` open/share, streaming SAF copy) |
| `core-security` | `com.example.security` | `SecretCipher`, Android Keystore AES-256-GCM `CredentialVault`, expanded `LogRedactor` |
| `core-logging` | `com.example.monitoring.ConduitLogger` | Automatically redacted asynchronous structured logger persisting to Room with retention trimming |
| `feature-dashboard` | `com.example.ui.screens.dashboard` | Active Telegram account status (7 connection states), live aggregate download speed / queue paused status, storage, network, vault health, engine readiness |
| `feature-downloads` | `com.example.ui.screens.downloads` | `AddTelegramDownloadDialog`, queue controls (Pause/Resume Queue, Retry Failed, Clear Done), category filter & queue order sort, persistent reordering (Top/Up/Down), duplicate warning dialog, `DownloadDetailsSheet` (live speed/chunk controls, dual speed, local SHA-256), `ChunkProgressStrip` |
| `feature-accounts` | `com.example.ui.screens.accounts` | Encrypted API ID/Hash profiles, isolated multi-account cards, `TelegramAuthDialog` (phone/dynamic delivery/resend/2FA/ZXing QR/Test DC toggle) |
| `feature-proxies` | `com.example.ui.screens.proxies` | Telegram proxies (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`), tunnel profiles tab, URI import, failover priority, TCP probe |
| `feature-scheduler` | `com.example.ui.screens.scheduler` | Recurring/overnight windows, Wi-Fi/charging constraints, speed caps |
| `feature-files` | `com.example.ui.screens.files` | Searchable category/partial file browser, `FileProvider` Open & Share, file details sheet (local SHA-256), safe orphaned `.part` cleanup, zero-permission export to `Downloads/ConduitDM/`, path-confined deletion |
| `feature-statistics` | `com.example.ui.screens.statistics` | DB-derived totals, measured TCP RTT chart, download history records |
| `feature-logs` | `com.example.ui.screens.logs` | Filterable, redacted diagnostic stream with clipboard snapshot export |
| `feature-settings` | `com.example.ui.screens.settings` | Theme, global file/chunk/request caps, unlimited speed toggle, priority aging boost, duplicate detection policy + SHA-256 match toggle, category SAF copy folder pickers, retention, vault & license diagnostics |

## Phase 3 Download Engine & Recovery Flow

```text
  [t.me Link / Saved Messages]
               |
               v
    +-----------------------+     Room DB (v4)
    | DownloadsViewModel    |---> downloads + download_chunks
    +-----------------------+     (remoteFileId, offset/end, writtenBytes, retryCount)
               |
               v
    +------------------------------------------------------------+
    | ConduitDownloadEngine (UI-independent, Dispatchers.IO)     |
    |  - Global file Semaphore (settings.maxConcurrentDownloads) |
    |  - Priority dispatch (CRITICAL > HIGH > NORMAL > LOW)      |
    |  - Per-file chunk Semaphore + DynamicConcurrencyController |
    |  - TokenBucketRateLimiter (dynamic global byte/s cap)      |
    |  - StatFs safety headroom check before transfer            |
    |  - Chunk retry backoff (FIXED / LINEAR / EXPONENTIAL)      |
    |  - Throttled 350 ms Room & StateFlow progress flushes      |
    +------------------------------------------------------------+
       |                          |                        |
       v                          v                        v
  TelegramFileGateway     FileChannel positional    DownloadForegroundService
  (TdlibEngineManager)    writes to <name>.part     (dataSync + Pause All)
   - GetRemoteFile        128 KiB bounded buffer    & DownloadRecoveryWorker
   - DownloadFile(sync)          |                  (WorkManager constraints)
   - ReadFilePart -> Data        v
                          FileFinalizer
                           - Zero-gap/overlap check
                           - Exact byte-size check
                           - Local SHA-256 (128 KiB)
                           - Atomic move .part -> final
                                 |
                                 v
                          DownloadsExporter
                           - API 29+: MediaStore.Downloads (IS_PENDING)
                           - API 26–28: SAF CreateDocument picker
```

## Engine Evaluation Summary

### Telegram Engine (Phase 2 & Phase 3)

| Option | Status / Compatibility | Size | License | Assessment |
| --- | --- | --- | --- | --- |
| **`io.github.tdlib-android:core:0.1.6`** | Prebuilt Maven Central AAR (TDLib `1.8.72`), 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`), 16 KB page-aligned, **`minSdk 26`** | ~38.9 MB universal AAR (smaller via AAB ABI splits) | Boost Software License 1.0 | **Active** — auth (`Client`/`TdApi`) + aligned `DownloadFile`/`ReadFilePart` (`TdApi.Data`) transfers |
| **`kotlin-telegram/ktproto`** | Pure Kotlin/JVM | Small | MIT | Experimental/WIP; lacks production CDN redirects and hardened session management |

### Embedded Tunnel Engine (Future Gate — Pending)

| Option | Protocol Coverage | Size | License | Assessment |
| --- | --- | --- | --- | --- |
| **`sing-box` (`libbox.aar`)** | VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, WireGuard | ~20–40+ MB compressed | **GNU GPLv3** (strong copyleft) | Requires public source-code disclosure review and Android `VpnService` integration before implementation |

## Room Schema Overview (v5)

1. `api_profiles` — Reusable Telegram API ID & Keystore-encrypted API Hash metadata.
2. `accounts` — Multi-account isolation slots referencing `api_profiles(id)` (`ON DELETE SET NULL`), extended in `MIGRATION_2_3` with `dbKeyEncrypted`, `useTestDc`, `telegramUserId`, `displayName`, `username`, `lastConnectionState`, `lastConnectedAtMillis`.
3. `downloads` — Persistent tasks, status, priority, chunk limit, speed cap, retry counts, checksum; extended in `MIGRATION_3_4` with `chatId`, `messageId`, `telegramFileId`, `remoteFileId`, `uniqueFileId`, `tempRelativePath`, `bytesPerSecond`, `integrityNote`; extended in `MIGRATION_4_5` with `averageBytesPerSecond`, `queueOrder`, `category`, `queuedAtMillis`, `startedAtMillis`, `exportedSafUri` (backfilling `queueOrder = id` and `queuedAtMillis = createdAtMillis`).
4. `download_chunks` — Byte-range chunk tracking (`taskId`, `chunkIndex` composite PK, `ON DELETE CASCADE`); extended in `MIGRATION_3_4` with `retryCount`, `lastError`, `updatedAtMillis`.
5. `download_history` — Completed/finalized download history records (added in `MIGRATION_1_2`).
6. `proxies` — Telegram proxy and tunnel endpoint records with encrypted secrets, failover priority, and probe results.
7. `schedules` — Time-of-day windows, day-of-week bitmask, Wi-Fi/charging flags, concurrency & speed caps.
8. `logs` — Redacted structured diagnostic entries indexed by timestamp, severity, and tag.
9. `stats_daily` — Real daily bytes/completed/failed rollups.
10. `app_settings` — Typed key-value configuration persistence (incl. `global_max_chunk_requests`, `duplicate_policy`, `duplicate_use_content_hash`, `priority_aging_minutes`, `queue_paused`, and `saf_tree_<CATEGORY>`).
