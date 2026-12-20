## What's New in Conduit DM

Conduit DM is an independent, local-first Telegram download manager for Android featuring multi-account TDLib isolation, coordinated chunked downloads, proxy and per-app VPN tunnel failover, scheduling automation, and redacted diagnostic monitoring:

- **Multi-Account TDLib Engine & Auth:** Phone number, QR code, and 2FA authentication with per-account Keystore-encrypted session databases stored under `noBackupFilesDir`.
- **Coordinated Multi-Part Download Engine:** Coalesced per-file TDLib streaming (`TdlibFileDownloadCoordinator`), aligned byte-range chunks, persistent fair age-boosted queue order, global and per-file speed limits, category subfolders, conservative duplicate detection, and local SHA-256 verification.
- **Embedded Proxy & Tunnel Engine + Failover:** Native Telegram proxies (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) and embedded `libbox` (`sing-box`) tunnels (`VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard`) via per-app `VpnService`, two-stage health checks, anti-flap scoring, and `DownloadFailoverGate` recovery preserving completed chunks.
- **Scheduling & Automation:** One-time, daily, weekly, and repeating schedules backed by deferrable `WorkManager`, reboot/timezone reconciliation, network/charging/Battery Saver/storage/daily-quota policies, automation rules, and execution history.
- **Material 3 UI, Logging & Monitoring:** Light/Dark/System themes with accent presets and dynamic color, real-time dashboard, transfer statistics with range bar charts, structured category logging with automatic secret redaction and `.log`/`.json` export, and granular notification controls.
- **Security & Release Integrity:** CI-driven versioning, R8 shrinking with JNI keep rules, hardened HTTPS subscription SSRF filtering, scrubbed tunnel error messages, and verified APK/AAB signatures.

### Release Artifacts (Install Guide)

Download only the package you need for your device:

- **`*-arm64-v8a.apk`:** Recommended smallest installer for modern 64-bit Android phones and tablets.
- **`*-armeabi-v7a.apk`:** Smaller installer for older 32-bit ARM devices.
- **`*-x86_64.apk` / `*-x86.apk`:** Installers for Android emulators and x86 ChromeOS devices.
- **`*-universal.apk`:** Universal installer bundling all four ABIs.
- **`*.aab`:** Signed Android App Bundle for store distribution.
- **`SHA256SUMS.txt` & `release-metadata.json`:** Checksums and signed build manifest.

### Requirements & Upgrade Notes

- **Minimum Android Version:** Android 8.0 (API 26) or higher.
- **Verification Scope:** Automated unit and Robolectric test suites run offline in CI; validate live Telegram login, R8 JNI runtime execution, VPN consent/routing, Doze/reboot schedules, and notifications on target hardware when upgrading or validating pre-releases.
- **Release Signing:** Official release artifacts are signed with Conduit DM's release signing key. Uninstall any debug build or build signed with a different key before installing.
- **License:** Distributed under the **GNU GPLv3** license.
