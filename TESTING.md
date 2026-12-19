# Testing Guide — Conduit DM

## Strategy

Conduit DM uses fast local JVM unit tests and **Robolectric 4.16.1** (`@Config(sdk = [36])`) tests — never slow instrumented emulator tests.

## Verified Test Suites (`45 / 45` passing)

| Suite | Count | Scope |
| --- | --- | --- |
| `ConduitCoreUnitTest` | 6 | `LogRedactor`, `ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`, `Formatters` |
| `ConduitDatabaseTest` | 7 | Room v5 CRUD across all 10 tables, `ON DELETE CASCADE` / `SET NULL`, `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, **`MIGRATION_4_5`** (6 `downloads` management columns + `queueOrder`/`queuedAtMillis` backfill) |
| `ConduitDownloadEngineTest` | 10 | Offline disk-backed `FakeTelegramFileGateway`: `ChunkPlanner` (4 KiB alignment, multi-GB `<= 1024` row cap, gap/overlap rejection, sanitization, collision suffix, backoff math), `TokenBucketRateLimiter` & `DynamicConcurrencyController`, single (`1` ch) & parallel (`4` ch) SHA-256 byte-for-byte match, multi-file global concurrency, pause/resume zero re-downloads of completed chunks, partial chunk failure retry, restart recovery with rotated ephemeral `fileId` (`reconcileAfterRestart()` -> `PAUSED` -> `resumeTask()`), storage exhaustion guard, corrupted `.part` rejection by `FileFinalizer`, and 8 MiB throughput benchmark |
| `ConduitDownloadManagementTest` | 9 | Phase 4 management layer: `DownloadCategoryResolver` (all 6 categories + extension/path fallback), `DuplicateDetector` (never matches filename alone, `uniqueFileId`, local SHA-256, conservative size+MIME), `FairQueueScheduler` (age-boost prevents LOW starvation), persistent queue pause/resume/reorder (`UP`/`DOWN`/`TOP`), `globalMaxChunkRequests` cap enforcement across concurrent files, `retryAllFailed()` + post-finalize SAF copy hook, cancel & orphaned `.part` cleanup protecting paused tasks, `SettingsRepository` Phase 4 round-trip + SAF URIs, and manifest `FileProvider` + zero broad storage permission assertion |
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

> **Offline vs. Live Network Note:** Automated suites and the benchmark above run **offline** against deterministic fakes with no Telegram credentials or OTPs in CI. Actual download throughput over Telegram DCs (and live `t.me` / Saved Messages resolution) depends on network RTT, DC proximity, server throttling (`FLOOD_WAIT`), and account configuration, and must be tested manually on a device or streaming emulator using your own API ID and API Hash from `my.telegram.org`.

## Running Tests

```bash
./gradlew :app:testDebugUnitTest
```
