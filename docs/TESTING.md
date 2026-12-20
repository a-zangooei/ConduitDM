# Testing & Verification Guide — Conduit DM

## Strategy

Conduit DM pairs fast local JVM unit tests with **Robolectric 4.16.1** (`@Config(sdk = [36])`) component and integration tests, plus Python unit tests for the release verification pipeline.

To avoid flaky runtime Maven downloads in CI, `app/build.gradle.kts` resolves `org.robolectric:android-all-instrumented:16-robolectric-13921718-i7` through Gradle (`robolectricRuntimeDeps` -> `prepareRobolectricDependencies`), caches it in Gradle's module cache, and executes every `Test` task offline (`-Drobolectric.offline=true`).

## Automated Android Test Suites (`91 / 91` Passing)

| Suite | Count | Scope |
| --- | :---: | --- |
| `ConduitCoreUnitTest` | 6 | `LogRedactor`, `ProxyUriParser`, `CredentialValidator`, `PathConfinement`, `ScheduleEvaluator`, `Formatters` |
| `ConduitDatabaseTest` | 11 | Room **v9** CRUD across all 13 tables, `ON DELETE CASCADE` / `SET NULL`, and non-destructive schema migrations `MIGRATION_1_2` through `MIGRATION_8_9` |
| `ConduitDownloadEngineTest` | 10 | Offline disk-backed `FakeTelegramFileGateway`: `ChunkPlanner`, `TokenBucketRateLimiter`, `DynamicConcurrencyController`, single/parallel SHA-256 verification, multi-file concurrency, pause/resume without re-downloading completed chunks, retry backoff, restart recovery, storage exhaustion guard, corrupted `.part` rejection, and 8 MiB throughput benchmark |
| `ConduitTdlibConcurrencyTest` | 7 | Strict rule-enforcing TDLib simulator reproducing conflicting `DownloadFile` cancellation errors and verifying `TdlibFileDownloadCoordinator` across 90 KiB image transfers, 7.4 MiB multi-chunk audio, concurrent distinct files, shared `fileId` lease coalescing, lease-isolated pause/cancel, retry recovery, and offset resume after interruption |
| `ConduitDownloadManagementTest` | 9 | `DownloadCategoryResolver`, `DuplicateDetector`, `FairQueueScheduler`, persistent queue pause/resume/reorder, `globalMaxChunkRequests`, `retryAllFailed()` + SAF copy hook, cancel & orphaned `.part` cleanup, `SettingsRepository` round-trip, and manifest permission compliance |
| `ConduitMonitoringAndUiTest` | 6 | All 9 `LogCategory` values and secret redaction across structured fields, `LogFormatterAndFilter` + `.log`/`.json` SAF exports, `StatisticsAggregator` deduplication + Daily/Weekly/Monthly chart series, `StatsRepository` speed/outcome persistence, `ConduitNotificationCoordinator` defaults/gating/throttling/redaction, and `SettingsRepository` theme/notification preferences |
| `ConduitProxyFailoverTest` | 6 | Two-stage proxy vs. Telegram probe discrimination, DNS failure failover, multi-sample route scoring, repeated timeouts + anti-flap cooldowns, cross-fallback into consented tunnels, and multi-chunk download recovery |
| `ConduitProxyTunnelTest` | 10 | `ProxyConfigCodec` across all 11 protocols, `SingBoxConfigBuilder`, script/SSRF rejections, `SubscriptionFetcher`, `VpnBuilderConfigurator`, restart reconciliation, Room persistence, ZXing QR decoding, and manifest compliance |
| `ConduitReleaseReadinessTest` | 5 | 1/2/4/8 chunk concurrency matrix, 50-task queue stress (`50/50` exact SHA-256), failover flap stress, SSRF/redaction/manifest security audit (incl. IPv6 ULA & CGNAT), and `AppContainer` cold DI initialization + operational status checks |
| `ConduitSchedulerAutomationTest` | 8 | One-time/daily/weekly/repeating schedules + overnight + timezone shifts, device reboot skipping missed windows, `windowKey` duplicate guard, Battery Saver pause/resume preserving user-paused tasks, daily transfer cap + midnight reset, per-schedule `autoPauseOutsideWindow`, `DownloadAutomationCoordinator` rule execution, and manifest compliance |
| `ConduitNavigationTest` | 2 | Route uniqueness across all 9 destinations and `MainActivity` launch via `ActivityScenario` |
| `ConduitRepositoryAndDiTest` | 3 | Repository contracts, `ErrorHandler` typed error mapping, `AppContainer` DI graph & all 10 ViewModels |
| `ConduitTelegramAuthTest` | 6 | Phone auth, 2FA password step, QR login, error mapping, multi-account isolation & logout, `LogRedactor` |
| `ExampleRobolectricTest` | 1 | Robolectric environment sanity check |
| `ExampleUnitTest` | 1 | JVM environment sanity check |

## Automated Release Script Tests (`7 / 7` Passing)

`scripts/test_release_verify.py` verifies `scripts/release_verify.py` and `.github/workflows/release.yml` using real `jarsigner`, `keytool`, and synthetic ZIP/AAB/APK fixtures:

- Reordered-entry AAB acceptance (without failing on `JarInputStream` streaming order quirks)
- Empty/missing AAB fingerprint rejection
- Mismatched APK vs. AAB certificate rejection
- Debug certificate rejection on AABs
- Unsigned, partially signed, tampered, and corrupted AAB rejection
- Full 8-asset packaging (`universal` + 4 per-ABI APKs + AAB + `SHA256SUMS.txt` + `release-metadata.json`) and failure on missing assets or native `.so` libraries
- Workflow asset and diagnostic upload configuration verification

## Offline Benchmark & Stress Measurements

Measured offline inside the JVM/Robolectric harness against disk-backed transfer fakes:

```text
OFFLINE_BENCHMARK 8MiB elapsed=98ms throughput=81.6MB/s heapDelta=9787KiB
PERF_STARTUP appContainerInitMs=4
STRESS_QUEUE_50 elapsedMs=60 completed=50 peakWorkers=1
PERF_MATRIX chunks=1 elapsedMs=151 throughputMBs=26.49 heapDeltaKiB=6773 peakWorkers=1
PERF_MATRIX chunks=2 elapsedMs=103 throughputMBs=38.83 heapDeltaKiB=6784 peakWorkers=2
PERF_MATRIX chunks=4 elapsedMs=86 throughputMBs=46.51 heapDeltaKiB=6784 peakWorkers=4
PERF_MATRIX chunks=8 elapsedMs=80 throughputMBs=50.00 heapDeltaKiB=7296 peakWorkers=8
```

## Offline Tests vs. Physical-Device Verification

Automated JVM/Robolectric tests verify TDLib download coordination, chunked `.part` writing/finalization, scheduling/automation, structured logging/redaction/export, statistics aggregation, notification gating/throttling, config parsing, `sing-box` JSON generation, failover state transitions, and Room migrations **offline**.

The following interactions depend on live Android hardware, network environments, or OS system UI and should be validated directly on a physical Android device before promoting a release build:

1. Standalone installation and runtime JNI smoke testing of R8-shrunk `arm64-v8a` / `universal` APKs (`libtdjni.so` and `libbox.so`).
2. Live Telegram authentication (phone code delivery, 2FA, QR login) and multi-GB download pause/resume/recovery.
3. Live `ConduitVpnService` VPN consent dialog, packet forwarding, and proxy/tunnel failover under network drops.
4. `WorkManager` scheduled runs across Doze, Battery Saver, reboot broadcasts, and timezone changes.
5. Android 13+ `POST_NOTIFICATIONS` permission flow, notification shade actions, SAF export pickers, `FileProvider` Open/Share intents, and device CPU/battery profiling.

## Running Tests

```bash
# Run all 91 Android JVM & offline Robolectric tests
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace --console=plain

# Generate Markdown JUnit summary (fails if any test fails or skips unexpectedly)
python3 scripts/parse_test_results.py --fail-on-error

# Run Python release-verification unit tests
python3 -m unittest discover -s scripts -p "test_*.py" -v
```
