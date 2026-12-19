# Roadmap — Conduit DM

## Phase 1 — Foundation & UI Shell (Current)
- Unique `applicationId`, custom adaptive launcher icon, bundled local Google Fonts.
- Modular 10-layer package structure and engine interface contracts.
- Room database v1 (9 entities, reactive DAOs, repositories).
- Android Keystore AES-256-GCM `CredentialVault` and automatic `LogRedactor`.
- Real `StatFs` storage monitoring, `ConnectivityManager` state, app-scoped `FileManager`, and real TCP socket latency probing.
- Adaptive Material 3 UI shell covering all 9 sections (phone `NavigationBar` + overflow sheet; tablet `NavigationRail`).
- Unit tests and all 9 project documentation files.

## Phase 2 — Telegram Engine & Foreground Download Pipeline (Next)
- **Decision Gate:** Confirm raising `minSdk` from `24` to `26` for prebuilt `io.github.tdlib-android:core` + `ktx` (or evaluate custom NDK build).
- Implement real TDLib session isolation, phone/SMS code/QR/2FA authentication, account switching, and logout.
- Implement `ForegroundService` (`foregroundServiceType="dataSync"`) with Android 13+ notification controls.
- Bind real chunked `downloadFile` transfers, pause/resume/recovery after process death, SHA-256 integrity verification, speed throttling, and retry backoff.
- Schedule unattended download windows via `WorkManager`.
- Apply Telegram proxy routing (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) with automatic failover.

## Phase 3 — Embedded Tunnel Engine (`sing-box`)
- **Decision Gate:** Review **GNU GPLv3** compliance and ~20–40+ MB `libbox.aar` binary impact.
- Integrate `libbox.aar` with Android `VpnService` (TUN interface routing strictly for Conduit DM or user-selected scope).
- Enable full tunnel configuration import & live testing for VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard.
- Real-time tunnel health monitoring and failover switching.

## Phase 4 — Production Hardening & Release Testing
- Room schema migrations and `exportSchema = true` snapshot verification.
- R8/ProGuard shrinking rules for TDLib JNI bindings and full release build validation.
- Large-file interruption recovery tests, battery/Doze stress testing, and Robolectric UI/CUJ coverage.
