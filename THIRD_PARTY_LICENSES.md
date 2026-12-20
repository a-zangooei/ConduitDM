# Third-Party Licenses — Conduit DM

## Bundled Dependencies (Phase 1 – Phase 9)

| Library / Asset | License | Purpose |
| --- | --- | --- |
| Kotlin Standard Library & Coroutines (`1.10.2`) | Apache License 2.0 | Language runtime & async concurrency |
| AndroidX Core KTX (`1.18.0`), Activity (`1.10.1`), Lifecycle (`2.8.7`), Navigation (`2.8.9`) | Apache License 2.0 | Android framework & lifecycle integration |
| Jetpack Compose (BOM `2026.06.01`) & Material 3 | Apache License 2.0 | Declarative UI & Material Design 3 |
| AndroidX Room (`2.7.0`, runtime, ktx, compiler via KSP `2.3.14`) | Apache License 2.0 | Local SQLite persistence (schema **v9**) |
| AndroidX WorkManager (`work-runtime-ktx:2.10.0`) | Apache License 2.0 | Constrained background recovery & best-effort scheduling |
| Material Icons Core / Extended | Apache License 2.0 | Vector iconography |
| `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`) | **Boost Software License 1.0** | Native multi-account MTProto client (`libtdjni.so`, 4 ABIs, 16 KB aligned, `minSdk 26`) |
| **`net.clever-vpn:libbox-android:2.1.6`** (`sing-box` core) | **GNU GPLv3 (strong copyleft)** | Embedded native tunnel engine for VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard (`libbox.so`, 4 ABIs; `0x4000` 16 KB aligned on 64-bit `arm64-v8a` & `x86_64`, `0x1000` on 32-bit, `minSdk 23+`, 0 transitive deps). Fork CRM APIs are never invoked. |
| `com.google.zxing:core:3.5.4` | Apache License 2.0 | Pure-JVM QR code matrix generation (login) and decoding (Photo Picker proxy import) |
| Space Grotesk (bundled `.ttf`) | SIL Open Font License 1.1 | Display & header typography |
| Inter (bundled `.ttf`) | SIL Open Font License 1.1 | Body & UI typography |
| JetBrains Mono (bundled `.ttf`) | SIL Open Font License 1.1 | Tabular numeric & log typography |
| JUnit 4 (`4.13.2`, test-only) | Eclipse Public License 1.0 | JVM unit testing |
| Robolectric (`4.16.1` + `android-all-instrumented`, test-only) | MIT / Apache 2.0 (AOSP) | Fast local Android JVM testing (Gradle-cached offline SDK 36) |

## GNU GPLv3 Distribution Notice (`libbox-android`)

Conduit DM bundles `net.clever-vpn:libbox-android:2.1.6` (based on `SagerNet/sing-box`, licensed under **GNU General Public License v3.0**). Because GPLv3 is a strong copyleft license, **distributing compiled APKs/AABs of this application requires making the complete corresponding source code (including build scripts and any modifications) available under GPLv3-compatible terms**. This notice is also surfaced inside the app's **Settings** screen.

## Evaluated Alternatives (Not Bundled)

| Library | License | Compatibility & Obligation Notes |
| --- | --- | --- |
| `kotlin-telegram/ktproto` (evaluated alternative) | MIT License | Permissive, but experimental/WIP — not recommended for production. |
