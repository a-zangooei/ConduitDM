# Third-Party Licenses — Conduit DM

## Bundled Dependencies (Phase 1 – Phase 3)

| Library / Asset | License | Purpose |
| --- | --- | --- |
| Kotlin Standard Library & Coroutines | Apache License 2.0 | Language runtime & async concurrency |
| AndroidX Core KTX, Activity, Lifecycle, Navigation | Apache License 2.0 | Android framework & lifecycle integration |
| Jetpack Compose & Material 3 | Apache License 2.0 | Declarative UI & Material Design 3 |
| AndroidX Room (runtime, ktx, compiler via KSP) | Apache License 2.0 | Local SQLite persistence (schema v4) |
| AndroidX WorkManager (`work-runtime-ktx:2.10.0`) | Apache License 2.0 | Constrained background recovery worker |
| Material Icons Core / Extended | Apache License 2.0 | Vector iconography |
| `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`) | **Boost Software License 1.0** | Native multi-account MTProto client (`libtdjson.so`, `libtdjni.so`, 4 ABIs, 16 KB aligned, `minSdk 26`) |
| `com.google.zxing:core:3.5.4` | Apache License 2.0 | Pure-JVM QR code matrix generation for login links |
| Space Grotesk (bundled `.ttf`) | SIL Open Font License 1.1 | Display & header typography |
| Inter (bundled `.ttf`) | SIL Open Font License 1.1 | Body & UI typography |
| JetBrains Mono (bundled `.ttf`) | SIL Open Font License 1.1 | Tabular numeric & log typography |
| JUnit 4 | Eclipse Public License 1.0 | JVM unit testing |
| Robolectric | MIT License | Fast local Android JVM testing |

## Evaluated Future Dependencies (Not Yet Bundled)

| Library | License | Compatibility & Obligation Notes |
| --- | --- | --- |
| `kotlin-telegram/ktproto` (evaluated alternative) | MIT License | Permissive, but experimental/WIP — not recommended for production. |
| `sing-box` / `libbox.aar` (Phase 4 tunnel candidate) | **GNU GPLv3** | Strong copyleft; bundling and distributing `libbox.aar` requires disclosing complete corresponding source code under GPLv3. Pending explicit project decision before Phase 4. |
