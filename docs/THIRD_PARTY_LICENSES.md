# Third-Party Licenses — Conduit DM

Conduit DM itself is licensed under the **GNU General Public License v3.0** (`LICENSE`). Below are the bundled libraries, fonts, and test dependencies included in the repository and build configuration.

## Bundled Runtime Dependencies

| Library / Asset | License | Purpose |
| --- | --- | --- |
| Kotlin Standard Library & Coroutines (`1.10.2`) | Apache License 2.0 | Language runtime & structured concurrency |
| AndroidX Core KTX (`1.18.0`), Activity (`1.10.1`), Lifecycle (`2.8.7`), Navigation (`2.8.9`) | Apache License 2.0 | Android framework & lifecycle integration |
| Jetpack Compose (BOM `2026.06.01`) & Material 3 | Apache License 2.0 | Declarative UI & Material Design 3 components |
| Material Icons Core / Extended | Apache License 2.0 | Vector iconography |
| AndroidX Room (`2.7.0`, runtime, ktx, compiler via KSP `2.3.14`) | Apache License 2.0 | Local SQLite persistence (schema **v9**) |
| AndroidX WorkManager (`work-runtime-ktx:2.10.0`) | Apache License 2.0 | Constrained background recovery & best-effort scheduling |
| `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`) | **Boost Software License 1.0** | Native multi-account MTProto client (`libtdjni.so`, 4 ABIs, 16 KB aligned, `minSdk 26`) |
| `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core) | **GNU GPLv3 (strong copyleft)** | Embedded native tunnel engine for VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard (`libbox.so`, 4 ABIs; `0x4000` 16 KB aligned on `arm64-v8a` & `x86_64`, `0x1000` on 32-bit, `minSdk 23+`, 0 transitive deps) |
| `com.google.zxing:core:3.5.4` | Apache License 2.0 | Pure-JVM QR code matrix generation (login) and decoding (Photo Picker proxy import) |
| Space Grotesk (bundled `.ttf`) | SIL Open Font License 1.1 | Display & header typography |
| Inter (bundled `.ttf`) | SIL Open Font License 1.1 | Body & UI typography |
| JetBrains Mono (bundled `.ttf`) | SIL Open Font License 1.1 | Tabular numeric & log typography |

## Test Dependencies (Not Bundled in Release APK/AAB)

| Library | License | Purpose |
| --- | --- | --- |
| JUnit 4 (`4.13.2`) | Eclipse Public License 1.0 | JVM unit testing |
| Kotlinx Coroutines Test (`1.10.2`) | Apache License 2.0 | Deterministic coroutine testing |
| AndroidX Test (`core 1.6.1`, `ext:junit 1.3.0`, `runner 1.6.2`) & Compose UI Test | Apache License 2.0 | Robolectric / Compose test harnesses |
| Robolectric (`4.16.1` + `android-all-instrumented`) | MIT / Apache 2.0 (AOSP) | Fast local Android JVM testing (Gradle-cached offline SDK 36) |

## GNU GPLv3 Distribution Notice (`libbox-android`)

Conduit DM bundles `net.clever-vpn:libbox-android:2.1.6` (based on `SagerNet/sing-box`, licensed under **GNU General Public License v3.0**). Because GPLv3 is a strong copyleft license, distributing compiled APKs or AABs of this application requires making the complete corresponding source code—including build scripts and any modifications—available under GNU GPLv3 terms. This license notice is also surfaced inside the app's **Settings** screen.
