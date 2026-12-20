# Architecture — Conduit DM

## Package Boundaries & Layer Overview

Conduit DM uses a single fast-building `:app` Gradle module configured for AGP 9.1.1 built-in Kotlin and KSP, organized into strict internal package boundaries across presentation, domain, data, engines, security, storage, monitoring, and background services:

| Layer | Package | Responsibility |
| --- | --- | --- |
| Application & Shell | `com.example` | `ConduitApplication`, `AppContainer` dependency graph root, `MainActivity`, adaptive Material 3 navigation shell (`NavigationBar` + overflow sheet on phones; `NavigationRail` on tablets/foldables) |
| Domain | `com.example.domain.*` | Pure Kotlin models (`TelegramAuthModels`, `DownloadTaskModel`, `ProxyProfileModel`, `ProxyFailoverState`, `ScheduleRuleModel`, `AutomationRuleModel`, `LogCategory`, `NotificationEventType`, `AccentPreset`), business rules (`ChunkPlanner`, `FairQueueScheduler`, `DuplicateDetector`, `ScheduleCalculator`, `ProxySelectorEngine`, `RotationPolicyEvaluator`, `StatisticsAggregator`, `LogFormatterAndFilter`, `ProxyConfigCodec`, `SingBoxConfigBuilder`), typed `ErrorHandler` / `AppError`, and engine/repository contracts |
| Persistence | `com.example.data.local`, `com.example.data.repository` | Room `ConduitDatabase` (**v9** with `MIGRATION_1_2` through `MIGRATION_8_9`), 13 relational entities, reactive `Flow` DAOs, and repository implementations |
| Telegram & Network Probing | `com.example.engine`, `com.example.monitoring` | `TdlibEngineManager`, `TdlibRealTransport`, `TdlibFileDownloadCoordinator`, `SessionKeyManager`, `TelegramSessionReducer`, `TcpProxyProbe`, `CompositeProxyEngine`, `NetworkMonitor`, `BatteryStatusMonitor` |
| Proxy & Tunnel Engine | `com.example.engine.proxy` | `IntelligentProxyCoordinator`, `SingBoxTunnelEngine`, `ConduitVpnService`, `VpnBuilderConfigurator`, `SubscriptionFetcher`, `QrCodeDecoder` |
| Download, Scheduling & Notifications | `com.example.engine.download`, `com.example.engine.scheduler`, `com.example.service` | `ConduitDownloadEngine`, `TelegramFileGateway`, `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer`, `DownloadAutomationCoordinator`, `ConduitNotificationCoordinator`, `DownloadForegroundService`, `DownloadRecoveryWorker`, `ScheduledDownloadWorker`, `ScheduleSystemBroadcastReceiver` |
| Storage & Sharing | `com.example.storage` | `StorageProvider`, `StorageMonitor`, `DownloadsExporter` (`MediaStore.Downloads` on API 29+, SAF fallback on API 26–28), `FileActionsHelper` (`FileProvider` open/share, streaming SAF copy) |
| Security | `com.example.security` | `SecretCipher`, Android Keystore `AES/GCM/NoPadding` `CredentialVault`, `PathConfinement`, and automatic `LogRedactor` |
| Diagnostics | `com.example.monitoring.ConduitLogger` | Automatically redacted structured logger (9 categories with `component`, `event`, `errorCode`, `diagnosticContext`) persisted to Room with retention trimming |
| Feature UI | `com.example.ui.screens.*` | Reactive Compose screens and ViewModels for Dashboard, Downloads, Accounts, Proxies, Scheduler, Files, Statistics, Logs, and Settings |

---

## Per-File TDLib Download Coordination

TDLib permits only one active `DownloadFile` operation per TDLib `fileId` within a session; issuing overlapping `DownloadFile` requests with different offsets/limits on the same `fileId` causes TDLib to cancel earlier operations with `"Canceled by another downloadFile request"`.

`TdlibFileDownloadCoordinator` isolates concurrency at the `fileId` boundary while keeping separate files fully concurrent:

```text
  Download Task A (fileId=42) ──┐
                                ├──▶ TdlibFileDownloadCoordinator (fileId=42)
  Download Task B (fileId=42) ──┘       │
                                        ├─ 1. Lease-counted ownership (ownerId per task)
                                        ├─ 2. Single coalesced DownloadFile(synchronous=false)
                                        ├─ 3. Streams UpdateFile snapshots to RangeWaiters
                                        ├─ 4. Chunk workers read bounded slices via ReadFilePart
                                        └─ 5. Issues CancelDownloadFile/DeleteFile only on last lease release

  Download Task C (fileId=99) ──────▶ Independent coordinator entry (zero global serialization)
```

Key properties of the transfer pipeline:

- **Aligned Chunk Planning (`ChunkPlanner`):** Plans 4 KiB-aligned byte ranges (`256 KiB` / `512 KiB` / `1 MiB`+, capped at `<= 1024` SQLite chunk rows for multi-GB files).
- **Positional `.part` Writes & Finalization (`FileFinalizer`):** Workers write verified byte ranges positionally via `FileChannel.write(buf, offset)` into temporary `.part` files inside app-scoped category folders (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`). Once zero-gap/overlap and exact byte-size checks pass, `FileFinalizer` computes a streaming `128 KiB` **local SHA-256** and atomically moves `.part` to its final path.
- **Fair Scheduling & Rate Control:** `FairQueueScheduler` applies configurable priority aging to prevent starvation of lower-priority queued items; `TokenBucketRateLimiter` and `DynamicConcurrencyController` enforce global and per-task bandwidth and chunk limits; `DownloadForegroundService` (`dataSync`) and `DownloadRecoveryWorker` (`WorkManager`) coordinate active transfers and interrupted queue recovery.

---

## Intelligent Proxy Failover & Download Recovery

Conduit DM distinguishes network/proxy transport reachability from actual Telegram connectivity before declaring a route healthy or triggering failover:

```text
  [Active Proxy / Tunnel] ---> Transfer Error / Health Tick (Two-Stage Probe)
                                    |
        +---------------------------+---------------------------+
        | Stage 1: DNS / Socket     | Stage 2: Telegram Check   |
        | (DNS_FAILURE, TIMEOUT,    | (PingProxy / TestProxy -> |
        |  PROXY_UNREACHABLE)       |  TELEGRAM_UNREACHABLE)    |
        +---------------------------+---------------------------+
                                    |
                         RotationPolicyEvaluator
                 (failure / timeout threshold / cooldown)
                                    |
                                    v
        1. Hold new chunk dispatches (DownloadFailoverGate)
        2. ConduitDownloadEngine.holdForProxyFailover():
           - Pause active jobs cleanly ("Held for proxy failover: ...")
           - Cancel & join workers and release task leases safely
           - Completed chunks (isComplete == true) stay intact in Room & .part
        3. ProxySelectorEngine.selectCandidates():
           - Multi-sample confidence + EMA latency + Bayesian reliability
           - Scope: PREFER_TELEGRAM_ALLOW_FALLBACK / TELEGRAM_ONLY / UNIFIED_POOL
        4. Establish replacement Telegram proxy (or consented libbox tunnel if enabled)
        5. Verify live Telegram connectivity before marking ACTIVE_VERIFIED
        6. Persist ProxyProfileEntity telemetry & ProxyHealthEventEntity audit row
        7. Release hold & resumeAfterProxyFailover() incomplete chunks only
           (Active TCP/MTProto sockets never migrate mid-stream)
```

---

## Embedded Tunnel Routing (`ConduitVpnService`)

- **Direct Telegram Proxies:** `MTProto`, `SOCKS5`, `HTTP`, and `HTTPS` proxies are tested and applied directly through TDLib's native proxy APIs (`AddProxy`, `EditProxy`, `EnableProxy`, `DisableProxy`, `RemoveProxy`, `TestProxy`, `PingProxy`).
- **Embedded VPN Tunnel:** `SingBoxTunnelEngine` and `ConduitVpnService` bundle `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core, GNU GPLv3) to support `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard`.
- **Per-App Isolation by Default:** `VpnBuilderConfigurator` restricts VPN capture to Conduit DM via `VpnService.Builder.addAllowedApplication(packageName)` unless the user explicitly enables whole-device routing, protects outbound sockets via `VpnService.protect(fd)` to prevent routing loops, and supports dual-stack IPv4/IPv6 with configurable DNS and MTU.

---

## Room Schema Overview (v9)

`ConduitDatabase` persists 13 tables with explicit non-destructive migrations (`MIGRATION_1_2` through `MIGRATION_8_9`):

1. `api_profiles` — Reusable Telegram API ID and Android Keystore-encrypted API Hash metadata.
2. `accounts` — Isolated multi-account TDLib slots referencing `api_profiles(id)` (`ON DELETE SET NULL`), wrapped 32-byte DB keys, Test DC preference, and connection state snapshots.
3. `downloads` — Persistent queue items, status, priority, queue order, category, chunk ceiling, speed cap, retry counts, local SHA-256 checksum, and optional SAF export URI.
4. `download_chunks` — Byte-range chunk progress (`taskId`, `chunkIndex` composite PK, `ON DELETE CASCADE`).
5. `download_history` — Finalized download completion records.
6. `proxies` — Encrypted Telegram proxy and `libbox` tunnel profiles with health, latency, reliability, and transfer counters.
7. `proxy_health_events` — Timestamped probe, failure, switch, rotation, and recovery audit log (`ON DELETE CASCADE` on `proxies(id)`).
8. `schedules` — One-time, daily, weekly, and repeating download schedules, timezone ID, network/charging/storage/daily-cap policies, `nextRunAtMillis`, and `lastExecutedWindowKey`.
9. `automation_rules` — `Trigger -> Conditions -> Action` automation rules (`linkedScheduleId -> schedules(id) ON DELETE SET NULL`).
10. `scheduler_execution_history` — Timestamped audit log of schedule executions, skipped conditions/missed windows, policy holds, midnight quota resets, and rule actions.
11. `logs` — Automatically redacted structured diagnostic entries indexed by timestamp, severity, tag, and `category` (`index_logs_category`), with `component`, `event`, `errorCode`, and `diagnosticContext`.
12. `stats_daily` — Daily transferred bytes, completion/failure rollups, `peakSpeedBps`, `avgSpeedSumBps`, `avgSpeedSamples`, and `totalTransferDurationMillis`.
13. `app_settings` — Typed key-value storage for download/queue defaults, category SAF folder URIs, tunnel DNS/IPv6/MTU settings, proxy failover/rotation policies, scheduling policies, theme/accent presets, and per-event notification toggles.
