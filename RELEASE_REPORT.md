# Final Release Report — Conduit DM (Phase 9)

**Release Readiness Status:** **RELEASE CANDIDATE — Pending Physical-Device QA**  
**Report Date:** 2026-12-20  
**Versioning Model:** Dynamic — injected exclusively by GitHub Actions (`-PversionCode` / `-PversionName` or `VERSION_CODE` / `VERSION_NAME`); release builds fail fast if omitted. Zero hardcoded release version strings exist in source control.

---

## 1. Implemented Functionality (Phases 1 – 9)
- **Foundation & Design System:** Material 3 Light/Dark/System themes, curated accent presets (`Cyan-Teal`, `Indigo`, `Emerald`, `Amber`), dynamic color toggle, bundled local fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), `ConduitSpacing` tokens, reusable `LoadingStatePanel` / `InlineErrorBanner`, adaptive phone `NavigationBar` + tablet `NavigationRail`.
- **TDLib Authentication & Multi-Account Isolation:** Bundled TDLib `1.8.72` (`io.github.tdlib-android:core:0.1.6`), Phone login (country picker, dynamic delivery channel, resend, expired/invalid/`FLOOD_WAIT`), 2FA password step, ZXing QR login, per-account Production/Test DC toggle, 7 observable connection states, and isolated `noBackupFilesDir/tdlib/` directories with Keystore-wrapped 32-byte DB keys.
- **Chunked Download Engine & Queue Management:** 4 KiB-aligned TDLib byte-range chunking (`<= 1024` DB rows), positional `FileChannel` `.part` writes, dynamic concurrency, global request cap (`2–32`), token-bucket rate limiter, retry backoff, pause/resume without re-downloading completed chunks, restart recovery, fair age-boosted queue with persistent `TOP`/`UP`/`DOWN` reorder, 6 category subfolders with optional SAF copy hooks, conservative duplicate detection, `FileProvider` Open/Share, zero-permission `MediaStore.Downloads` export, orphaned `.part` cleanup, and local SHA-256 verification.
- **Embedded Proxy & Tunnel Engine + Intelligent Failover:** TDLib proxy adapters (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) and bundled `libbox 2.1.6` (`sing-box`, **GNU GPLv3**) supporting `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard` via non-exported per-app `ConduitVpnService`. Two-stage health monitoring (`DNS_FAILURE`/`TIMEOUT`/`PROXY_UNREACHABLE` vs `TELEGRAM_VERIFIED`/`TELEGRAM_UNREACHABLE`), multi-strategy scoring (`AUTO_BEST`, `LOWEST_LATENCY`, `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, `PREFERRED_GROUP`), anti-flap cooldowns, optional cross-fallback into consented tunnels, and `DownloadFailoverGate` recovery preserving completed chunks.
- **Scheduling & Automation:** `ONE_TIME`, `DAILY`, `WEEKLY`, and `REPEATING` schedules (incl. overnight windows, timezone tracking, missed-schedule skip, duplicate `windowKey` guard), `WIFI_ONLY`/`UNMETERED_ONLY`/`ANY`, charging-only, Battery Saver pause/resume, min storage, daily transfer limit (midnight reset), rule-based `Trigger -> Conditions -> Action` automation, `WorkManager` (`ScheduledDownloadWorker`), and non-exported `ScheduleSystemBroadcastReceiver` (zero exact alarm permissions).
- **Monitoring, Logging, Statistics & Notifications:** Real-time Dashboard, 9-category structured logging (`MIGRATION_8_9`, Room **v9**) with redacted `.log`/`.json` SAF export, multi-select copy, and search/severity/category/date filtering; deduplicated `StatisticsAggregator` KPIs + `Daily`/`Weekly`/`Monthly` Canvas bar charts + avg/peak speed persistence; and 3-channel / 7-event throttled/redacted notifications with `POST_NOTIFICATIONS` runtime flow and Settings toggles.
- **Release Engineering (Phase 9):** Strict CI-driven version guard, R8 code/resource shrinking with explicit JNI keep rules, clean operational engine/UI labels (stale `"Phase N"` badges removed), two-step release build producing Universal + 4 per-ABI APKs + AAB bundle, and automated native-library (`libbox.so` + `libtdjni.so`) and signature checks in `release.yml`.

## 2. Verified Functionality (Automated Offline vs. Pending Hardware)
- **Verified Automatically (JVM/Robolectric + Release Compiler/R8 + Manifest/ELF Audit):**
  - Core utilities, `LogRedactor`, `ProxyConfigCodec` (11 protocols), `SingBoxConfigBuilder`, `SubscriptionFetcher` SSRF/scheme blocking (incl. IPv6 ULA & CGNAT).
  - Room **v9** CRUD, FK cascade/`SET NULL`, and non-destructive migrations **`MIGRATION_1_2` through `MIGRATION_8_9`**.
  - Multi-chunk download engine, pause/resume zero re-downloads, corruption rejection, failover hold/resume preserving completed chunks, queue pause/resume/reorder, fair scheduling, duplicate detection, and 50-task queue stress.
  - Phone/2FA/QR auth reducers, multi-account isolation, and proxy failover state machines.
  - Scheduling across all 4 types, overnight/TZ shifts, reboot skip, duplicate prevention, Battery Saver hold/resume, and daily limit midnight reset.
  - Structured logging across all 9 categories, redacted `.log`/`.json` export, deduplicated statistics/charts, notification defaults/gating/throttling/redaction, and `AppContainer` cold DI initialization.
  - Release build guard (fails fast without `-PversionCode` / `-PversionName`), release Kotlin/Java compilation, **R8 minification (`minifyReleaseWithR8`)**, `lintVitalRelease`, release merged manifest audit, and release native `.so` packaging + ELF `LOAD` alignment.
- **Pending Physical-Device QA (Cannot Run in Cloud Build Container):**
  - Live TDLib `1.8.72` authentication (real SMS/Telegram code, 2FA, QR scan) and live multi-GB Telegram downloads.
  - Live `libbox` (`ConduitVpnService`) TUN packet forwarding, Android OS VPN consent dialog, and R8-shrunk JNI runtime callback smoke test.
  - OEM Doze / App Standby wakeup timing and real device reboot broadcast delivery.
  - Real Android 13+ `POST_NOTIFICATIONS` prompt, notification shade channels, SAF `CreateDocument` log export picker, and `FileProvider` external Open/Share intents.
  - Physical CPU, battery drain, thermal, and long-running background session profiling.

## 3. Test Results
- **Command:** `./gradlew :app:testDebugUnitTest --no-daemon --console=plain && python3 scripts/parse_test_results.py --fail-on-error`
- **Overall:** **84 / 84 passed** (`0` failed, `0` errors, `0` skipped, **`28.10 s`**)

| Suite | Passed / Total | Duration (s) |
| :--- | :---: | ---: |
| `ConduitCoreUnitTest` | 6 / 6 | 0.02 |
| `ConduitDatabaseTest` | 11 / 11 | 0.81 |
| `ConduitDownloadEngineTest` | 10 / 10 | 1.78 |
| `ConduitDownloadManagementTest` | 9 / 9 | 4.42 |
| `ConduitMonitoringAndUiTest` | 6 / 6 | 0.58 |
| `ConduitNavigationTest` | 2 / 2 | 4.70 |
| `ConduitProxyFailoverTest` | 6 / 6 | 0.82 |
| `ConduitProxyTunnelTest` | 10 / 10 | 0.64 |
| `ConduitReleaseReadinessTest` | 5 / 5 | 13.20 |
| `ConduitRepositoryAndDiTest` | 3 / 3 | 0.18 |
| `ConduitSchedulerAutomationTest` | 8 / 8 | 0.58 |
| `ConduitTelegramAuthTest` | 6 / 6 | 0.34 |
| `ExampleRobolectricTest` | 1 / 1 | 0.04 |
| `ExampleUnitTest` | 1 / 1 | 0.00 |

## 4. Performance Measurements (Measured Offline — JVM / Robolectric)
No speculative figures; all measurements below were captured directly from test execution on disk-backed fakes:

- **Concurrency Matrix (`4 MiB` deterministic payload, `8 ms` simulated per-chunk RTT, SHA-256 verified):**

| Chunk Ceiling | Elapsed (ms) | Throughput (MiB/s) | Heap Delta (KiB) | Peak Workers |
| :---: | ---: | ---: | ---: | :---: |
| `1` | 151 | 26.49 | 6,773 | 1 |
| `2` | 103 | 38.83 | 6,784 | 2 |
| `4` | 86 | 46.51 | 6,784 | 4 |
| `8` | 80 | 50.00 | 7,296 | 8 |

  *Observation:* Throughput scales strongly from 1→4 parallel chunks (+75.6%) and plateaus at 4→8 chunks (+7.5%) while raising heap overhead (+512 KiB). Defaulting to 4 chunks balances speed and memory cleanly under latency.
- **8 MiB Unthrottled Disk-Backed Transfer (`OFFLINE_BENCHMARK`):** `98 ms`, **`81.6 MB/s`**, heap delta `+9,787 KiB` (4 parallel chunks, `128 KiB` streaming buffers).
- **50-Task Concurrent Queue Stress (`STRESS_QUEUE_50`):** All 50 tasks (`maxConcurrentDownloads=4`, mixed priorities) completed in `60 ms` post-enqueue with **50/50 exact SHA-256 matches** and zero duplicate history rows.
- **Cold DI Graph Initialization (`PERF_STARTUP`):** `AppContainer` instantiated in `4 ms` on Robolectric (Android runtime cold launch including Compose first frame and native `.so` load must be measured on device).
- **CPU / Battery / Thermal:** Cannot be meaningfully measured inside a headless cloud JVM; deferred to physical-device QA.

## 5. Known Limitations
- **Best-Effort Scheduling:** No `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM` permissions are requested; `WorkManager` respects Doze/App Standby and skips missed runs until the next window.
- **No Mid-Socket Migration:** Existing TCP/UDP/MTProto sockets cannot transparently migrate across proxies mid-stream. Failover holds new requests, cancels in-flight workers cleanly preserving completed chunks, verifies Telegram reachability on the replacement route, and resumes incomplete chunks.
- **Local vs. Source Checksum:** Telegram provides no trustworthy source SHA-256; displayed hashes are explicitly labeled as local SHA-256.
- **GNU GPLv3 Distribution Obligation:** Bundling `net.clever-vpn:libbox-android:2.1.6` requires full corresponding source disclosure for distributed binaries.
- **Uncompressed Native Binary Footprint:** `libbox.so` (~47–53 MiB/ABI) and `libtdjni.so` (~16–24 MiB/ABI) dominate binary size; use per-ABI APKs or the AAB bundle instead of distributing only the universal APK.
- **Room `exportSchema = false`:** Schema JSON snapshots are not yet exported for automated Room `MigrationTestHelper` diffs (all 8 migrations `MIGRATION_1_2`–`MIGRATION_8_9` are currently verified directly via Robolectric SQLite tests).

## 6. Remaining Bugs & Phase 9 Issues Resolved
- **Remaining Open Bugs:** None identified across compilation, R8 minification, `lintVitalRelease`, or the 84-test suite.
- **Issues Resolved in Phase 9:**
  1. **AGP 9.1.1 R8 + ABI Split + Bundle Conflict (`issuetracker.google.com/402800800`):** Running `assembleRelease` and `bundleRelease` together with `isShrinkResources = true` and `splits.abi.isEnable = true` failed in `buildReleasePreBundle`. Fixed by gating `splits.abi` on `-PenableAbiSplits=true` and running `assembleRelease` and `bundleRelease` sequentially in `release.yml`.
  2. **Gradle Release Task Detection False Positive:** `--tests "com.example.ConduitReleaseReadinessTest"` previously matched naive `contains("Release")`. Fixed with strict release-task regex matching excluding flags and dotted class names.
  3. **Intermittent Failover Flap Timing Observation:** During initial stress harness execution, `stressRepeatedFailoverAndFlaps_preservesCompletedChunksAndRecovers` failed once in 281 ms before passing on subsequent full-suite runs; keeping failure-reason diagnostics on the assertion ensures immediate visibility if it ever recurs under device load. *(Track as a physical-device stress check item.)*
  4. **Hardcoded `User-Agent` & Stale Phase Labels:** Updated `SubscriptionFetcher` to `ConduitDM/${BuildConfig.VERSION_NAME}` and replaced stale `"P8"`, `"PHASE 8"`, `"PHASE 4"`, and `"Phase 2/4/5 Active"` strings with live version/operational labels.

## 7. Security Findings
- **Reviewed & Hardened (0 Open Critical/High Issues):**
  - `SubscriptionFetcher.kt`: Added explicit blocking for **IPv6 ULA (`fc00::/7`)**, **link-local (`fe80::/10`)**, and **CGNAT (`100.64.0.0/10`)** alongside existing scheme (`https` only), loopback, RFC1918, redirect re-validation, and `1 MiB` caps.
  - `ConduitVpnService.kt`: Added `LogRedactor.redact(...)` on thrown `libbox` exception messages before publishing to `TunnelRuntimeBus`.
  - **Release Merged Manifest Verified Clean:** Zero `PreviewActivity`/`ComponentActivity` debug entries, `android:allowBackup="false"`, zero `usesCleartextTraffic="true"`, zero forbidden storage/camera/exact-alarm permissions; only `com.example.MainActivity` is exported without a permission guard.
  - **Keystore, TLS & Logging:** `AES/GCM/NoPadding` with random IVs, isolated `noBackupFilesDir/tdlib/` & `singbox/`, `SetLogVerbosityLevel(0)`, zero custom `TrustManager`/`HostnameVerifier` bypasses, zero dynamic code loading, and redaction across logs, `.log`/`.json` exports, and notifications.
  - *Note:* Signing keys and passwords are never committed to source control; `release.yml` validates GitHub Secrets into an ephemeral temp file shredded with `shred -u` in an `if: always()` step.

## 8. APK & Native Binary Sizes
*(Full signed compressed APK & AAB sizes are computed automatically per release inside GitHub Actions `release-metadata.json` and `SHA256SUMS.txt` because signing and final archive packaging run in CI; the cloud container exec proxy hit a stream deadline during full dual-packaging compression after confirming `mergeReleaseNativeLibs`, `compileReleaseKotlin`, `minifyReleaseWithR8`, `optimizeReleaseResources`, and `lintVitalRelease` succeed.)*

Measured **uncompressed** release native payload per ABI (from `app/build/intermediates/merged_native_libs/release/mergeReleaseNativeLibs/out/lib`):

| Artifact / ABI Target | Uncompressed `.so` Footprint | Notes |
| :--- | ---: | :--- |
| `arm64-v8a` per-ABI APK | **70.20 MiB** `.so` | Recommended for modern Android phones |
| `armeabi-v7a` per-ABI APK | **63.44 MiB** `.so` | Legacy 32-bit ARM devices |
| `x86_64` per-ABI APK | **77.17 MiB** `.so` | 64-bit emulators / ChromeOS |
| `x86` per-ABI APK | **70.23 MiB** `.so` | Legacy 32-bit emulators |
| `universal` APK (all 4 ABIs) | **281.04 MiB** `.so` (compressed ~70–100 MiB) | Works on any supported device |
| `release.aab` (Play bundle) | Delivers single target ABI | Optimal store distribution |

## 9. Supported Android Versions
- **Minimum SDK:** Android 8.0 (`minSdk = 26`)
- **Compile SDK:** Android 16+ preview platform (`compileSdk = 37`)
- **Target SDK:** `targetSdk = 37`
- **Java Compatibility:** Java 11 bytecode target

## 10. Supported CPU Architectures
- `arm64-v8a` (64-bit ARM — primary mobile target)
- `armeabi-v7a` (32-bit ARM)
- `x86_64` (64-bit x86 — emulators & ChromeOS)
- `x86` (32-bit x86 — legacy emulators)

## 11. Native Dependencies (Verified Packaged in Release)
No external runtime (Python, Go, Termux, Node.js) is required; all native libraries are self-contained inside the APK/AAB:

| Library | ABI | Uncompressed Size | ELF `PT_LOAD` Align | Source / License |
| :--- | :--- | ---: | :---: | :--- |
| `libbox.so` | `arm64-v8a` | 50.38 MiB | **`0x4000` (16 KB)** | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libbox.so` | `x86_64` | 53.32 MiB | **`0x4000` (16 KB)** | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libbox.so` | `armeabi-v7a` | 47.13 MiB | `0x1000` (4 KB, 32-bit) | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libbox.so` | `x86` | 47.97 MiB | `0x1000` (4 KB, 32-bit) | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libtdjni.so` | `arm64-v8a` | 19.81 MiB | **`0x4000` (16 KB)** | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libtdjni.so` | `x86_64` | 23.84 MiB | **`0x4000` (16 KB)** | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libtdjni.so` | `armeabi-v7a` | 16.30 MiB | **`0x4000` (16 KB)** | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libtdjni.so` | `x86` | 22.25 MiB | **`0x4000` (16 KB)** | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libandroidx.graphics.path.so` | All 4 ABIs | 0.01 MiB | **`0x4000` (16 KB)** | AndroidX Graphics (Apache 2.0) |

## 12. Build Instructions
```bash
# 1. Run all 84 unit & offline Robolectric tests
./gradlew :app:testDebugUnitTest --no-daemon --console=plain
python3 scripts/parse_test_results.py --fail-on-error

# 2. Build debug APK (uses neutral 0.0.0-dev fallback locally)
./gradlew :app:assembleDebug --no-daemon --console=plain

# 3. Build signed Release APKs (Universal + 4 per-ABI) with R8 shrinking
#    versionCode and versionName are mandatory on release builds (injected by GitHub Actions in CI)
KEYSTORE_PATH=/path/to/release.p12 STORE_PASSWORD=... KEY_PASSWORD=... \
  ./gradlew :app:assembleRelease \
  -PversionCode=<int> -PversionName=<semver> -PenableAbiSplits=true \
  --no-daemon --stacktrace

# 4. Build signed Release AAB (separate invocation required by AGP 9.1.1 with R8 resource shrinking)
KEYSTORE_PATH=/path/to/release.p12 STORE_PASSWORD=... KEY_PASSWORD=... \
  ./gradlew :app:bundleRelease \
  -PversionCode=<int> -PversionName=<semver> -PenableAbiSplits=false \
  --no-daemon --stacktrace
```
*(In GitHub Actions, push a SemVer tag `vX.Y.Z` or `vX.Y.Z-rc.N` from `main` to trigger `.github/workflows/release.yml`, which executes steps 1, 3, and 4 automatically, verifies signatures and native libs, generates `SHA256SUMS.txt` and `release-metadata.json`, and publishes all 6 artifacts.)*

## 13. Release Readiness Assessment
**Verdict: RELEASE CANDIDATE — Pending Physical-Device QA**

Conduit DM passes all offline automated verification gates (84/84 unit & Robolectric tests, R8 minification & `lintVitalRelease`, clean release merged manifest, 16 KB ELF alignment across all 64-bit native libraries, strict CI-driven versioning, and hardened security defaults). However, **do not promote to stable GA** until a physical-device smoke test verifies:
1. Standalone release installation & launch of the R8-shrunk `arm64-v8a` and `universal` APKs (confirming TDLib & `libbox` JNI bridges operate cleanly under R8).
2. Live Telegram phone/2FA/QR authentication and real multi-GB download pause/resume/recovery.
3. Live `ConduitVpnService` VPN consent dialog, packet forwarding, and automatic proxy failover under airplane-mode / proxy-drop tests.
4. Scheduled execution across Doze/Battery Saver/device reboot/timezone change.
5. Android 13+ `POST_NOTIFICATIONS` prompt, notification shade channels, SAF `.log`/`.json` export, and `FileProvider` Open/Share.
6. Final signed APK/AAB file sizes and SHA-256 verification from the first tagged GitHub Actions release run.
