# Conduit DM

**Conduit DM** is an open-source, local-first Android download manager for Telegram, built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, **Android Keystore**, **WorkManager**, **TDLib**, and **sing-box (`libbox`)**.

It gives you a dedicated, multi-part download queue for Telegram files and channels with resumable chunk transfers, per-account credential isolation, intelligent proxy failover, optional per-app VPN tunneling, and policy-driven download scheduling—all without a developer backend, ads, or analytics.

> **Important Technical & License Disclosures**
> - **License:** Conduit DM is licensed under the **GNU General Public License v3.0** ([`LICENSE`](LICENSE)). It bundles `net.clever-vpn:libbox-android`, which is licensed under **GNU GPLv3**. See [Third-Party Licenses](docs/THIRD_PARTY_LICENSES.md) for full dependency obligations.
> - **Checksums:** Telegram does not publish source SHA-256 hashes for downloaded files. Checksums shown in the app are **local SHA-256** digests computed after exact byte-size and chunk-range verification.
> - **Scheduling & Failover Behavior:** Schedules run through Android `WorkManager` (best-effort; exact alarm permissions are never requested). Active TCP/MTProto sockets cannot transparently migrate mid-connection; during proxy failover, transfers pause cleanly while preserving completed chunks and automatically resume incomplete chunks once the replacement route verifies Telegram connectivity.

---

## Key Features

- **Multi-Account TDLib Integration**
  - Supply your own Telegram `API ID` and `API Hash` via reusable credential profiles (never hardcoded in source code).
  - Sign in via phone number (with country catalog, dynamic delivery-channel hints, resend cooldowns, and `FLOOD_WAIT` handling), 2FA cloud password, or ZXing QR code login, with an optional per-account Test DC toggle.
  - Each account uses an isolated `noBackupFilesDir/tdlib/` directory encrypted with a dedicated 32-byte key wrapped by Android Keystore (`AES/GCM/NoPadding`).
- **Coordinated Multi-Part Download Engine**
  - Resolves `t.me` message links and lets you pick media directly from Saved Messages.
  - Splits files into 4 KiB-aligned chunks (`ChunkPlanner`), coordinates a single coalesced `DownloadFile` stream per TDLib `fileId` via `TdlibFileDownloadCoordinator` (`UpdateFile` streaming + lease-counted ownership), writes positionally to `.part` files via `FileChannel`, and keeps independent files concurrent.
  - Preserves completed chunks across pause, app restarts, and proxy switches, then runs zero-gap, exact-size, and `128 KiB` streaming local SHA-256 checks before atomic finalization.
- **Fair Queue Management & File Organization**
  - Persistent queue order (`TOP`, `UP`, `DOWN`), Pause/Resume Queue, Retry Failed, Clear Done, age-boosted fair scheduling (`FairQueueScheduler`), global in-flight chunk request caps (`2–32`), and global/per-task bandwidth limits.
  - Automatically classifies completed downloads into category subfolders (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`), detects duplicates conservatively (never by filename alone), supports optional Storage Access Framework (SAF) copy folders, shares/opens files via non-exported `FileProvider`, and exports to `Downloads/ConduitDM/` via `MediaStore.Downloads` (API 29+) or SAF (API 26–28).
- **Direct Telegram Proxies & Per-App VPN Tunnels**
  - Supports native TDLib proxies (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) and an embedded `libbox` (`sing-box`) tunnel (`VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard`) inside a non-exported per-app `VpnService` (`ConduitVpnService`) scoped to Conduit DM traffic only by default.
  - Includes two-stage health checks separating proxy/DNS reachability from real Telegram connectivity, multi-strategy route selection (`AUTO_BEST`, `LOWEST_LATENCY`, `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, `PREFERRED_GROUP`), anti-flap cooldowns, QR import via Android Photo Picker, and hardened HTTPS-only subscription fetching.
- **Scheduling, Automation & Monitoring**
  - One-time, daily, weekly, and repeating download schedules (supporting overnight windows, timezone changes, and missed-window skipping) plus `Trigger -> Conditions -> Action` automation rules for Wi-Fi/unmetered network, charging, Battery Saver, minimum storage, and daily transfer limits.
  - Real-time Dashboard, deduplicated Statistics (`Daily` / `Weekly` / `Monthly` Compose `Canvas` charts + speed metrics), 9-category structured Logs with redacted `.log`/`.json` SAF export, and granular notification event toggles (`POST_NOTIFICATIONS` on Android 13+).
- **Adaptive Material 3 Interface**
  - Light, Dark, and System themes, curated accent presets (`Cyan-Teal`, `Indigo`, `Emerald`, `Amber`), Material You dynamic color toggle, bundled typography (`Space Grotesk`, `Inter`, `JetBrains Mono`), bottom navigation with overflow sheet on phones, and `NavigationRail` on tablets/foldables.

---

## Architecture & Technology Stack

Conduit DM uses a clean single-module (`:app`) Gradle setup with strict package boundaries separating UI, domain models/rules, Room persistence, TDLib session/transfer coordination, proxy/tunnel routing, scheduling workers, and Keystore security.

- **UI:** Jetpack Compose (BOM `2026.06.01`), Material 3, Navigation Compose (`2.8.9`)
- **Language & Async:** Kotlin (`2.4.21`), Kotlin Coroutines & `StateFlow`
- **Persistence:** AndroidX Room (`2.7.0`, schema **v9**, 13 tables, migrations `1->9`) via KSP (`2.3.14`)
- **Background Execution:** AndroidX WorkManager (`2.10.0`) + `DownloadForegroundService` (`dataSync`) + `ConduitVpnService` (`specialUse`)
- **Core Engines:** TDLib `1.8.72` (`io.github.tdlib-android:core:0.1.6`), `sing-box` `libbox` (`net.clever-vpn:libbox-android:2.1.6`), ZXing (`com.google.zxing:core:3.5.4`)

See [Architecture Guide](docs/ARCHITECTURE.md) for package diagrams, `TdlibFileDownloadCoordinator` streaming flow, failover recovery steps, and the full Room v9 schema.

---

## Supported Android Versions & Requirements

- **Minimum OS:** Android 8.0 (`minSdk = 26`)
- **Target / Compile SDK:** `targetSdk = 37` / `compileSdk = 37`
- **Supported CPU Architectures:** `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`
- **Telegram Credentials:** A personal Telegram `API ID` and `API Hash` from [my.telegram.org](https://my.telegram.org) (supplied by you inside the app)

---

## Installation

Official GitHub Releases publish independent downloadable binaries so you only download the build suited to your device:

- **`ConduitDM-<tag>-arm64-v8a.apk`** — Recommended smallest installer for modern 64-bit Android phones and tablets
- **`ConduitDM-<tag>-armeabi-v7a.apk`** — For older 32-bit ARM devices
- **`ConduitDM-<tag>-x86_64.apk` / `ConduitDM-<tag>-x86.apk`** — For Android emulators and x86 ChromeOS/tablet environments
- **`ConduitDM-<tag>-universal.apk`** — Single installer containing all four ABIs
- **`ConduitDM-<tag>.aab`** — Signed Android App Bundle for store distribution
- **`SHA256SUMS.txt` & `release-metadata.json`** — Verification checksums and release manifest

### Verifying & Installing

1. Download the matching APK and `SHA256SUMS.txt` from the repository's **Releases** page on GitHub.
2. Verify the checksum locally before installing:
   ```bash
   sha256sum -c SHA256SUMS.txt --ignore-missing
   ```
3. **Important Signature Note:** Official releases are signed with the release signing certificate, whereas CI rolling debug builds and local developer builds use a debug certificate. **Uninstall any debug build** before installing an official release APK (and vice versa), as Android blocks mismatched-signature updates.

---

## Quick Start Guide

### 1. Configure Telegram API Credentials
1. Sign in at [my.telegram.org](https://my.telegram.org) and open **API development tools** to obtain your numeric **API ID** and 32-character hex **API Hash**.
2. Open Conduit DM -> **Accounts** -> **API Credential Profiles** -> **Add**.
3. Enter a profile name, your `API ID`, and your `API Hash`. Credentials are encrypted immediately using Android Keystore and are never written to logs.

### 2. Sign In to Your Telegram Account
1. In **Accounts**, add an account slot linked to your API profile (enable **Test DC** only if you intentionally use Telegram's test environment).
2. Authenticate using either:
   - **Phone Number:** Choose your country code, request the verification code (delivered in an existing Telegram app session or SMS as reported by Telegram), enter any 2FA cloud password if prompted.
   - **QR Code:** Generate a scannable `tg://login` QR code and scan it from Telegram **Settings -> Devices -> Link Desktop Device**.

### 3. Queue & Manage Downloads
1. Open **Downloads** and tap **Add** (`+`).
2. Paste a `t.me` message link or browse **Saved Messages**, set priority (`Low`, `Normal`, `High`), per-task chunk ceiling, and speed limit, then enqueue.
3. Monitor per-chunk progress in `DownloadDetailsSheet`, pause/resume/reorder tasks without losing completed chunks, or open **Files** to open, share, clean orphaned `.part` files, or export completed files to `Downloads/ConduitDM/`.

### 4. Proxies vs. Embedded VPN Tunnels

Conduit DM supports two distinct transport modes in the **Proxies** screen:

| Mode | Protocols | How It Works | Routing Scope |
| --- | --- | --- | --- |
| **Telegram Proxy** | `MTProto`, `SOCKS5`, `HTTP`, `HTTPS` | Handled natively inside TDLib (`TestProxy` / `EnableProxy`). No Android VPN permission needed. | Only TDLib Telegram connections inside Conduit DM |
| **Embedded VPN Tunnel** | `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard` | Runs bundled `libbox` (`sing-box`) inside Android `VpnService` (`ConduitVpnService`). Requires one-time OS VPN consent. | Scoped to **Conduit DM traffic only** by default (`addAllowedApplication`); optionally configurable in **Proxies** / **Settings** |

- **Two-Stage Health & Failover:** Enable **Automatic proxy failover** in **Settings** to let Conduit DM separate proxy/DNS reachability failures from Telegram reachability failures, score candidates with multi-sample reliability and latency history, switch routes safely with anti-flap cooldowns, and resume incomplete download chunks automatically.

---

## Security & Privacy Overview

- **Local-First & Zero Telemetry:** No developer backend, analytics SDKs, or ad frameworks.
- **Hardware-Backed Encryption:** API hashes, proxy passwords, tunnel profiles, subscription URLs, and per-account 32-byte TDLib database keys are encrypted via Android Keystore (`AES/GCM/NoPadding`).
- **Automatic Redaction:** `LogRedactor` scrubs API hashes, secrets, passwords, tokens, auth codes, encryption keys, phone numbers, and URI credentials before storing logs, posting notifications, or exporting `.log`/`.json` files.
- **Backup Exclusion & Least-Privilege Permissions:** `android:allowBackup="false"`, explicit backup exclusion rules, SSRF-hardened HTTPS subscription fetching (blocking private/loopback/CGNAT/ULA ranges), zero broad storage permissions, zero `CAMERA` permission (uses Android Photo Picker for QR codes), and zero exact alarm permissions.

Read [`SECURITY.md`](SECURITY.md) and [`PRIVACY.md`](PRIVACY.md) for full details.

---

## Developer Build & Testing

### Prerequisites
- JDK 17+ (CI uses Temurin JDK 21)
- Android SDK with platform API 37 configured (`ANDROID_HOME` / `ANDROID_SDK_ROOT`)
- Python 3 (for release verification and JUnit report scripts)

### Common Commands

```bash
# Ensure local Secrets Gradle Plugin placeholder file exists
touch .env

# Build local debug APK (uses neutral 0.0.0-dev local fallback)
./gradlew :app:assembleDebug

# Run all 91 Android JVM & offline Robolectric tests
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace --console=plain
python3 scripts/parse_test_results.py --fail-on-error

# Run Python release verification script tests (7 tests)
python3 -m unittest discover -s scripts -p "test_*.py" -v
```

> **Verification Scope:** The automated test suite thoroughly validates download chunk coordination, Room migrations, scheduling/automation, proxy/tunnel config parsing, SSRF guards, log redaction, and failover state machines offline. Live TDLib network handshakes, R8-shrunk JNI runtime execution, Android OS VPN consent dialogs, Doze/reboot behavior, and runtime permission prompts must be verified on a physical Android device or emulator.

For signed release commands, R8/ABI split configuration, native `.so` footprints, and GitHub Actions signing secrets setup, see [Build & Release Guide](docs/BUILD.md) and [Testing Guide](docs/TESTING.md).

---

## Documentation Index

- [Architecture Guide](docs/ARCHITECTURE.md) — Layer boundaries, `TdlibFileDownloadCoordinator`, failover flow, and Room v9 schema
- [Build & Release Guide](docs/BUILD.md) — Toolchain versions, local & CI signing setup, R8 packaging, and native sizes
- [Testing & Verification Guide](docs/TESTING.md) — Automated suites (`91` Android + `7` Python tests), offline benchmarks, and device QA checklist
- [Third-Party Licenses](docs/THIRD_PARTY_LICENSES.md) — Bundled libraries, fonts, and GNU GPLv3 obligations
- [Security Policy](SECURITY.md) — Keystore vault, log redaction, SSRF guards, `VpnService` scoping, and manifest security
- [Privacy Policy](PRIVACY.md) — On-device data lifecycle, network destinations, and permission rationale
- [Changelog](CHANGELOG.md) — Versioned release history

---

## Contributing & Releases

1. Fork the repository and create a topic branch from `main`.
2. Ensure all Android unit/Robolectric tests and Python release-script tests pass locally before opening a pull request.
3. Official releases are built and published automatically from signed `v*` SemVer tags on `main` via `.github/workflows/release.yml` (producing all five APK variants, the signed AAB, `SHA256SUMS.txt`, and `release-metadata.json`). See [Build & Release Guide](docs/BUILD.md) for required repository secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`, and optional `DEBUG_KEYSTORE_BASE64`).

---

## License

Conduit DM is free software licensed under the **GNU General Public License v3.0 (GPLv3)**. See [`LICENSE`](LICENSE) and [Third-Party Licenses](docs/THIRD_PARTY_LICENSES.md).
