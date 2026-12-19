# Conduit DM

**Independent Android Telegram Download Manager** built with Kotlin, Jetpack Compose, Material 3, Room, and Android Keystore.

> **Current Phase:** Phase 2 — Real Multi-Account Telegram Authentication via TDLib (`1.8.72`), Keystore-wrapped encrypted session databases, QR login (ZXing), Room DB v3, Adaptive 9-Screen UI Shell, Real Device Storage/Network Monitoring, and Real TCP Proxy Probing.
>
> Full chunked file downloads and embedded VPN tunnels (`sing-box`) are **not yet linked** and are explicitly marked in the UI. No mock logins, profiles, or transfers are ever fabricated.

## Key Capabilities (Phase 1 & Phase 2)

- **Real TDLib Multi-Account Authentication**: Phone login (country picker, dynamic delivery channel messaging, resend timer, expired/invalid/FLOOD_WAIT handling), 2FA password step, ZXing QR login, per-account Production/Test DC toggle, session restore, reconnect, and isolated logout.
- **Standalone Modular Architecture**: Clean boundaries across Presentation, Domain, Data, Engine Contracts, Security, Storage, Monitoring, and Logging.
- **Persistent Room Database (v3)**: 10 relational tables (`api_profiles`, `accounts`, `downloads`, `download_chunks`, `download_history`, `proxies`, `schedules`, `logs`, `stats_daily`, `app_settings`) with explicit `MIGRATION_1_2` and `MIGRATION_2_3`.
- **Android Keystore Vault**: Hardware/OS-backed `AES/GCM/NoPadding` encryption with random per-value IVs for API hashes, proxy passwords, MTProto secrets, and tunnel URIs.
- **Real Telemetry & Diagnostics**:
  - Live `StatFs` storage capacity and app-scoped managed download folder listing/deletion.
  - Real `ConnectivityManager` transport monitoring (Wi-Fi, Cellular, VPN, Metered, Offline).
  - Real TCP socket reachability and RTT latency probing on `Dispatchers.IO` for MTProto, SOCKS5, HTTP, and HTTPS endpoints.
  - Automatically redacted structured logging persisted to Room with retention limits and clipboard export.
- **Adaptive Material 3 UI**: Dual-mode Dark (slate-obsidian) and Light (alabaster) themes with bundled `Space Grotesk`, `Inter`, and `JetBrains Mono` typography; `NavigationBar` + overflow sheet on phones and `NavigationRail` on tablets/foldables.

## Navigation Sections

1. Dashboard
2. Downloads (persistent queue metadata, filters, sorting, priority & retry policies)
3. Telegram Accounts (encrypted API ID/Hash profiles, isolated TDLib sessions, Phone/2FA/QR login, Test DC toggle)
4. Proxies (Telegram proxies + tunnel profiles tab, URI import, failover priority, TCP probe)
5. Scheduler (recurring time windows, overnight support, Wi-Fi/charging constraints)
6. File Manager (app-scoped download directory browser & path-confined deletion)
7. Statistics (real DB-derived counters & measured TCP RTT bars)
8. Logs (filterable, automatically redacted diagnostic log stream)
9. Settings (theme, concurrency/chunk/speed/retry defaults, retention, vault & license diagnostics)

## Documentation Index

- `ARCHITECTURE.md` — Layered design, engine evaluation matrix, Room schema, and data flow
- `ROADMAP.md` — Phased execution plan (Phase 1 → Phase 4)
- `CHANGELOG.md` — Version history
- `BUILD.md` — Build requirements, Gradle configuration, and SDK notes
- `TESTING.md` — Unit test scope and execution instructions
- `SECURITY.md` — Keystore encryption, log redaction, backup exclusions, and TLS policy
- `THIRD_PARTY_LICENSES.md` — Bundled and evaluated dependency licenses (including TDLib Boost 1.0 & sing-box GPLv3)
- `DEVELOPMENT_STATUS.md` — Live phase progress, limitations, build/test status, and next tasks
