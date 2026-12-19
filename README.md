# Conduit DM

**Independent Android Telegram Download Manager** built with Kotlin, Jetpack Compose, Material 3, Room, Android Keystore, TDLib, and WorkManager.

> **Current Phase:** Phase 4 — Advanced Download Management (persistent fair age-boosted queue, global & per-task speed/chunk controls, 6 category subfolders + optional SAF copies, duplicate warning guard, `FileProvider` Open/Share, orphaned `.part` cleanup, and Room DB v5).
>
> Embedded VPN tunnels (`sing-box`, **GNU GPLv3**) are **not yet integrated** (Phase 5 pending). Locally computed SHA-256 hashes are explicitly labeled as local because Telegram does not provide a source checksum. No mock logins, profiles, or transfers are ever fabricated.

## Key Capabilities (Phase 1 – Phase 4)

- **Advanced Download Management**: Persistent queue order with `TOP` / `UP` / `DOWN` reordering, global Pause/Resume Queue, Retry Failed, Clear Done, age-boosted fair scheduling preventing low-priority starvation, global chunk request cap (`2–32`), explicit Unlimited Speed toggle, dual current/average speed telemetry, live per-task speed/chunk editing (`DownloadDetailsSheet`), and reliable duplicate detection (never matching by filename alone).
- **Categories, File Manager & Safe Sharing**: Automatic classification (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`) into app-scoped subfolders with optional persistable SAF copy folders (`OpenDocumentTree`), searchable/filterable File Manager, non-exported `FileProvider` Open & Share, zero-permission `MediaStore.Downloads` export (API 29+), and safe orphaned `.part` cleanup protecting resumable tasks.
- **High-Performance Download Engine**: Aligned TDLib `offset`/`limit` chunk planning (4 KiB aligned, capped at `<= 1024` DB rows), positional `FileChannel` writes to `.part` files, dynamic per-file concurrency, `TokenBucketRateLimiter`, retry backoff, `StatFs` storage guards, pause/resume without re-downloading completed chunks, and restart recovery via `remoteFileId`.
- **Foreground Execution & Recovery**: `DownloadForegroundService` (`foregroundServiceType="dataSync"`) with live progress/speed notification & Pause All action, and constrained `DownloadRecoveryWorker` (`WorkManager`).
- **Real TDLib Multi-Account Authentication**: Phone login (country picker, dynamic delivery channel messaging, resend timer, expired/invalid/FLOOD_WAIT handling), 2FA password step, ZXing QR login, per-account Production/Test DC toggle, session restore, reconnect, and isolated logout.
- **Persistent Room Database (v5)**: 10 relational tables with explicit non-destructive migrations (`MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, `MIGRATION_4_5`).
- **Android Keystore Vault & Hardened Security**: `AES/GCM/NoPadding` encryption with random per-value IVs, per-account 32-byte wrapped TDLib DB keys, `noBackupFilesDir/tdlib/` isolation, `SetLogVerbosityLevel(0)`, `PathConfinement`, and automatic `LogRedactor`.
- **Adaptive Material 3 UI**: Dual-mode Dark/Light/System themes with bundled `Space Grotesk`, `Inter`, and `JetBrains Mono` typography; `NavigationBar` + overflow sheet on phones and `NavigationRail` on tablets/foldables.

## Navigation Sections

1. Dashboard (active Telegram account, live speed / queue paused status, storage, network, vault health, engine readiness)
2. Downloads (`t.me` Link / Saved Messages picker, queue controls, reordering, status/category filters, duplicate warning dialog, `DownloadDetailsSheet`, `ChunkProgressStrip`)
3. Telegram Accounts (encrypted API ID/Hash profiles, isolated TDLib sessions, Phone/2FA/QR login, Test DC toggle)
4. Proxies (Telegram proxies + tunnel profiles tab, URI import, failover priority, TCP probe)
5. Scheduler (recurring time windows, overnight support, Wi-Fi/charging constraints)
6. File Manager (search, sort, category/partial filters, `FileProvider` Open/Share, file details, orphaned `.part` cleanup, export to `Downloads/ConduitDM/`, path-confined deletion)
7. Statistics (real DB-derived counters, download history & measured TCP RTT bars)
8. Logs (filterable, automatically redacted diagnostic log stream)
9. Settings (theme, global file/chunk/request caps, unlimited speed, priority aging, duplicate policy, category SAF copy folders, retention, vault & license diagnostics)

## Documentation Index

- `ARCHITECTURE.md` — Layered design, engine flow, Room v5 schema
- `ROADMAP.md` — Phased execution plan (Phase 1 – Phase 4 complete, Phase 5 pending)
- `CHANGELOG.md` — Version history
- `BUILD.md` — Build requirements, Gradle configuration, and SDK notes
- `TESTING.md` — Test suites (45/45 passing), offline 8 MiB benchmark, and live-test disclaimer
- `SECURITY.md` — Keystore encryption, `FileProvider`, honest SHA-256 & duplicate disclosures, MediaStore export, FGS compliance
- `THIRD_PARTY_LICENSES.md` — Bundled and evaluated dependency licenses (TDLib Boost 1.0, WorkManager Apache 2.0, sing-box GPLv3)
- `DEVELOPMENT_STATUS.md` — Live phase progress, limitations, build/test status, and next tasks
