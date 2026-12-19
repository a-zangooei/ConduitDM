# Build Guide — Conduit DM

## Current Configuration

- **Language:** Kotlin 2.4.21
- **Android Gradle Plugin (AGP):** 9.1.1 (built-in Kotlin support)
- **UI Framework:** Jetpack Compose (BOM 2026.06.01) + Material 3
- **Annotation Processing:** KSP 2.3.14 (Room 2.7.0)
- **Native / Core Engines:** TDLib `1.8.72` (`io.github.tdlib-android:core:0.1.6`), ZXing `com.google.zxing:core:3.5.4`
- **SDK Targets:** `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`
- **Java Compatibility:** Java 11
- **Application ID:** `com.aistudio.conduitdm.kxvptr`
- **Namespace:** `com.example`

## Prerequisites

- JDK 17+ (managed by Gradle toolchain resolver)
- Android SDK with API 37 platform installed (`ANDROID_SDK_ROOT` configured)
- No Python, Go, Node.js, Termux, or local NDK compilation required (TDLib ships prebuilt 16 KB page-aligned native libraries across 4 ABIs).

## Build Commands

Run from repository root:

```bash
# Compile debug APK
./gradlew :app:assembleDebug

# Run local JVM unit tests
./gradlew :app:testDebugUnitTest
```

## Phase 2 / 3 Build Notes

- **Phase 2 (Active):** `io.github.tdlib-android:core:0.1.6` (`libtdjson.so` for `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) and `com.google.zxing:core:3.5.4` are integrated with `minSdk = 26` and ProGuard keep rules in `app/proguard-rules.pro`.
- **Phase 3 (sing-box `libbox.aar`):** Requires building `libbox.aar` externally via Go/gomobile or placing a verified artifact in `app/libs/`, plus Android App Bundle (AAB) ABI splits to minimize download size.
