# Roadmap — Conduit DM

## Phase 1 — Foundation & UI Shell (Completed)
- Unique `applicationId`, custom adaptive launcher icon, bundled local Google Fonts.
- Modular package boundaries and engine interface contracts.
- Room database v2 (10 entities, reactive DAOs, repositories, `MIGRATION_1_2`).
- Android Keystore AES-256-GCM `CredentialVault` and automatic `LogRedactor`.
- Real `StatFs` storage monitoring, `ConnectivityManager` state, app-scoped `FileManager`, and real TCP socket latency probing.
- Adaptive Material 3 UI shell covering all 9 sections (phone `NavigationBar` + overflow sheet; tablet `NavigationRail`).

## Phase 2 — Telegram Authentication & Account Management (Completed)
- Raised `minSdk` from `24` to `26` and linked prebuilt `io.github.tdlib-android:core:0.1.6` (TDLib `1.8.72`, Boost Software License 1.0) plus `com.google.zxing:core:3.5.4`.
- Implemented real TDLib session isolation (`noBackupFilesDir/tdlib/`), per-account random 32-byte DB keys wrapped by Android Keystore AES-256-GCM, and `SetLogVerbosityLevel(0)`.
- Implemented Phone login (country picker, dynamic delivery channel, resend timer, expired/invalid/rate-limit handling), 2FA password step, ZXing QR login, per-account Test DC toggle, multi-account switching, session restore, reconnect, and targeted logout.
- Exposed exact 7 observable connection states across Accounts and Dashboard; upgraded Room DB to **v3** (`MIGRATION_2_3`).

## Phase 3 — High-Performance Telegram Download Engine (Completed)
- Implemented standalone `ConduitDownloadEngine` with aligned TDLib `offset`/`limit` chunks (`ChunkPlanner`, 4 KiB aligned, `<= 1024` row cap), positional `FileChannel` writes to `.part` files, global & dynamic per-file concurrency, `TokenBucketRateLimiter`, retry backoff, and `StatFs` storage guard.
- Implemented `TelegramFileGateway` over TDLib `1.8.72` (`GetMessageLinkInfo`, Saved Messages `GetChatHistory`, `GetRemoteFile`, `DownloadFile`, `ReadFilePart` → `TdApi.Data`, `CancelDownloadFile`, `DeleteFile`).
- Added `FileFinalizer` (zero-gap check, exact byte-size check, streaming `128 KiB` local SHA-256 honestly labeled as local, atomic `.part` → final move).
- Added `DownloadForegroundService` (`dataSync`), `DownloadRecoveryWorker` (`WorkManager`), and zero-permission `DownloadsExporter` (`MediaStore.Downloads` API 29+ / SAF API 26–28).
- Upgraded Room DB to **v4** (`MIGRATION_3_4`), built `AddTelegramDownloadDialog` (`t.me` Link | Saved Messages), `ChunkProgressStrip`, live speed/ETA UI, and offline test/benchmark suite (**35 / 35 passing**).

## Phase 4 — Advanced Download Management (Completed)
- Built full management layer on top of the Phase 3 engine without rewriting it: persistent queue pause/resume/reorder (`UP`/`DOWN`/`TOP`), Retry Failed, Clear Done, and Room **v5** (`MIGRATION_4_5`).
- Added age-boosted `FairQueueScheduler` preventing low-priority starvation, global concurrent chunk request cap (`2–32`), explicit Unlimited Speed toggle, dual current/average speed telemetry, and live per-task speed/chunk editing in `DownloadDetailsSheet`.
- Added 6 file categories (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`) with app-scoped subfolders and optional persistable SAF copy folders (`OpenDocumentTree`).
- Added `DuplicateDetector` (`uniqueFileId` → optional local SHA-256 → conservative size+MIME; never filename alone) with default Warn & Prompt (`Skip` / `Download Anyway`).
- Registered non-exported `FileProvider` for Open/Share, added File Manager search/filter/details and safe orphaned `.part` cleanup (**45 / 45 tests passing**).

## Phase 5 — Embedded Proxy & Tunnel Engine (Completed)
- Integrated prebuilt Maven `net.clever-vpn:libbox-android:2.1.6` (`sing-box` core, **GNU GPLv3**, 4 ABIs, 16 KB aligned, 0 transitive deps) with explicit GPLv3 disclosure in Settings and `THIRD_PARTY_LICENSES.md`.
- Implemented real TDLib proxy adapters (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) tested against Telegram (`PingProxy` / `TestProxy`) and manually applied (`AddProxy` / `EditProxy` / `EnableProxy` / `DisableProxy` / `RemoveProxy`).
- Implemented non-exported `ConduitVpnService` (`BIND_VPN_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`) routing **only Conduit DM traffic** by default (`addAllowedApplication`), with `VpnService.protect(fd)`, dual-stack IPv4/IPv6, and configurable DNS/MTU.
- Added full parsing, validation, storage encryption (`MIGRATION_5_6`, Room **v6**), and UI CRUD/import/export for all 4 Telegram proxies and all 7 tunnel protocols (`VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard`) including Photo Picker QR image import and hardened HTTPS-only subscription preview.
- Explicitly excluded automatic proxy rotation/failover (manual routing only in Phase 5).

## Phase 6 — Production Hardening & Release Testing (Planned)
- Room `exportSchema = true` snapshot verification.
- R8/ProGuard shrinking rules validation for TDLib JNI bindings and full release APK/AAB split builds.
- Live multi-GB transfer, Doze/battery stress, and physical-device QA.
