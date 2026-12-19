# Testing Guide — Conduit DM

## Strategy

Conduit DM uses fast local JVM unit tests and **Robolectric 4.16.1** (`@Config(sdk = [36])`) tests — never slow instrumented emulator tests.

## Verified Test Suites (`56 / 56` passing)

| Suite | Count | Scope |
| --- | --- | --- |
| `ConduitCoreUnitTest` | 6 | `LogRedactor`, `ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`, `Formatters` |
| `ConduitDatabaseTest` | 8 | Room **v6** CRUD across all 10 tables, `ON DELETE CASCADE` / `SET NULL`, `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, `MIGRATION_4_5`, and **`MIGRATION_5_6`** (9 `proxies` columns + `updatedAtMillis` backfill + `index_proxies_groupName`) |
| `ConduitDownloadEngineTest` | 10 | Offline disk-backed `FakeTelegramFileGateway`: `ChunkPlanner` (4 KiB alignment, multi-GB `<= 1024` row cap, gap/overlap rejection, sanitization, collision suffix, backoff math), `TokenBucketRateLimiter` & `DynamicConcurrencyController`, single (`1` ch) & parallel (`4` ch) SHA-256 byte-for-byte match, multi-file global concurrency, pause/resume zero re-downloads of completed chunks, partial chunk failure retry, restart recovery with rotated ephemeral `fileId` (`reconcileAfterRestart()` -> `PAUSED` -> `resumeTask()`), storage exhaustion guard, corrupted `.part` rejection by `FileFinalizer`, and 8 MiB throughput benchmark |
| `ConduitDownloadManagementTest` | 9 | Phase 4 management layer: `DownloadCategoryResolver` (all 6 categories + extension/path fallback), `DuplicateDetector` (never matches filename alone, `uniqueFileId`, local SHA-256, conservative size+MIME), `FairQueueScheduler` (age-boost prevents LOW starvation), persistent queue pause/resume/reorder (`UP`/`DOWN`/`TOP`), `globalMaxChunkRequests` cap enforcement across concurrent files, `retryAllFailed()` + post-finalize SAF copy hook, cancel & orphaned `.part` cleanup protecting paused tasks, `SettingsRepository` Phase 4 round-trip + SAF URIs, and manifest `FileProvider` + zero broad storage permission assertion |
| `ConduitProxyTunnelTest` | 10 | Phase 5 embedded proxy & tunnel suite: parse/validate/encrypted-JSON round-trip/redacted-vs-full export for all 4 Telegram protocols (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS` + `t.me/proxy`/`t.me/socks`) and all 7 tunnel protocols (`VLESS` Reality/WS/gRPC, `VMess` Base64 JSON, `Shadowsocks` SIP002 & legacy, `Trojan`, `Hysteria2`, `TUIC`, `WireGuard` URI & INI `.conf`), `sing-box` JSON file import & dual-stack/DNS/MTU `SingBoxConfigBuilder` generation, security rejections (script markers, null bytes, malformed inputs, >1 MiB payloads, non-HTTPS/private/loopback subscription URLs), Base64 subscription preview, `VpnBuilderConfigurator` per-app allowlist (`addAllowedApplication`) & dual-stack plan, `SingBoxTunnelEngine` restart reconciliation & invalid-category guard, Room v6 proxy/DNS/IPv6 persistence, ZXing `QrCodeDecoder`, and manifest `ConduitVpnService` (`BIND_VPN_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, non-exported, zero `CAMERA`/storage permissions) |
| `ConduitNavigationTest` | 2 | Route uniqueness across 9 destinations, `MainActivity` launch via `ActivityScenario` |
| `ConduitRepositoryAndDiTest` | 3 | All 8 repository contracts, `ErrorHandler` typed mapping, `AppContainer` DI & all 10 ViewModels |
| `ConduitTelegramAuthTest` | 6 | Phone auth + dynamic delivery channel + resend, 2FA, `GetMe` sync, `PHONE_CODE_INVALID`/`EXPIRED`/`PASSWORD_HASH_INVALID`/`FLOOD_WAIT`, ZXing QR generation & cancel, multi-account isolation & targeted logout, `restoreAuthorizedSessions()`, expanded `LogRedactor`, E.164 normalization |
| `ExampleRobolectricTest` | 1 | Robolectric environment sanity check |
| `ExampleUnitTest` | 1 | JVM sanity check |

## Offline Benchmark Measurement

Executed inside `ConduitDownloadEngineTest.throughputBenchmark_8MiB_recordsElapsedAndHeapDelta` using a disk-backed fake `TelegramFileGateway` (zero network latency, 4 parallel chunks, `128 KiB` bounded streaming buffers):

```text
OFFLINE_BENCHMARK 8MiB elapsed=111ms throughput=72.1MB/s heapDelta=-29112KiB
```

> **Offline vs. Live Network Note:** Automated JVM/Robolectric suites test config parsing, `sing-box` JSON generation, security validation, `VpnService.Builder` planning, QR decoding, and Room persistence **offline**. Native JNI `libbox` tunnel execution (`ConduitVpnService`), Android OS VPN consent dialogs, live HTTPS subscription servers, and live TDLib `TestProxy`/`PingProxy` handshakes against remote endpoints require testing on a physical Android device or streaming emulator.

## Running Tests

```bash
./gradlew :app:testDebugUnitTest
```
