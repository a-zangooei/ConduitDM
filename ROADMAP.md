# Roadmap — Conduit DM

## Phase 1 — Foundation & UI Shell (Completed)
- Unique `applicationId`, custom adaptive launcher icon, bundled local Google Fonts.
- Modular 10-layer package structure and engine interface contracts.
- Room database v2 (10 entities, reactive DAOs, repositories, `MIGRATION_1_2`).
- Android Keystore AES-256-GCM `CredentialVault` and automatic `LogRedactor`.
- Real `StatFs` storage monitoring, `ConnectivityManager` state, app-scoped `FileManager`, and real TCP socket latency probing.
- Adaptive Material 3 UI shell covering all 9 sections (phone `NavigationBar` + overflow sheet; tablet `NavigationRail`).

## Phase 2 — Telegram Authentication & Account Management (Completed)
- Raised `minSdk` from `24` to `26` and linked prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost Software License 1.0) plus `com.google.zxing:core:3.5.4`.
- Implemented real TDLib session isolation (`noBackupFilesDir/tdlib/`), per-account random 32-byte DB keys wrapped by Android Keystore AES-256-GCM, and `SetLogVerbosityLevel(0)`.
- Implemented Phone login (country picker, dynamic delivery channel, resend timer, expired/invalid/rate-limit handling), 2FA password step, ZXing QR login, per-account Test DC toggle, multi-account switching, session restore, reconnect, and targeted logout.
- Exposed exact 7 observable connection states across Accounts and Dashboard; upgraded Room DB to **v3** (`MIGRATION_2_3`).

## Phase 3 — Foreground Download Engine & Scheduling (Next)
- Implement `ForegroundService` (`foregroundServiceType="dataSync"`) with Android 13+ notification controls.
- Bind real chunked `downloadFile` transfers, pause/resume/recovery after process death, SHA-256 integrity verification, speed throttling, and retry backoff.
- Schedule unattended download windows via `WorkManager`.
- Apply Telegram proxy routing (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) with automatic failover.

## Phase 4 — Embedded Tunnel Engine (`sing-box`)
- **Decision Gate:** Review **GNU GPLv3** compliance and ~20–40+ MB `libbox.aar` binary impact.
- Integrate `libbox.aar` with Android `VpnService` (TUN interface routing strictly for Conduit DM or user-selected scope).
- Enable full tunnel configuration import & live testing for VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard.
- Real-time tunnel health monitoring and failover switching.

## Phase 4 — Production Hardening & Release Testing
- Room schema migrations and `exportSchema = true` snapshot verification.
- R8/ProGuard shrinking rules for TDLib JNI bindings and full release build validation.
- Large-file interruption recovery tests, battery/Doze stress testing, and Robolectric UI/CUJ coverage.
