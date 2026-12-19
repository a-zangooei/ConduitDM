# Build Guide — Conduit DM

## Current Configuration

- **Language:** Kotlin 2.4.21
- **Android Gradle Plugin (AGP):** 9.1.1 (built-in Kotlin support)
- **UI Framework:** Jetpack Compose (BOM 2026.06.01) + Material 3
- **Annotation Processing:** KSP 2.3.14 (Room 2.7.0)
- **SDK Targets:** `minSdk = 24`, `compileSdk = 37`, `targetSdk = 37`
- **Java Compatibility:** Java 11
- **Application ID:** `com.aistudio.conduitdm.kxvptr`
- **Namespace:** `com.example`

## Prerequisites

- JDK 17+ (managed by Gradle toolchain resolver)
- Android SDK with API 37 platform installed (`ANDROID_SDK_ROOT` configured)
- No Python, Go, Node.js, Termux, or NDK required for Phase 1.

## Build Commands

Run from repository root:

```bash
# Compile debug APK
./gradlew :app:assembleDebug

# Run local JVM unit tests
./gradlew :app:testDebugUnitTest
```

## Phase 2 / 3 Future Build Notes

- **Phase 2 (TDLib Maven AAR):** Adding `io.github.tdlib-android:core` requires bumping `minSdk` from `24` to `26` and keeping `org.drinkless.tdlib.**` classes in ProGuard/R8 rules.
- **Phase 3 (sing-box `libbox.aar`):** Requires building `libbox.aar` externally via Go/gomobile or placing a verified artifact in `app/libs/`, plus Android App Bundle (AAB) ABI splits to minimize download size.
