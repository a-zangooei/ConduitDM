# Testing Guide — Conduit DM

## Strategy

Conduit DM uses fast local JVM unit tests (and optional Robolectric tests for Android components) rather than slow instrumented tests requiring an emulator.

## Phase 1 Unit Test Coverage

`ConduitCoreUnitTest` covers pure domain and security logic:

- **`LogRedactor`**: Verifies scrubbing of 32-char hex API hashes, `password=`, `secret=`, `auth_code=`, `Bearer` tokens, phone numbers (`+1...`), and URI userinfo credentials (`scheme://user:pass@host`).
- **`ProxyUriParser`**: Verifies `tg://proxy`, `https://t.me/proxy`, `socks5://`, `http://`, `vless://`, `vmess://`, missing schemes, and unsupported schemes.
- **`CredentialValidator`**: Verifies API ID positive integers, 32-char hex API Hash checks, host validation, and port bounds (`1..65535`).
- **`PathConfinement`**: Confirms normal relative filenames stay inside the managed folder and rejects `../`, absolute paths, and null bytes.
- **`ScheduleEvaluator`**: Verifies same-day windows, overnight windows (`23:00 → 05:00`), and day-of-week masks.
- **`Formatters`**: Verifies byte formatting, speed formatting, minute-of-day formatting, and secret/phone masking.

## Running Tests

```bash
./gradlew :app:testDebugUnitTest
```

## Limitations

- Android Keystore round-trip verification (`CredentialVault.checkHealth()`) requires a real Android device/emulator Keystore daemon and is verified at runtime via the Dashboard and Settings diagnostics cards.
- Real TCP reachability probes require network access and are executed on demand inside the Proxies screen.
