# Build & Release Guide — Conduit DM

## Toolchain & Configuration

- **Language:** Kotlin `2.4.21`
- **Android Gradle Plugin (AGP):** `9.1.1` (built-in Kotlin support)
- **UI Framework:** Jetpack Compose (BOM `2026.06.01`) + Material 3
- **Annotation Processing:** KSP `2.3.14` (Room `2.7.0`, schema **v9**)
- **Background Work:** AndroidX WorkManager `2.10.0` (`androidx.work:work-runtime-ktx`)
- **Native / Core Engines:**
  - TDLib `1.8.72` (`io.github.tdlib-android:core:0.1.6`, Boost Software License 1.0)
  - `libbox` / `sing-box` (`net.clever-vpn:libbox-android:2.1.6`, **GNU GPLv3**, 0 transitive dependencies)
  - ZXing `com.google.zxing:core:3.5.4` (Apache 2.0)
- **SDK Targets:** `minSdk = 26` (Android 8.0), `compileSdk = 37`, `targetSdk = 37`
- **Java Compatibility:** Java 11 bytecode target
- **Application ID:** `com.aistudio.conduitdm.kxvptr`
- **Namespace:** `com.example`

## Prerequisites

- **JDK 17+** (CI workflows run Temurin JDK 21)
- **Android SDK** with API 37 platform installed (`ANDROID_SDK_ROOT` / `ANDROID_HOME` configured)
- **Python 3** (for CI/release verification scripts in `scripts/`)
- **No NDK or Go/C++ toolchain required:** TDLib (`io.github.tdlib-android:core:0.1.6`) and `libbox` (`net.clever-vpn:libbox-android:2.1.6`) bundle prebuilt native libraries across all four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).

## Native Binary Footprint (`mergeReleaseNativeLibs`)

| Library | ABI | Uncompressed Size | ELF `PT_LOAD` Align | Source / License |
| --- | --- | ---: | :---: | --- |
| `libbox.so` | `arm64-v8a` | `50.38 MiB` | `0x4000` (16 KB) | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libbox.so` | `x86_64` | `53.32 MiB` | `0x4000` (16 KB) | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libbox.so` | `armeabi-v7a` | `47.13 MiB` | `0x1000` (4 KB) | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libbox.so` | `x86` | `47.97 MiB` | `0x1000` (4 KB) | `net.clever-vpn:libbox-android:2.1.6` (GNU GPLv3) |
| `libtdjni.so` | `arm64-v8a` | `19.81 MiB` | `0x4000` (16 KB) | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libtdjni.so` | `x86_64` | `23.84 MiB` | `0x4000` (16 KB) | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libtdjni.so` | `armeabi-v7a` | `16.30 MiB` | `0x4000` (16 KB) | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libtdjni.so` | `x86` | `22.25 MiB` | `0x4000` (16 KB) | `io.github.tdlib-android:core:0.1.6` (Boost 1.0) |
| `libandroidx.graphics.path.so` | All 4 ABIs | `0.01 MiB` | `0x4000` (16 KB) | AndroidX Graphics (Apache 2.0) |

> **ABI Sizing Tip:** Because the Universal APK bundles all four ABIs, users on modern 64-bit phones should prefer the `arm64-v8a` per-ABI APK (or the AAB) for a much smaller download.

## Local Build & Test Commands

Run from the repository root (`touch .env` first if you do not have a local `.env` file yet, as the Secrets Gradle Plugin reads `.env` and `.env.example`):

```bash
# 1. Build a local debug APK (uses neutral 0.0.0-dev / versionCode 1 fallback)
./gradlew :app:assembleDebug

# 2. Run all 91 local JVM & Robolectric unit tests (uses Gradle-cached offline Robolectric SDK)
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace --console=plain
python3 scripts/parse_test_results.py --fail-on-error

# 3. Run Python release-verification unit tests
python3 -m unittest discover -s scripts -p "test_*.py" -v

# 4. Build signed Release APKs (Universal + 4 per-ABI splits)
#    Release tasks strictly require -PversionCode and -PversionName (or env vars).
KEYSTORE_PATH=/path/to/release.p12 STORE_PASSWORD=... KEY_PASSWORD=... \
  ./gradlew :app:assembleRelease \
  -PversionCode=<int> -PversionName=<semver> -PenableAbiSplits=true \
  --no-daemon --stacktrace

# 5. Build signed Release AAB (separate invocation required with R8 resource shrinking)
KEYSTORE_PATH=/path/to/release.p12 STORE_PASSWORD=... KEY_PASSWORD=... \
  ./gradlew :app:bundleRelease \
  -PversionCode=<int> -PversionName=<semver> -PenableAbiSplits=false \
  --no-daemon --stacktrace
```

### Gradle Build Notes

- **CI-Driven Versioning:** `app/build.gradle.kts` detects release tasks via strict regex matching and fails fast if `versionCode` or `versionName` is missing. Debug builds keep a neutral `0.0.0-dev` / `1` fallback unless overridden.
- **R8 & Resource Shrinking:** Release builds enable `isMinifyEnabled = true` and `isShrinkResources = true` with JNI/reflection keep rules in `app/proguard-rules.pro` (`org.drinkless.tdlib.**`, `io.nekohasekai.libbox.**`, `com.google.zxing.**`, Room, WorkManager, manifest components).
- **Split APK vs. AAB Separation:** `assembleRelease -PenableAbiSplits=true` and `bundleRelease -PenableAbiSplits=false` run in separate Gradle invocations to avoid an AGP 9.1.1 resource-shrinking conflict when ABI splits and App Bundle packaging share a build invocation.
- **Offline Robolectric SDK Resolution:** `app/build.gradle.kts` resolves `org.robolectric:android-all-instrumented:16-robolectric-13921718-i7` via `robolectricRuntimeDeps` -> `prepareRobolectricDependencies` so Gradle caches it cleanly across CI workflows and runs `Test` tasks offline (`-Drobolectric.offline=true`).

---

## GitHub Actions CI & Official Release Pipeline

- **CI Workflow (`.github/workflows/ci.yml`):** Runs unit/Robolectric tests, builds `ConduitDM-build-<run>-debug-<branch>-<sha>.apk`, uploads test reports and APK artifacts, and updates the rolling `debug-build` pre-release on pushes to `main`.
- **Official Release Workflow (`.github/workflows/release.yml`):** Triggered by pushing a SemVer tag (`vX.Y.Z` or `vX.Y.Z-rc.N`) on `main` (or via manual `workflow_dispatch`):
  1. Verifies the tag points to an ancestor of `origin/main`, derives `versionName` from the tag, and computes `versionCode` from commit count.
  2. Runs `:app:testDebugUnitTest` and `scripts/test_release_verify.py`.
  3. Restores the release keystore from GitHub Secrets into an ephemeral temp file (normalized to alias `upload` in memory/temp copy and shredded immediately via `shred -u` in an `if: always()` step).
  4. Runs `:app:assembleRelease -PenableAbiSplits=true` and `:app:bundleRelease -PenableAbiSplits=false`.
  5. Executes `scripts/release_verify.py` to validate:
     - All 5 APK variants exist, pass `apksigner verify`, reject Android Debug certificates, and share the exact same signing certificate SHA-256 fingerprint.
     - Universal APK packages both `libbox.so` and `libtdjni.so` across all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).
     - The AAB passes `jarsigner -verify`, extracts its certificate via `keytool -printcert -jarfile`, enforces strict manifest and `.SF` entry coverage across non-signature entries, rejects debug signing, and matches the APK certificate SHA-256 fingerprint verbatim.
  6. Publishes all 8 independent release assets (`ConduitDM-{TAG}-universal.apk`, `ConduitDM-{TAG}-arm64-v8a.apk`, `ConduitDM-{TAG}-armeabi-v7a.apk`, `ConduitDM-{TAG}-x86_64.apk`, `ConduitDM-{TAG}-x86.apk`, `ConduitDM-{TAG}.aab`, `SHA256SUMS.txt`, and `release-metadata.json`) via `softprops/action-gh-release`.

---

## Release Signing & GitHub Secrets Setup

### 1. Generate a Release Signing Keystore

Create a PKCS12 keystore (any valid key alias works, such as `upload`):

```bash
keytool -genkeypair -v -keystore release.p12 -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

> **Backup Warning:** Store `release.p12` and its passwords securely outside the repository. Losing your release signing key prevents existing users from installing direct upgrades over previously signed releases.

### 2. Encode as Base64 and Add GitHub Secrets

Encode your keystore without line breaks (`base64 -w 0 release.p12` on Linux) and add these repository secrets under **Settings -> Secrets and variables -> Actions**:

| Secret Name | Workflow | Requirement | Purpose |
| --- | --- | --- | --- |
| `DEBUG_KEYSTORE_BASE64` | `ci.yml` | Optional | Base64-encoded `debug.keystore` (`androiddebugkey` / `android`) so rolling debug builds keep a consistent signature; if omitted, CI generates a temporary keystore |
| `RELEASE_KEY_ALIAS` | `release.yml` | Required | Key alias inside the release keystore |
| `RELEASE_KEY_PASSWORD` | `release.yml` | Required | Password for the release signing key |
| `RELEASE_KEYSTORE_BASE64` | `release.yml` | Required | Base64-encoded `.p12` or `.jks` release keystore |
| `RELEASE_STORE_PASSWORD` | `release.yml` | Required | Password for the release keystore |

> **Signature Upgrade Note:** Debug builds and temporary CI builds use a debug certificate whose signature differs from an official release certificate. Uninstall any prior debug build before installing an official release APK.
