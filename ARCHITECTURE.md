# Architecture — Conduit DM

## Modular Layer & Conceptual Module Mapping

Conduit DM keeps a single fast-building `:app` Gradle module optimized for AGP 9.1.1 built-in Kotlin and KSP, with strict internal package boundaries matching the planned multi-module architecture (zero empty placeholder modules):

| Conceptual Module | Package Boundary | Responsibility |
| --- | --- | --- |
| `app` | `com.example` | `ConduitApplication`, `AppContainer` DI root, `MainActivity`, adaptive navigation shell |
| `core` | `com.example.domain.*` | Domain models (`ProxyFailoverState`, `ProxyHealthEventModel`, `TwoStageProbeResult`, download/auth/proxy models), `ProxySelectorEngine`, `RotationPolicyEvaluator`, `ChunkPlanner`, `FairQueueScheduler`, `DuplicateDetector`, `ProxyConfigCodec`, `SingBoxConfigBuilder`, `RepositoryInterfaces`, `EngineContracts` (`DownloadFailoverGate`) |
| `core-database` | `com.example.data.local`, `com.example.data.repository` | Room `ConduitDatabase` (**v7** with `MIGRATION_1_2` through `MIGRATION_6_7`), 11 entities (`proxy_health_events` added in v7), reactive `Flow` DAOs, repository implementations |
| `core-network` | `com.example.engine`, `com.example.monitoring` | `TdlibEngineManager`, `TdlibRealTransport` (`org.drinkless.tdlib.Client` + TDLib proxy APIs), `SessionKeyManager`, `TelegramSessionReducer`, `TcpProxyProbe` (DNS + TCP timeout classification), `CompositeProxyEngine` (two-stage probe), `NetworkMonitor` |
| `proxy-tunnel-engine` | `com.example.engine.proxy` | `IntelligentProxyCoordinator` (health monitor, 7-step failover pipeline, `DownloadFailoverGate`, `ProxyRouteActivator`), `SingBoxTunnelEngine`, `ConduitVpnService` (`VpnService`, `libbox` `CommandServer`, `protect(fd)`), `VpnBuilderConfigurator`, `SubscriptionFetcher` (HTTPS-only), `QrCodeDecoder` |
| `download-engine` | `com.example.engine.download`, `com.example.service` | `ConduitDownloadEngine` (`failoverGate` hold/resume/error integration, fair age-boosted queue, global request cap, live speed/chunk controls), `TelegramFileGateway`, `TokenBucketRateLimiter`, `DynamicConcurrencyController`, `FileFinalizer`, `DownloadForegroundService`, `DownloadRecoveryWorker` |
| `core-storage` | `com.example.storage` | `StorageProvider`, `StorageMonitor`, `DownloadsExporter`, `FileActionsHelper` (`FileProvider` open/share, streaming SAF copy) |
| `core-security` | `com.example.security` | `SecretCipher`, Android Keystore AES-256-GCM `CredentialVault`, expanded `LogRedactor` |
| `core-logging` | `com.example.monitoring.ConduitLogger` | Automatically redacted asynchronous structured logger persisting to Room with retention trimming |
| `feature-dashboard` | `com.example.ui.screens.dashboard` | Active Telegram account status, live speed / queue status, live failover/tunnel status & rotation count, storage, network, vault health, engine readiness |
| `feature-downloads` | `com.example.ui.screens.downloads` | `AddTelegramDownloadDialog`, queue controls, category filter & reorder, duplicate warning, `DownloadDetailsSheet`, `ChunkProgressStrip` |
| `feature-accounts` | `com.example.ui.screens.accounts` | Encrypted API ID/Hash profiles, isolated multi-account cards, `TelegramAuthDialog` |
| `feature-proxies` | `com.example.ui.screens.proxies` | `IntelligentFailoverBanner` (phase pill, `TG OK`/`PROXY ONLY`, manual Rotate, strategy selector), Telegram proxies & embedded tunnels, `ProxyHealthHistoryDialog`, Add/Edit/Import/Export/TunnelNetwork dialogs |
| `feature-scheduler` | `com.example.ui.screens.scheduler` | Recurring/overnight windows, Wi-Fi/charging constraints, speed caps |
| `feature-files` | `com.example.ui.screens.files` | Searchable category/partial file browser, `FileProvider` Open & Share, orphaned `.part` cleanup, export to `Downloads/ConduitDM/` |
| `feature-statistics` | `com.example.ui.screens.statistics` | DB-derived download totals, smoothed RTT bars (`REACHABLE` + `TELEGRAM_VERIFIED`), proxy success rate / bytes / uptime metrics, proxy health & failure history |
| `feature-logs` | `com.example.ui.screens.logs` | Filterable, redacted diagnostic stream with clipboard snapshot export |
| `feature-settings` | `com.example.ui.screens.settings` | Theme, concurrency/speed/aging/duplicate controls, Intelligent Proxy & Failover policies, SAF folder pickers, `libbox` GPLv3 & retention diagnostics |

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

## Room Schema Overview (v7)

1. `api_profiles` — Reusable Telegram API ID & Keystore-encrypted API Hash metadata.
2. `accounts` — Multi-account isolation slots referencing `api_profiles(id)` (`ON DELETE SET NULL`), extended in `MIGRATION_2_3`.
3. `downloads` — Persistent tasks, status, priority, chunk limit, speed cap, retry counts, checksum; extended in `MIGRATION_3_4` and `MIGRATION_4_5`.
4. `download_chunks` — Byte-range chunk tracking (`taskId`, `chunkIndex` composite PK, `ON DELETE CASCADE`); extended in `MIGRATION_3_4`.
5. `download_history` — Completed/finalized download history records (added in `MIGRATION_1_2`).
6. `proxies` — Proxy/tunnel endpoint profiles with encrypted configs, Phase 5 columns (`MIGRATION_5_6`), and Phase 6 telemetry columns (`MIGRATION_6_7`: `totalConnections`, `successfulConnections`, `failedConnections`, `consecutiveTimeouts`, `averageLatencyMs`, `latencySamplesCount`, `totalTransferredBytes`, `totalUptimeMillis`, `lastConnectedAtMillis`, `lastFailureKind`).
7. `proxy_health_events` — Timestamped probe, failure, switch, rotation, and recovery audit log (`ON DELETE CASCADE` on `proxies(id)`, indexed on `proxyId` and `timestampMillis`; added in `MIGRATION_6_7`).
8. `schedules` — Time-of-day windows, day-of-week bitmask, Wi-Fi/charging flags, concurrency & speed caps.
9. `logs` — Redacted structured diagnostic entries indexed by timestamp, severity, and tag.
10. `stats_daily` — Real daily bytes/completed/failed rollups.
11. `app_settings` — Typed key-value configuration persistence (Download/Queue, SAF URIs, Tunnel DNS/IPv6/MTU, and Phase 6 failover/rotation policy keys).
