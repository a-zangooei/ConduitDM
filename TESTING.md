# Testing Guide — Conduit DM

## Strategy

Conduit DM uses fast local JVM unit tests and **Robolectric 4.16.1** (`@Config(sdk = [36])`) tests — never slow instrumented emulator tests.

## Test Suites

### 1. `ConduitCoreUnitTest` (Pure JVM)
- `LogRedactor`: Scrubbing of hex hashes, passwords, secrets, auth codes, bearer tokens, phone numbers, and URI credentials.
- `ProxyUriParser`: `tg://proxy`, `t.me/proxy`, `socks5://`, `http://`, `vless://`, error rejection.
- `CredentialValidator`: API ID, 32-char hex API Hash, host, and port bounds.
- `PathConfinement`: Safe child resolution vs traversal rejection.
- `ScheduleEvaluator`: Same-day windows, overnight windows, and day masks.
- `Formatters`: Byte/speed/minute/mask formatting and masking helpers.

### 2. `ConduitDatabaseTest` (Robolectric In-Memory Room)
- CRUD across `api_profiles`, `accounts`, `downloads`, `download_chunks`, `download_history`, `proxies`, `schedules`, `logs`, `stats_daily`, and `app_settings`.
- Foreign key `ON DELETE CASCADE` for `download_chunks` and `ON DELETE SET NULL` for `accounts.credentialProfileId`.
- `MIGRATION_1_2` SQL verification creating `download_history` and its indexes.

### 3. `ConduitRepositoryAndDiTest` (Robolectric)
- Verifies every repository interface implementation (`AccountRepositoryContract`, `DownloadRepositoryContract`, `DownloadHistoryRepositoryContract`, `ProxyRepositoryContract`, `ScheduleRepositoryContract`, `LogRepositoryContract`, `StatsRepositoryContract`, `SettingsRepositoryContract`).
- Verifies `ErrorHandler` typed mapping (`Validation`, `Network`, `EnginePending`, `Unknown`) and logging sink invocation.
- Verifies `AppContainer` DI graph initialization and `ConduitViewModelFactory` creation for all 10 ViewModels.

### 4. `ConduitNavigationTest` (Robolectric)
- Verifies route uniqueness across all 9 `ConduitDestination` items, primary/secondary partition completeness, and fallback resolution.
- Launches `MainActivity` via `ActivityScenario` and verifies clean creation and Dashboard startup without exceptions.

## Running Tests

```bash
./gradlew :app:testDebugUnitTest
```
