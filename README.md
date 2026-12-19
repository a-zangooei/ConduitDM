# Conduit DM

**Independent Android Telegram Download Manager** built with Kotlin, Jetpack Compose, Material 3, Room, Android Keystore, TDLib, and WorkManager.

> **Current Phase:** Phase 3 — High-Performance Chunked Telegram Download Engine (`t.me` links + Saved Messages picker, aligned TDLib `offset`/`limit` chunks, positional `FileChannel` writes, `dataSync` Foreground Service, `WorkManager` recovery, Room DB v4, local SHA-256 verification, zero-permission `MediaStore` export).
>
> Embedded VPN tunnels (`sing-box`, **GNU GPLv3**) are **not yet integrated** (Phase 4 pending). Locally computed SHA-256 hashes are explicitly labeled as local because Telegram does not provide a source checksum. No mock logins, profiles, or transfers are ever fabricated.

## Key Capabilities (Phase 1 – Phase 3)

- **High-Performance Download Engine**: Aligned TDLib `offset`/`limit` chunk planning (4 KiB aligned, capped at `<= 1024` DB rows), positional `FileChannel` writes to `.part` files, global & dynamic per-file concurrency, `TokenBucketRateLimiter`, retry backoff, `StatFs` storage guards, pause/resume without re-downloading completed chunks, and restart recovery via `remoteFileId`.
- **Foreground Execution & Export**: `DownloadForegroundService` (`foregroundServiceType="dataSync"`) with live progress/speed notification & Pause All action, constrained `DownloadRecoveryWorker` (`WorkManager`), and zero-permission `MediaStore.Downloads` export on API 29+ (SAF `CreateDocument` fallback on API 26–28).
- **Real TDLib Multi-Account Authentication**: Phone login (country picker, dynamic delivery channel messaging, resend timer, expired/invalid/FLOOD_WAIT handling), 2FA password step, ZXing QR login, per-account Production/Test DC toggle, session restore, reconnect, and isolated logout.
- **Persistent Room Database (v4)**: 10 relational tables with explicit non-destructive migrations (`MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`).
- **Android Keystore Vault & Hardened Security**: `AES/GCM/NoPadding` encryption with random per-value IVs, per-account 32-byte wrapped TDLib DB keys, `noBackupFilesDir/tdlib/` isolation, `SetLogVerbosityLevel(0)`, `PathConfinement`, and automatic `LogRedactor`.
- **Real Telemetry & Diagnostics**: Live `StatFs` storage capacity, `ConnectivityManager` transport monitoring, real TCP socket RTT probing, and automatically redacted diagnostic logs.
- **Adaptive Material 3 UI**: Dual-mode Dark/Light/System themes with bundled `Space Grotesk`, `Inter`, and `JetBrains Mono` typography; `NavigationBar` + overflow sheet on phones and `NavigationRail` on tablets/foldables.

## Navigation Sections

1. Dashboard (active Telegram account, live aggregate download speed, storage, network, vault health, engine readiness)
2. Downloads (`t.me` Link / Saved Messages picker, filters/sorts, live speed & ETA, `ChunkProgressStrip`, Pause/Resume All, local SHA-256, export)
3. Telegram Accounts (encrypted API ID/Hash profiles, isolated TDLib sessions, Phone/2FA/QR login, Test DC toggle)
4. Proxies (Telegram proxies + tunnel profiles tab, URI import, failover priority, TCP probe)
5. Scheduler (recurring time windows, overnight support, Wi-Fi/charging constraints)
6. File Manager (app-scoped download directory browser, `PARTIAL` tag, export to `Downloads/ConduitDM/`, path-confined deletion)
7. Statistics (real DB-derived counters, download history & measured TCP RTT bars)
8. Logs (filterable, automatically redacted diagnostic log stream)
9. Settings (theme, concurrency/chunk/speed/retry defaults, retention, vault & license diagnostics)

## Documentation Index

- `ARCHITECTURE.md` — Layered design, Phase 3 ASCII engine flow diagram, engine evaluation matrix, Room v4 schema
- `ROADMAP.md` — Phased execution plan (Phase 1 – Phase 3 complete, Phase 4 pending)
- `CHANGELOG.md` — Version history
- `BUILD.md` — Build requirements, Gradle configuration, and SDK notes
- `TESTING.md` — Test suites (35/35 passing), offline 8 MiB benchmark, and live-test disclaimer
- `SECURITY.md` — Keystore encryption, `.part` atomic rename, honest SHA-256 disclosure, MediaStore export, FGS compliance
- `THIRD_PARTY_LICENSES.md` — Bundled and evaluated dependency licenses (TDLib Boost 1.0, WorkManager Apache 2.0, sing-box GPLv3)
- `DEVELOPMENT_STATUS.md` — Live phase progress, limitations, build/test status, and next tasks
