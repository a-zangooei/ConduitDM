## ✨ What's New in Conduit DM

This **Release Candidate (pending physical-device QA)** brings together **Phases 1 – 9**, delivering a multi-part Telegram download manager, embedded proxy/tunnel engine, intelligent failover, scheduling automation, structured monitoring, and R8-hardened multi-ABI release packaging:

- **Multi-Account TDLib Engine & Auth:** Phone, QR code, and 2FA authentication with per-account Keystore-encrypted session databases under `noBackupFilesDir`.
- **Multi-Part Download Engine & Queue Manager:** Aligned TDLib chunk transfers, persistent fair age-boosted queue order, global and per-file speed limits, category subfolders, duplicate detection, and local SHA-256 verification.
- **Embedded Proxy & Tunnel Engine + Intelligent Failover:** Direct Telegram proxies (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) and embedded `libbox` (`sing-box`) tunnel (`VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard`) via per-app `VpnService`, two-stage health checks, anti-flap scoring, and `DownloadFailoverGate` recovery preserving completed chunks.
- **Scheduling & Automation:** One-time, daily, weekly, and repeating schedules backed by deferrable `WorkManager`, reboot/timezone reconciliation, network/charging/Battery Saver/storage/daily-quota policies, automation rules, and execution history.
- **UI/UX, Logging & Monitoring:** Material 3 light/dark themes with accent presets and dynamic color, real-time dashboard, transfer statistics with range bar charts, structured category logging with automatic secret redaction and `.log`/`.json` export, and granular notification controls.
- **Release Hardening & Packaging:** CI-driven versioning (no hardcoded release versions), R8 shrinking with strict JNI keep rules, hardened HTTPS subscription SSRF filtering, and scrubbed tunnel error messages.

### Release Artifacts (Install Guide)

- **Universal APK (`*-universal.apk`):** Works on all supported Android ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).
- **Per-ABI APKs:** Smaller device-specific installers (`arm64-v8a` for most modern phones, `armeabi-v7a` for older 32-bit devices, `x86_64` / `x86` for emulators).
- **Android App Bundle (`*.aab`):** Signed bundle artifact for Play-style distribution.

### Requirements & Upgrade Notes

- **Minimum Android Version:** Android 8.0 (API 26) or higher.
- **Status:** Release Candidate — pending physical-device QA for live Telegram login, VPN/tunnel routing, Doze/reboot scheduling, and notification checks.
- **Release Signing:** Official release artifacts are signed with Conduit DM's release signing key. Uninstall any debug build or build signed with a different key before installing.
- **License:** Distributed under the **GNU GPLv3** license.
