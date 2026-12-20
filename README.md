# Conduit DM

**Independent Android Telegram Download Manager** built with Kotlin, Jetpack Compose, Material 3, Room, Android Keystore, TDLib, and WorkManager.

> **Current Status:** **Release Candidate — Pending Physical-Device QA** (Phase 9 complete: R8 shrinking with JNI keep rules, CI-driven dynamic versioning with zero hardcoded release versions, Universal + 4 per-ABI APKs + AAB release workflow, security/manifest/16 KB ELF audit, 84/84 passing automated tests, `PRIVACY.md`, and `RELEASE_REPORT.md`).
>
> **License & Scope Notice:** `net.clever-vpn:libbox-android:2.1.6` is licensed under **GNU GPLv3** (strong copyleft). Existing TCP/MTProto sockets cannot seamlessly migrate mid-connection; during failover, transfers pause cleanly while preserving completed chunks, verify Telegram connectivity on the replacement route, and auto-resume incomplete chunks. Scheduled runs use `WorkManager` and respect Doze/background limits without requesting exact alarm permissions. Locally computed SHA-256 hashes are explicitly labeled as local because Telegram does not provide a source checksum.

## Key Capabilities (Phase 1 – Phase 9)

- **Final UI/UX, Logging & Monitoring (Phase 8)**: Curated accent presets (`Cyan-Teal`, `Indigo`, `Emerald`, `Amber`) + dynamic color with Light/Dark/System themes, real-time Dashboard derived from live app state, structured logging across 9 categories with `component`/`event`/`errorCode`/`diagnosticContext` and redacted `.log`/`.json` SAF export + multi-select copy + custom date range filtering, deduplicated Statistics with `Daily`/`Weekly`/`Monthly` Canvas bar charts and avg/peak speed persistence, and 7-event throttled/redacted Android notifications (`POST_NOTIFICATIONS` runtime flow + Settings controls).

- **Download Scheduling & Automation (Phase 7)**: One-time, daily, weekly, and repeating schedules (with overnight windows, timezone tracking, missed-schedule skipping, and duplicate execution prevention), Android network/charging/Battery-Saver/storage/daily-transfer condition monitoring, daily transfer limit midnight reset, `Trigger -> Conditions -> Action` automation rules executing real `ConduitDownloadEngine` actions, `WorkManager` + `RECEIVE_BOOT_COMPLETED` reboot/timezone reconciliation, and execution history UI.

- **Intelligent Proxy Failover & Health Monitoring (Phase 6)**: Separates proxy socket/DNS reachability (`REACHABLE`, `DNS_FAILURE`, `TIMEOUT`) from real Telegram connectivity (`TELEGRAM_VERIFIED` / `TELEGRAM_UNREACHABLE`), maintains EMA-smoothed latency and `ProxyHealthEventEntity` audit logs, ranks routes with multi-sample confidence (`AUTO_BEST`, `LOWEST_LATENCY`, `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, `PREFERRED_GROUP`), guards against thrashing via anti-flap cooldowns, supports optional fallback from failed Telegram proxies into consented `libbox` VPN tunnels, and integrates directly with `ConduitDownloadEngine` (`DownloadFailoverGate`) so interrupted transfers resume incomplete chunks without corruption or duplicate writes.
- **Embedded Proxy & Tunnel Engine (Phase 5)**: Real TDLib proxy testing/apply (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`) and bundled `libbox` tunnel engine (`VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard`) inside non-exported `ConduitVpnService` scoped to Conduit DM traffic only by default, with `protect(fd)`, dual-stack IPv4/IPv6, configurable DNS/MTU, Photo Picker QR decoding, hardened HTTPS-only subscription preview, redacted/full export, and Keystore-encrypted config storage.
- **Advanced Download Management**: Persistent queue order with `TOP` / `UP` / `DOWN` reordering, global Pause/Resume Queue, Retry Failed, Clear Done, age-boosted fair scheduling preventing low-priority starvation, global chunk request cap (`2–32`), explicit Unlimited Speed toggle, dual current/average speed telemetry, live per-task speed/chunk editing (`DownloadDetailsSheet`), and reliable duplicate detection (never matching by filename alone).
- **Categories, File Manager & Safe Sharing**: Automatic classification (`Video`, `Audio`, `Documents`, `Archives`, `Images`, `Other`) into app-scoped subfolders with optional persistable SAF copy folders (`OpenDocumentTree`), searchable/filterable File Manager, non-exported `FileProvider` Open & Share, zero-permission `MediaStore.Downloads` export (API 29+), and safe orphaned `.part` cleanup protecting resumable tasks.
- **High-Performance Download Engine**: Aligned TDLib `offset`/`limit` chunk planning (4 KiB aligned, capped at `<= 1024` DB rows), positional `FileChannel` writes to `.part` files, dynamic per-file concurrency, `TokenBucketRateLimiter`, retry backoff, `StatFs` storage guards, pause/resume without re-downloading completed chunks, and restart recovery via `remoteFileId`.
- **Foreground Execution & Recovery**: `DownloadForegroundService` (`foregroundServiceType="dataSync"`) with live progress/speed notification & Pause All action, and constrained `DownloadRecoveryWorker` (`WorkManager`).
- **Real TDLib Multi-Account Authentication**: Phone login (country picker, dynamic delivery channel messaging, resend timer, expired/invalid/FLOOD_WAIT handling), 2FA password step, ZXing QR login, per-account Production/Test DC toggle, session restore, reconnect, and isolated logout.
- **Persistent Room Database (v9)**: 13 relational tables with explicit non-destructive migrations (`MIGRATION_1_2` through `MIGRATION_8_9`, adding structured log columns + category index and daily speed/duration metrics in v9).
- **Android Keystore Vault & Hardened Security**: `AES/GCM/NoPadding` encryption with random per-value IVs, per-account 32-byte wrapped TDLib DB keys, `noBackupFilesDir/tdlib/` & `singbox/` isolation, `SetLogVerbosityLevel(0)`, `PathConfinement`, and automatic `LogRedactor`.
- **Adaptive Material 3 UI**: Dual-mode Dark/Light/System themes with accent presets + dynamic color and bundled `Space Grotesk`, `Inter`, and `JetBrains Mono` typography; `NavigationBar` + overflow sheet on phones and `NavigationRail` on tablets/foldables.

## Navigation Sections

1. Dashboard (active/queued/completed/failed counts, live & peak speed, deduplicated total/today data, active Telegram account, active proxy, connection status, schedules, storage, network, vault health, quick actions, engine readiness)
2. Downloads (`t.me` Link / Saved Messages picker, queue controls, reordering, status/category filters, duplicate warning dialog, `DownloadDetailsSheet`, `ChunkProgressStrip`)
3. Telegram Accounts (encrypted API ID/Hash profiles, isolated TDLib sessions, Phone/2FA/QR login, Test DC toggle)
4. Proxies (live `IntelligentFailoverBanner` with manual Rotate & strategy chips, Telegram proxies & embedded tunnels, `ProxyHealthHistoryDialog`, Add/Edit/Duplicate/Delete/Import/Export/DNS-IPv6-MTU dialogs)
5. Scheduler (`Schedules` / `Rules` / `History` tabs, live next-run & conditions, rule editor, execution history)
6. File Manager (search, sort, category/partial filters, `FileProvider` Open/Share, file details, orphaned `.part` cleanup, export to `Downloads/ConduitDM/`, path-confined deletion)
7. Statistics (deduplicated KPIs, `Daily`/`Weekly`/`Monthly` Canvas bar charts, average & peak speed, smoothed proxy RTT bars, proxy success/data/uptime stats, health & failure history, download history)
8. Logs (structured search, severity/category/date filters incl. custom range, multi-select copy, `.log`/`.json` redacted SAF export, clear confirmation)
9. Settings (theme, accent presets & dynamic color, Notifications master + 7 event toggles, global file/chunk/request caps, unlimited speed, priority aging, duplicate policy, Intelligent Proxy & Failover policies, Download Policies & Automation, category SAF copy folders, `libbox` GPLv3 notice, retention, DB v9 & vault diagnostics)

## Documentation Index

- `RELEASE_REPORT.md` — Comprehensive Phase 9 Release Candidate report (all 13 sections)
- `PRIVACY.md` — Local-only privacy policy, network traffic paths, and permissions
- `ARCHITECTURE.md` — Layered design, failover & download recovery flows, Room v9 schema
- `ROADMAP.md` — Phased execution plan (Phase 1 – Phase 9 RC complete, physical-device QA gate open)
- `CHANGELOG.md` — Version history
- `BUILD.md` — Build requirements, R8/ABI split/AAB commands, native `.so` sizes
- `TESTING.md` — Test suites (**84 / 84**), measured offline benchmarks, and live-test disclaimer
- `SECURITY.md` — Keystore encryption, SSRF/error/log redaction, VPN routing scope, manifest audit
- `THIRD_PARTY_LICENSES.md` — Bundled dependency licenses (TDLib Boost 1.0, `libbox` **GNU GPLv3**, WorkManager Apache 2.0)
- `DEVELOPMENT_STATUS.md` — Live phase progress, RC readiness, limitations, build/test status, and next tasks

## انتشار نسخه (Release Signing & GitHub Actions)

برای انتشار رسمی نسخهٔ امضاشده (`release.yml`) و ثابت ماندن امضای بیلدهای دیباگ (`ci.yml`)، مقادیر keystore را در **GitHub Repository Secrets** قرار دهید:

### ۱. ساخت کلید امضای انتشار

می‌توانید کلید را با alias دلخواه (برای نمونه `upload` یا نام مورد نظر خودتان) بسازید و همان نام را در `RELEASE_KEY_ALIAS` ثبت کنید:

```bash
keytool -genkeypair -v -keystore release.p12 -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

> ⚠️ **هشدار پشتیبان‌گیری:** از فایل `release.p12` و رمزهای آن در جای امن خارج از مخزن نسخه پشتیبان نگه دارید. در صورت گم شدن این کلید، امکان به‌روزرسانی مستقیم نسخه‌های نصب‌شده روی دستگاه کاربران وجود نخواهد داشت.

### ۲. تبدیل به Base64 و ثبت در GitHub Secrets

مقدار Base64 فایل keystore را بدون شکست خط تولید کنید (در لینوکس `base64 -w 0 release.p12` و برای کلید دیباگ `base64 -w 0 debug.keystore`) و سپس پنج secret زیر را در بخش `Settings > Secrets and variables > Actions` مخزن ثبت کنید:

- `DEBUG_KEYSTORE_BASE64`: *(اختیاری برای `ci.yml`)* محتوای Base64 فایل `debug.keystore` برای ثابت ماندن امضای بیلدهای دیباگ rolling (اگر تنظیم نشود، CI یک کلید موقت می‌سازد)
- `RELEASE_KEY_ALIAS`: نام alias کلید امضا داخل فایل keystore (الزامی برای `release.yml`؛ با هر alias معتبری سازگار است)
- `RELEASE_KEY_PASSWORD`: رمز کلید امضای انتشار (الزامی برای `release.yml`)
- `RELEASE_KEYSTORE_BASE64`: محتوای Base64 فایل `release.p12` یا `.jks` (الزامی برای `release.yml`)
- `RELEASE_STORE_PASSWORD`: رمز keystore انتشار (الزامی برای `release.yml`)

> ⚠️ **هشدار ناسازگاری امضا (AI Studio در برابر کلید انتشار جدید):** بیلدهای آزمایشی که مستقیماً از AI Studio یا کلید موقت CI نصب شده‌اند با `debug.keystore` امضا می‌شوند و امضای آن‌ها با کلید انتشار (`release.p12`) متفاوت است. پیش از نصب نسخهٔ رسمی روی گوشی، ابتدا نسخهٔ دیباگ قبلی را حذف (`Uninstall`) کنید.

