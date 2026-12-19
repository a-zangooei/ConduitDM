# Conduit DM

**Independent Android Telegram Download Manager** built with Kotlin, Jetpack Compose, Material 3, Room, Android Keystore, TDLib, and WorkManager.

> **Current Phase:** Phase 5 — Embedded Proxy & Tunnel Engine (TDLib proxy adapters for `MTProto`/`SOCKS5`/`HTTP`/`HTTPS`; embedded `libbox` `sing-box` tunnel for `VLESS`/`VMess`/`Shadowsocks`/`Trojan`/`Hysteria2`/`TUIC`/`WireGuard`; per-app `VpnService` routing Conduit DM only by default with dual-stack IPv4/IPv6 & configurable DNS; Photo Picker QR + file + HTTPS subscription import; Room DB **v6**).
>
> **License & Scope Notice:** `net.clever-vpn:libbox-android:2.1.6` is licensed under **GNU GPLv3** (strong copyleft). Automatic proxy rotation is intentionally **not** implemented in Phase 5. Locally computed SHA-256 hashes are explicitly labeled as local because Telegram does not provide a source checksum.

## Key Capabilities (Phase 1 – Phase 5)

- **Embedded Proxy & Tunnel Engine (Phase 5)**: Real TDLib proxy testing/apply (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) and bundled `libbox` tunnel engine (`VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard`) inside non-exported `ConduitVpnService` scoped to Conduit DM traffic only by default, with `protect(fd)`, dual-stack IPv4/IPv6, configurable DNS/MTU, Photo Picker QR decoding, hardened HTTPS-only subscription preview, redacted/full export, and Keystore-encrypted config storage (no automatic proxy rotation).
- **Advanced Download Management**: Persistent queue order with `TOP` / `UP` / `DOWN` reordering, global Pause/Resume Queue, Retry Failed, Clear Done, age-boosted fair scheduling preventing low-priority starvation, global chunk request cap (`2–32`), explicit Unlimited Speed toggle, dual current/average speed telemetry, live per-task speed/chunk editing (`DownloadDetailsSheet`), and reliable duplicate detection (never matching by filename alone).
- **Categories, File Manager & Safe Sharing**: Automatic classification (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`) into app-scoped subfolders with optional persistable SAF copy folders (`OpenDocumentTree`), searchable/filterable File Manager, non-exported `FileProvider` Open & Share, zero-permission `MediaStore.Downloads` export (API 29+), and safe orphaned `.part` cleanup protecting resumable tasks.
- **High-Performance Download Engine**: Aligned TDLib `offset`/`limit` chunk planning (4 KiB aligned, capped at `<= 1024` DB rows), positional `FileChannel` writes to `.part` files, dynamic per-file concurrency, `TokenBucketRateLimiter`, retry backoff, `StatFs` storage guards, pause/resume without re-downloading completed chunks, and restart recovery via `remoteFileId`.
- **Foreground Execution & Recovery**: `DownloadForegroundService` (`foregroundServiceType="dataSync"`) with live progress/speed notification & Pause All action, and constrained `DownloadRecoveryWorker` (`WorkManager`).
- **Real TDLib Multi-Account Authentication**: Phone login (country picker, dynamic delivery channel messaging, resend timer, expired/invalid/FLOOD_WAIT handling), 2FA password step, ZXing QR login, per-account Production/Test DC toggle, session restore, reconnect, and isolated logout.
- **Persistent Room Database (v6)**: 10 relational tables with explicit non-destructive migrations (`MIGRATION_1_2` through `MIGRATION_5_6`).
- **Android Keystore Vault & Hardened Security**: `AES/GCM/NoPadding` encryption with random per-value IVs, per-account 32-byte wrapped TDLib DB keys, `noBackupFilesDir/tdlib/` & `singbox/` isolation, `SetLogVerbosityLevel(0)`, `PathConfinement`, and automatic `LogRedactor`.
- **Adaptive Material 3 UI**: Dual-mode Dark/Light/System themes with bundled `Space Grotesk`, `Inter`, and `JetBrains Mono` typography; `NavigationBar` + overflow sheet on phones and `NavigationRail` on tablets/foldables.

## Navigation Sections

1. Dashboard (active Telegram account, live speed / queue paused / tunnel status, storage, network, vault health, engine readiness)
2. Downloads (`t.me` Link / Saved Messages picker, queue controls, reordering, status/category filters, duplicate warning dialog, `DownloadDetailsSheet`, `ChunkProgressStrip`)
3. Telegram Accounts (encrypted API ID/Hash profiles, isolated TDLib sessions, Phone/2FA/QR login, Test DC toggle)
4. Proxies (manual Telegram proxies & embedded tunnels, Add/Edit/Duplicate/Delete/Search/Group, share link/clipboard/Photo Picker QR/file/HTTPS subscription import, redacted/full export, DNS/IPv6/MTU dialog, live TDLib & tunnel status)
5. Scheduler (recurring time windows, overnight support, Wi-Fi/charging constraints)
6. File Manager (search, sort, category/partial filters, `FileProvider` Open/Share, file details, orphaned `.part` cleanup, export to `Downloads/ConduitDM/`, path-confined deletion)
7. Statistics (real DB-derived counters, download history & measured TCP RTT bars)
8. Logs (filterable, automatically redacted diagnostic log stream)
9. Settings (theme, global file/chunk/request caps, unlimited speed, priority aging, duplicate policy, category SAF copy folders, tunnel DNS/IPv6/MTU & manual-only notice, `libbox` GPLv3 notice, retention, vault diagnostics)

## Documentation Index

- `ARCHITECTURE.md` — Layered design, download & tunnel flows, Room v6 schema
- `ROADMAP.md` — Phased execution plan (Phase 1 – Phase 5 complete, Phase 6 planned)
- `CHANGELOG.md` — Version history
- `BUILD.md` — Build requirements, `libbox` AAR size/16 KB notes, Gradle configuration
- `TESTING.md` — Test suites, offline benchmarks, and live-test disclaimer
- `SECURITY.md` — Keystore encryption, VPN routing scope, `protect(fd)`, subscription hardening, FGS compliance
- `THIRD_PARTY_LICENSES.md` — Bundled dependency licenses (TDLib Boost 1.0, `libbox` **GNU GPLv3**, WorkManager Apache 2.0)
- `DEVELOPMENT_STATUS.md` — Live phase progress, limitations, build/test status, and next tasks

## انتشار نسخه (Release Signing & GitHub Actions)

برای انتشار رسمی نسخهٔ امضاشده (`release.yml`)، یک کلید امضای اختصاصی با alias برابر `upload` بسازید و مقادیر آن را در **GitHub Repository Secrets** قرار دهید:

### ۱. ساخت کلید امضای انتشار

```bash
keytool -genkeypair -v -keystore release.p12 -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

> ⚠️ **هشدار پشتیبان‌گیری:** از فایل `release.p12` و رمزهای آن در جای امن خارج از مخزن نسخه پشتیبان نگه دارید. در صورت گم شدن این کلید، امکان به‌روزرسانی مستقیم نسخه‌های نصب‌شده روی دستگاه کاربران وجود نخواهد داشت.

### ۲. تبدیل به Base64 و ثبت در GitHub Secrets

مقدار Base64 فایل keystore را بدون شکست خط تولید کنید (در لینوکس `base64 -w 0 release.p12`) و سپس چهار secret زیر را در بخش `Settings > Secrets and variables > Actions` مخزن ثبت کنید:

- `RELEASE_KEYSTORE_BASE64`: محتوای Base64 فایل `release.p12` (الزامی برای `release.yml`)
- `RELEASE_STORE_PASSWORD`: رمز keystore (الزامی برای `release.yml`)
- `RELEASE_KEY_PASSWORD`: رمز کلید `upload` (الزامی برای `release.yml`)
- `DEBUG_KEYSTORE_BASE64`: *(اختیاری برای `ci.yml`)* نسخه Base64 فایل `debug.keystore` برای ثابت ماندن امضای بیلدهای دیباگ rolling

> ⚠️ **هشدار ناسازگاری امضا (AI Studio در برابر کلید انتشار جدید):** بیلدهای آزمایشی که مستقیماً از AI Studio یا کلید موقت CI نصب شده‌اند با `debug.keystore` امضا می‌شوند و امضای آن‌ها با `release.p12` متفاوت است. پیش از نصب نسخهٔ رسمی روی گوشی، ابتدا نسخهٔ دیباگ قبلی را حذف (`Uninstall`) کنید.

