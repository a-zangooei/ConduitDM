# Architecture — Conduit DM

## Modular Layer & Conceptual Module Mapping

Conduit DM keeps a single fast-building `:app` Gradle module optimized for AGP 9.1.1 built-in Kotlin and KSP, with strict internal package boundaries matching the planned multi-module architecture (zero empty placeholder modules):

| Conceptual Module | Package Boundary | Responsibility |
| --- | --- | --- |
| `app` | `com.example` | `ConduitApplication`, `AppContainer` DI root, `MainActivity`, adaptive navigation shell |
| `core` | `com.example.domain.*` | Domain models (`AccentPreset`, `NotificationEventType`, `StatsRange`, `LogCategory`, `LogDateFilter`, `LogExportFormat`, `ScheduleType`, `AutomationRuleModel`, `SchedulerExecutionEventModel`, `ProxyFailoverState`, etc.), `LogFormatterAndFilter`, `StatisticsAggregator`, `ScheduleCalculator`, `ProxySelectorEngine`, `RotationPolicyEvaluator`, `ChunkPlanner`, `FairQueueScheduler`, `DuplicateDetector`, `ProxyConfigCodec`, `SingBoxConfigBuilder`, `RepositoryInterfaces`, `EngineContracts` |
| `core-database` | `com.example.data.local`, `com.example.data.repository` | Room `ConduitDatabase` (**v9** with `MIGRATION_1_2` through `MIGRATION_8_9`), 13 entities (structured `logs` + `index_logs_category` and `stats_daily` speed/duration columns added in v9), reactive `Flow` DAOs, repository implementations |
| `core-network` | `com.example.engine`, `com.example.monitoring` | `TdlibEngineManager`, `TdlibRealTransport`, `SessionKeyManager`, `TelegramSessionReducer`, `TcpProxyProbe`, `CompositeProxyEngine`, `NetworkMonitor`, `BatteryStatusMonitor` |
| `proxy-tunnel-engine` | `com.example.engine.proxy` | `IntelligentProxyCoordinator`, `SingBoxTunnelEngine`, `ConduitVpnService`, `VpnBuilderConfigurator`, `SubscriptionFetcher`, `QrCodeDecoder` |
| `download-engine` | `com.example.engine.download`, `com.example.engine.scheduler`, `com.example.service` | `ConduitDownloadEngine` (`failoverGate` + policy holds + speed sampling + event hooks), `DownloadAutomationCoordinator`, `ConduitNotificationCoordinator` (3 channels / 7 events / throttling / redaction), `TelegramFileGateway`, `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer`, `DownloadForegroundService`, `DownloadRecoveryWorker`, `ScheduledDownloadWorker`, `ScheduleSystemBroadcastReceiver` |
| `core-storage` | `com.example.storage` | `StorageProvider`, `StorageMonitor`, `DownloadsExporter`, `FileActionsHelper` (`FileProvider` open/share, streaming SAF copy) |
| `core-security` | `com.example.security` | `SecretCipher`, Android Keystore AES-256-GCM `CredentialVault`, expanded `LogRedactor` |
| `core-logging` | `com.example.monitoring.ConduitLogger` | Automatically redacted structured logger (9 categories, `component`, `event`, `errorCode`, `diagnosticContext`) persisting to Room with retention trimming |
| `feature-dashboard` | `com.example.ui.screens.dashboard` | Real-time active/queued/completed/failed counts, live & peak speed, deduplicated total/today data, active account/proxy, connection status, schedules, storage, vault health, quick actions, engine readiness |
| `feature-downloads` | `com.example.ui.screens.downloads` | `AddTelegramDownloadDialog`, queue controls, category filter & reorder, duplicate warning, `DownloadDetailsSheet`, `ChunkProgressStrip` |
| `feature-accounts` | `com.example.ui.screens.accounts` | Encrypted API ID/Hash profiles, isolated multi-account cards, `TelegramAuthDialog` |
| `feature-proxies` | `com.example.ui.screens.proxies` | `IntelligentFailoverBanner` (phase pill, `TG OK`/`PROXY ONLY`, manual Rotate, strategy selector), Telegram proxies & embedded tunnels, `ProxyHealthHistoryDialog`, Add/Edit/Import/Export/TunnelNetwork dialogs |
| `feature-scheduler` | `com.example.ui.screens.scheduler` | `Schedules` / `Rules` / `History` tabs, `ScheduleEditorDialog`, `AutomationRuleEditorDialog`, live next-run & device conditions |
| `feature-files` | `com.example.ui.screens.files` | Searchable category/partial file browser, `FileProvider` Open & Share, orphaned `.part` cleanup, export to `Downloads/ConduitDM/` |
| `feature-statistics` | `com.example.ui.screens.statistics` | Deduplicated KPIs via `StatisticsAggregator`, Daily/Weekly/Monthly Compose `Canvas` bar chart, average & peak speed, smoothed RTT bars, proxy reliability & health history, download history |
| `feature-logs` | `com.example.ui.screens.logs` | Structured search, severity/category/date filters (incl. custom `DateRangePicker`), multi-select clipboard copy, SAF `.log`/`.json` redacted export, clear confirmation |
| `feature-settings` | `com.example.ui.screens.settings` | Light/Dark/System theme, accent presets & dynamic color, **Notifications** (master + 7 event toggles + `POST_NOTIFICATIONS` flow), concurrency/speed/aging/duplicate controls, Intelligent Proxy & Failover policies, Download Policies & Automation, SAF folder pickers, `libbox` GPLv3 & DB v9 retention diagnostics |

## Phase 6 Intelligent Proxy Failover & Download Recovery Flow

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
        1. Set _isHolding = true (DownloadFailoverGate)
        2. ConduitDownloadEngine.holdForProxyFailover():
           - Pause active jobs ("Held for proxy failover: ...")
           - Cancel & join workers + gateway.cancelFileDownload()
           - Completed chunks (isComplete == true) stay untouched in Room & .part
        3. ProxySelectorEngine.selectCandidates():
           - Multi-sample confidence + EMA latency + Bayesian reliability
           - Scope: PREFER_TELEGRAM_ALLOW_FALLBACK / TELEGRAM_ONLY / UNIFIED_POOL
        4. Establish replacement proxy (or consented libbox tunnel if needed)
        5. Verify actual Telegram connectivity before declaring ACTIVE_VERIFIED
        6. Persist ProxyProfileEntity stats & ProxyHealthEventEntity audit row
        7. Release hold & resumeAfterProxyFailover() incomplete chunks ONLY
           (Existing TCP/MTProto sockets never migrate mid-stream)
```

## Room Schema Overview (v9)

1. `api_profiles` — Reusable Telegram API ID & Keystore-encrypted API Hash metadata.
2. `accounts` — Multi-account isolation slots referencing `api_profiles(id)` (`ON DELETE SET NULL`), extended in `MIGRATION_2_3`.
3. `downloads` — Persistent tasks, status, priority, chunk limit, speed cap, retry counts, checksum; extended in `MIGRATION_3_4` and `MIGRATION_4_5`.
4. `download_chunks` — Byte-range chunk tracking (`taskId`, `chunkIndex` composite PK, `ON DELETE CASCADE`); extended in `MIGRATION_3_4`.
5. `download_history` — Completed/finalized download history records (added in `MIGRATION_1_2`).
6. `proxies` — Proxy/tunnel endpoint profiles with encrypted configs, Phase 5 columns (`MIGRATION_5_6`), and Phase 6 telemetry columns (`MIGRATION_6_7`).
7. `proxy_health_events` — Timestamped probe, failure, switch, rotation, and recovery audit log (`ON DELETE CASCADE` on `proxies(id)`, added in `MIGRATION_6_7`).
8. `schedules` — One-time/daily/weekly/repeating schedules, timezone ID, network/charging/storage/daily-cap conditions, `nextRunAtMillis`, and `lastExecutedWindowKey` (extended in `MIGRATION_7_8`).
9. `automation_rules` — Rule-based `Trigger -> Conditions -> Action` automation definitions (`FK linkedScheduleId -> schedules(id) ON DELETE SET NULL`, added in `MIGRATION_7_8`).
10. `scheduler_execution_history` — Timestamped audit log of schedule runs, skipped conditions/missed windows, policy pauses, midnight resets, and rule actions (added in `MIGRATION_7_8`).
11. `logs` — Redacted structured diagnostic entries indexed by timestamp, severity, tag, and `category` (`index_logs_category`), with `component`, `event`, `errorCode`, and `diagnosticContext` added in `MIGRATION_8_9`.
12. `stats_daily` — Real daily bytes/completed/failed rollups plus `peakSpeedBps`, `avgSpeedSumBps`, `avgSpeedSamples`, and `totalTransferDurationMillis` added in `MIGRATION_8_9`.
13. `app_settings` — Typed key-value configuration persistence (Download/Queue, SAF URIs, Tunnel DNS/IPv6/MTU, Phase 6 failover/rotation policies, Phase 7 policy keys, and Phase 8 `accent_preset` + 8 notification event preference keys).
