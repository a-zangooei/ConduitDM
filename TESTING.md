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
- `MIGRATION_2_3` SQL verification adding the 7 Phase 2 TDLib session/profile columns to `accounts`.

### 3. `ConduitRepositoryAndDiTest` (Robolectric)
- Verifies every repository interface implementation (`AccountRepositoryContract`, `DownloadRepositoryContract`, `DownloadHistoryRepositoryContract`, `ProxyRepositoryContract`, `ScheduleRepositoryContract`, `LogRepositoryContract`, `StatsRepositoryContract`, `SettingsRepositoryContract`).
- Verifies `ErrorHandler` typed mapping (`Validation`, `Network`, `EnginePending`, `Unknown`) and logging sink invocation.
- Verifies `AppContainer` DI graph initialization and `ConduitViewModelFactory` creation for all 10 ViewModels.

### 4. `ConduitNavigationTest` (Robolectric)
- Verifies route uniqueness across all 9 `ConduitDestination` items, primary/secondary partition completeness, and fallback resolution.
- Launches `MainActivity` via `ActivityScenario` and verifies clean creation and Dashboard startup without exceptions.

### 5. `ConduitTelegramAuthTest` (Robolectric + Fake Transport)
- Full phone authentication flow with dynamic `CodeDeliveryChannel` (`TELEGRAM_APP` → `SMS` resend), 2FA password hint/submission, and `GetMe` profile sync into Room.
- Error parsing & reducer verification for `PHONE_CODE_INVALID`, `PHONE_CODE_EXPIRED`, `PASSWORD_HASH_INVALID`, `FLOOD_WAIT_45` cooldown timestamps, and network interruption state transitions (`CONNECTED` → `DISCONNECTED` → `RECONNECTING`).
- QR login link emission, pure-JVM ZXing `QrMatrixEncoder` bitmap matrix generation, and clean cancellation.
- Multi-account isolation: distinct session directories, distinct 32-byte wrapped DB keys, independent Production/Test DC flags, and targeted logout directory wipe.
- `restoreAuthorizedSessions()` restoring only `AUTHORIZED` accounts with persisted wrapped DB keys.
- Expanded `LogRedactor` checks (`login_code=`, `code=`, `encryption_key=`, `db_key=`, `tg://login?token=`) and `CountryCodeCatalog.normalizePhone()`.

> **Live Network Testing Note:** Automated suites run offline using a deterministic fake `TelegramSessionTransport` so no credentials or OTPs are embedded in CI. End-to-end live Telegram login (Production or Test DC) must be executed manually on a physical device or streaming emulator using your own API ID and API Hash from `my.telegram.org`.

## Running Tests

```bash
./gradlew :app:testDebugUnitTest
```

