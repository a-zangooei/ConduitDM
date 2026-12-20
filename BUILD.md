# Build Guide — Conduit DM

## Current Configuration

- **Language:** Kotlin 2.4.21
- **Android Gradle Plugin (AGP):** 9.1.1 (built-in Kotlin support)
- **UI Framework:** Jetpack Compose (BOM 2026.06.01) + Material 3
- **Annotation Processing:** KSP 2.3.14 (Room **2.7.0**, schema **v9**)
- **Background Recovery:** AndroidX WorkManager `2.10.0` (`androidx.work:work-runtime-ktx`)
- **Native / Core Engines:**
  - TDLib `1.8.72` (`io.github.tdlib-android:core:0.1.6`, Boost Software License 1.0)
  - **`libbox` / `sing-box`** (`net.clever-vpn:libbox-android:2.1.6`, **GNU GPLv3**, 0 transitive deps, `minSdkVersion="23"`)
  - ZXing `com.google.zxing:core:3.5.4` (Apache 2.0)
- **SDK Targets:** `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`
- **Java Compatibility:** Java 11
- **Application ID:** `com.aistudio.conduitdm.kxvptr`
- **Namespace:** `com.example`

## Prerequisites

- JDK 17+ (managed by Gradle toolchain resolver)
- Android SDK with API 37 platform installed (`ANDROID_SDK_ROOT` configured)
- No Python, Go, Node.js, Termux, or local NDK compilation required (both TDLib and `libbox` ship prebuilt **16 KB page-aligned** native libraries across 4 ABIs: `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`).

## Binary Size Impact (`libbox-android:2.1.6`)

- The universal `net.clever-vpn:libbox-android:2.1.6` AAR is **~72 MB** (`~50–56 MB` `.so` per ABI uncompressed inside the AAR).
- All `LOAD` segments on `arm64-v8a` and `x86_64` were verified aligned to **`0x4000` (16 KB)** for Android 15/16+ page-size compliance.
- **Release Optimization Note:** For store distribution, build an **Android App Bundle (AAB)** (`./gradlew :app:bundleRelease`) so Play serves only the target device's ABI instead of all 4 ABIs in a single universal APK.

## Build Commands

Run from repository root:

```bash
# Compile debug APK
./gradlew :app:assembleDebug

# Run local JVM / Robolectric unit tests (uses Gradle-cached SDK 36 offline dir)
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace --console=plain
```

> **CI / Offline Robolectric Resolution:** `app/build.gradle.kts` resolves `org.robolectric:android-all-instrumented:16-robolectric-13921718-i7` through Gradle (`robolectricRuntimeDeps` → `prepareRobolectricDependencies`) so `actions/setup-java@v6` (`cache: gradle`) caches the Robolectric SDK JAR automatically across both `.github/workflows/ci.yml` and `.github/workflows/release.yml`, and `Test` tasks execute offline (`-Drobolectric.offline=true`).

## Phase Notes

- **Phase 2 (Active):** `io.github.tdlib-android:core:0.1.6` (`libtdjson.so` / `libtdjni.so` for 4 ABIs) and `com.google.zxing:core:3.5.4` are integrated with `minSdk = 26` and ProGuard keep rules in `app/proguard-rules.pro`.
- **Phase 3 (Active):** `androidx.work:work-runtime-ktx:2.10.0` powers constrained `DownloadRecoveryWorker` reconciliation. `DownloadForegroundService` is declared with `android:foregroundServiceType="dataSync"`. `ReadFilePart` uses TDLib `1.8.72` signature `(fileId: Int, offset: Long, count: Long) -> TdApi.Data`.
- **Phase 4 (Active):** Non-exported `androidx.core.content.FileProvider` (`res/xml/file_paths.xml`), Room `MIGRATION_4_5` (v5), and SAF `OpenDocumentTree` persistable copy hooks.
- **Phase 5 (Active):** Added `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3), non-exported `ConduitVpnService` (`BIND_VPN_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`), Room `MIGRATION_5_6` (v6), `ProxyConfigCodec`, `SingBoxConfigBuilder`, `SubscriptionFetcher`, `QrCodeDecoder` (Photo Picker), and TDLib proxy adapters (`AddProxy`/`EditProxy`/`EnableProxy`/`DisableProxy`/`RemoveProxy`/`TestProxy`/`PingProxy`). Fork-specific CRM/provider APIs inside `libbox-android` are strictly never called.
- **Phase 6 (Active):** Added `IntelligentProxyCoordinator`, `ProxySelectorEngine`, `RotationPolicyEvaluator`, `DownloadFailoverGate` recovery integration, and Room `MIGRATION_6_7` (v7).
- **Phase 7 (Active):** Added `ScheduleCalculator`, `DownloadAutomationCoordinator`, `BatteryStatusMonitor`, `ScheduledDownloadWorker` (`WorkManager`), non-exported `ScheduleSystemBroadcastReceiver` (`RECEIVE_BOOT_COMPLETED`, zero exact alarm permissions), and Room `MIGRATION_7_8` (v8).
- **Phase 8 (Active):** Added curated accent presets + dynamic color (`Theme.kt`), `ConduitNotificationCoordinator` (3 channels / 7 events / `POST_NOTIFICATIONS` runtime flow), `LogFormatterAndFilter` (`.log`/`.json` SAF export), `StatisticsAggregator` (deduplicated KPIs & Daily/Weekly/Monthly Canvas bar charts), and Room `MIGRATION_8_9` (v9).

## CI & Release Signing Secrets (GitHub Actions)

Configure the following repository secrets under **Settings → Secrets and variables → Actions**:

| Secret Name | Workflow | Requirement | Purpose |
| --- | --- | --- | --- |
| `DEBUG_KEYSTORE_BASE64` | `ci.yml` | Optional | Base64-encoded `debug.keystore` (`androiddebugkey` / `android`) so rolling debug pre-releases preserve upgrade signatures; if omitted, CI generates an ephemeral debug keystore |
| `RELEASE_KEY_ALIAS` | `release.yml` | Required | Key alias inside the release keystore (automatically normalized inside CI's ephemeral copy for full compatibility with `app/build.gradle.kts`) |
| `RELEASE_KEY_PASSWORD` | `release.yml` | Required | Password for the release signing key alias |
| `RELEASE_KEYSTORE_BASE64` | `release.yml` | Required | Base64-encoded `.p12` / `.jks` release keystore |
| `RELEASE_STORE_PASSWORD` | `release.yml` | Required | Password for the release keystore |
