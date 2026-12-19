# Security Policy & Architecture — Conduit DM

## Protections Implemented (Phase 1 & Phase 2)

1. **Android Keystore Credential & Session Key Encryption**
   - Telegram API Hashes, MTProto secrets, proxy passwords, and tunnel URIs are encrypted via `CredentialVault` using `AndroidKeyStore` and `AES/GCM/NoPadding` (256-bit key, random per-value IV, 128-bit GCM auth tag).
   - Each TDLib account database is encrypted at rest using a unique random 32-byte key (`SessionKeyManager`, `SecureRandom`) wrapped by `CredentialVault`. Plaintext keys and API hashes are cleared from `pendingParams` in memory immediately after TDLib initialization.

2. **Isolated No-Backup TDLib Session Directories**
   - Every account stores its `db/` and `files/` subdirectories under `noBackupFilesDir/tdlib/<sessionDirName>/`, preventing cross-account contamination and cloud backups.
   - Logging out removes only the target account's directory and clears its wrapped DB key without affecting sibling accounts.

3. **TDLib Verbosity Suppression & Automatic Log Redaction**
   - `TdlibRealTransport` immediately executes `TdApi.SetLogVerbosityLevel(0)` and suppresses the fatal/exception log callbacks to prevent internal TDLib dumps.
   - `LogRedactor` executes before every write in `ConduitLogger`, scrubbing 32–64 char hex strings, `api_hash=`, `secret=`, `password=`, `passcode=`, `token=`, `auth_code=`, `login_code=`, `code=`, `encryption_key=`, `db_key=`, `tg://login?token=...`, `Bearer` tokens, phone numbers, and URI userinfo credentials.

4. **Backup & Data Extraction Hardening**
   - `android:allowBackup="false"` in `AndroidManifest.xml`.
   - `backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude `conduit_dm.db`, WAL/SHM files, and `conduit_vault_prefs.xml`.

5. **Strict TLS & Zero Dynamic Code Loading**
   - No trust-all `TrustManager`, hostname verifier bypass, or cleartext debug exemptions are shipped.
   - No external `.dex`, `.jar`, or `.so` code is downloaded or executed at runtime.

6. **Path Confinement & Least-Privilege Permissions**
   - `PathConfinement.resolveSafeChild()` enforces canonical directory prefix checks to prevent path traversal during file deletion or resolution.
   - Uses app-scoped storage only; never requests `READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, or `MANAGE_EXTERNAL_STORAGE`.
   - Permissions requested: `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`.

7. **Zero Hardcoded Secrets**
   - No API keys, Telegram API credentials, or test tokens are embedded in source code or build artifacts.

