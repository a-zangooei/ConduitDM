# Testing Guide — Conduit DM

## Strategy

Conduit DM uses fast local JVM unit tests and **Robolectric 4.16.1** (`@Config(sdk = [36])`) tests — never slow instrumented emulator tests.

To avoid flaky runtime Maven Central downloads from Robolectric's internal `MavenArtifactFetcher` on fresh CI runners, `app/build.gradle.kts` resolves `libs.robolectric.android.all` (`16-robolectric-13921718-i7`) through Gradle (`robolectricRuntimeDeps` + `prepareRobolectricDependencies`), caches it in Gradle's module cache, and runs every `Test` task with `-Drobolectric.offline=true` and `-Drobolectric.dependency.dir=...` via a Configuration-Cache-safe `CommandLineArgumentProvider`.

## Verified Test Suites (`63 / 63` passing)

| Suite | Count | Scope |
| --- | --- | --- |
| `ConduitCoreUnitTest` | 6 | `LogRedactor`, `ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`, `Formatters` |
| `ConduitDatabaseTest` | 9 | Room **v7** CRUD across all tables, `ON DELETE CASCADE` / `SET NULL`, `MIGRATION_1_2` through **`MIGRATION_6_7`** (`10` proxy telemetry columns + `proxy_health_events` table + indexes + FK cascade delete) |
| `ConduitDownloadEngineTest` | 10 | Offline disk-backed `FakeTelegramFileGateway`: `ChunkPlanner`, `TokenBucketRateLimiter` & `DynamicConcurrencyController`, single (`1` ch) & parallel (`4` ch) SHA-256 byte-for-byte match, multi-file global concurrency, pause/resume zero re-downloads of completed chunks, partial chunk failure retry, restart recovery, storage exhaustion guard, corrupted `.part` rejection, and 8 MiB throughput benchmark |
| `ConduitDownloadManagementTest` | 9 | Phase 4 management layer: `DownloadCategoryResolver`, `DuplicateDetector`, `FairQueueScheduler`, persistent queue pause/resume/reorder, `globalMaxChunkRequests`, `retryAllFailed()` + SAF copy hook, cancel & orphaned `.part` cleanup, `SettingsRepository` round-trip, and manifest permissions |
| `ConduitProxyFailoverTest` | 6 | Phase 6 intelligent failover & recovery simulations: (1) Proxy-reachable vs Telegram-blocked (`TELEGRAM_UNREACHABLE`) two-stage discrimination + failover; (2) DNS failure (`DNS_FAILURE`) classification + automatic failover; (3) Multi-sample scoring rejecting 1-probe fluke (`AUTO_BEST` & `LOWEST_LATENCY`), `HIGHEST_RELIABILITY`, `MANUAL_PRIORITY`, `PREFERRED_GROUP`, and EMA latency smoothing; (4) Repeated-timeout threshold, anti-flap cooldown enforcement, optional interval & data-cap rotation, and manual override; (5) Multi-proxy unavailability cascade, `PREFER_TELEGRAM_ALLOW_FALLBACK` to consented `libbox` tunnel, `TELEGRAM_ONLY` restriction, and `EXHAUSTED` transfer hold handling; (6) End-to-end `ConduitDownloadEngine` + `IntelligentProxyCoordinator` failure injection mid-transfer verifying completed Chunk 0 is never re-downloaded, Chunk 1 completes over replacement Proxy B, and final file SHA-256 matches exact payload |
| `ConduitProxyTunnelTest` | 10 | Phase 5 embedded proxy & tunnel suite across all 11 protocols, `SingBoxConfigBuilder`, security rejections, subscription preview, `VpnBuilderConfigurator`, restart reconciliation, Room v6 persistence, ZXing QR decoding, and manifest compliance |
| `ConduitNavigationTest` | 2 | Route uniqueness across 9 destinations, `MainActivity` launch via `ActivityScenario` |
| `ConduitRepositoryAndDiTest` | 3 | Repository contracts, `ErrorHandler` typed mapping, `AppContainer` DI & all 10 ViewModels |
| `ConduitTelegramAuthTest` | 6 | Phone auth, 2FA, QR login, error mapping, multi-account isolation & logout, `LogRedactor` |
| `ExampleRobolectricTest` | 1 | Robolectric environment sanity check |
| `ExampleUnitTest` | 1 | JVM sanity check |

## Offline Benchmark Measurement

Executed inside `ConduitDownloadEngineTest.throughputBenchmark_8MiB_recordsElapsedAndHeapDelta` using a disk-backed fake `TelegramFileGateway` (zero network latency, 4 parallel chunks, `128 KiB` bounded streaming buffers):

```text
OFFLINE_BENCHMARK 8MiB elapsed=111ms throughput=72.1MB/s heapDelta=-29112KiB
```

> **Offline vs. Live Network Note:** Automated JVM/Robolectric suites test config parsing, `sing-box` JSON generation, failover state transitions, multi-chunk `.part` recovery, and Room persistence **offline**. Native JNI `libbox` tunnel execution (`ConduitVpnService`), Android OS VPN consent dialogs, and live TDLib `TestProxy`/`PingProxy` handshakes over remote endpoints require testing on a physical Android device or streaming emulator.

## Running Tests

```bash
# Run all 63 JVM & offline Robolectric tests
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace --console=plain

# Optional: generate Markdown JUnit summary (also executed in ci.yml and release.yml)
python3 scripts/parse_test_results.py --fail-on-error
```
