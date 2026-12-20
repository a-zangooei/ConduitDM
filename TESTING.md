# Testing Guide — Conduit DM

## Strategy

Conduit DM uses fast local JVM unit tests and **Robolectric 4.16.1** (`@Config(sdk = [36])`) tests — never slow instrumented emulator tests.

To avoid flaky runtime Maven Central downloads from Robolectric's internal `MavenArtifactFetcher` on fresh CI runners, `app/build.gradle.kts` resolves `libs.robolectric.android.all` (`16-robolectric-13921718-i7`) through Gradle (`robolectricRuntimeDeps` + `prepareRobolectricDependencies`), caches it in Gradle's module cache, and runs every `Test` task with `-Drobolectric.offline=true` and `-Drobolectric.dependency.dir=...` via a Configuration-Cache-safe `CommandLineArgumentProvider`.

## Verified Test Suites (`84 / 84` passing)

| Suite | Count | Scope |
| --- | --- | --- |
| `ConduitCoreUnitTest` | 6 | `LogRedactor`, `ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`, `Formatters` |
| `ConduitDatabaseTest` | 11 | Room **v9** CRUD across all tables, `ON DELETE CASCADE` / `SET NULL`, `MIGRATION_1_2` through **`MIGRATION_8_9`** (structured `logs` columns + `index_logs_category` + `stats_daily` speed/duration columns) |
| `ConduitDownloadEngineTest` | 10 | Offline disk-backed `FakeTelegramFileGateway`: `ChunkPlanner`, `TokenBucketRateLimiter` & `DynamicConcurrencyController`, single (`1` ch) & parallel (`4` ch) SHA-256 byte-for-byte match, multi-file global concurrency, pause/resume zero re-downloads of completed chunks, partial chunk failure retry, restart recovery, storage exhaustion guard, corrupted `.part` rejection, and 8 MiB throughput benchmark |
| `ConduitDownloadManagementTest` | 9 | Phase 4 management layer: `DownloadCategoryResolver`, `DuplicateDetector`, `FairQueueScheduler`, persistent queue pause/resume/reorder, `globalMaxChunkRequests`, `retryAllFailed()` + SAF copy hook, cancel & orphaned `.part` cleanup, `SettingsRepository` round-trip, and manifest permissions |
| `ConduitMonitoringAndUiTest` | 6 | Phase 8 logging, monitoring & UX suite: all 9 `LogCategory` values + redaction across structured fields, `LogFormatterAndFilter` + `.log`/`.json` redacted exports, `StatisticsAggregator` deduplication + Daily/Weekly/Monthly charts + speed/proxy stats, `StatsRepository` speed/outcome persistence, `ConduitNotificationCoordinator` defaults/gating/throttling/redaction, and `SettingsRepository` accent/theme/notification preferences |
| `ConduitProxyFailoverTest` | 6 | Phase 6 intelligent failover & recovery simulations: two-stage discrimination, DNS failure failover, multi-sample scoring, repeated timeouts + cooldown, cross-fallback tunnel, and multi-chunk download recovery |
| `ConduitProxyTunnelTest` | 10 | Phase 5 embedded proxy & tunnel suite across all 11 protocols, `SingBoxConfigBuilder`, security rejections, subscription preview, `VpnBuilderConfigurator`, restart reconciliation, Room v6 persistence, ZXing QR decoding, and manifest compliance |
| `ConduitReleaseReadinessTest` | 5 | Phase 9 release readiness suite: 1/2/4/8 chunk concurrency performance matrix, 50-task queue stress (50/50 exact SHA-256), repeated failover flap stress, SSRF/redaction/manifest audit (incl. IPv6 ULA & CGNAT), and `AppContainer` cold DI initialization + operational label checks |
| `ConduitSchedulerAutomationTest` | 8 | Phase 7 scheduling & automation suite: all 4 schedule types + overnight + timezone shifts, device reboot skipping missed runs, duplicate execution prevention via `windowKey`, Battery Saver pause/resume preserving user-paused tasks, daily transfer limit pause & midnight reset, per-schedule `autoPauseOutsideWindow`, real `ConduitDownloadEngine` automation rule execution, and manifest `RECEIVE_BOOT_COMPLETED` / no exact alarms check |
| `ConduitNavigationTest` | 2 | Route uniqueness across 9 destinations, `MainActivity` launch via `ActivityScenario` |
| `ConduitRepositoryAndDiTest` | 3 | Repository contracts, `ErrorHandler` typed mapping, `AppContainer` DI & all 10 ViewModels |
| `ConduitTelegramAuthTest` | 6 | Phone auth, 2FA, QR login, error mapping, multi-account isolation & logout, `LogRedactor` |
| `ExampleRobolectricTest` | 1 | Robolectric environment sanity check |
| `ExampleUnitTest` | 1 | JVM sanity check |

## Offline Benchmark & Stress Measurements

```text
OFFLINE_BENCHMARK 8MiB elapsed=98ms throughput=81.6MB/s heapDelta=9787KiB
PERF_STARTUP appContainerInitMs=4
STRESS_QUEUE_50 elapsedMs=60 completed=50 peakWorkers=1
PERF_MATRIX chunks=1 elapsedMs=151 throughputMBs=26.49 heapDeltaKiB=6773 peakWorkers=1
PERF_MATRIX chunks=2 elapsedMs=103 throughputMBs=38.83 heapDeltaKiB=6784 peakWorkers=2
PERF_MATRIX chunks=4 elapsedMs=86 throughputMBs=46.51 heapDeltaKiB=6784 peakWorkers=4
PERF_MATRIX chunks=8 elapsedMs=80 throughputMBs=50.00 heapDeltaKiB=7296 peakWorkers=8
```

> **Offline vs. Live Device Note:** Automated JVM/Robolectric suites test scheduling/automation, structured logging/redaction/export, statistics aggregation, notification gating/throttling, config parsing, `sing-box` JSON generation, failover state transitions, multi-chunk `.part` recovery, and Room persistence **offline**. Real Android notification shade rendering, SAF export pickers, runtime `POST_NOTIFICATIONS` prompts, native JNI `libbox`/TDLib execution under R8, Android OS VPN consent dialogs, live TDLib `TestProxy`/`PingProxy` handshakes, and OEM Doze wakeups require testing on a physical Android device or streaming emulator.

## Running Tests

```bash
# Run all 84 JVM & offline Robolectric tests
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace --console=plain

# Optional: generate Markdown JUnit summary (also executed in ci.yml and release.yml)
python3 scripts/parse_test_results.py --fail-on-error
```
