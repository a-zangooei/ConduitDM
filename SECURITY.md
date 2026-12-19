# Security Policy & Architecture — Conduit DM

## Protections Implemented in Phase 1

1. **Android Keystore Credential Encryption**
   - Telegram API Hashes, MTProto secrets, proxy passwords, and tunnel URIs are encrypted via `CredentialVault` using `AndroidKeyStore` and `AES/GCM/NoPadding` (256-bit key, random per-value IV, 128-bit GCM auth tag).
   - Plaintext secrets are never stored in Room columns or SharedPreferences.

2. **Automatic Log Redaction**
   - `LogRedactor` executes before every write in `ConduitLogger`, scrubbing 32–64 char hex strings, `api_hash=`, `secret=`, `password=`, `passcode=`, `token=`, `auth_code=`, `Bearer` tokens, phone numbers, and URI userinfo credentials.

3. **Backup & Data Extraction Hardening**
   - `android:allowBackup="false"` in `AndroidManifest.xml`.
   - `backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude `conduit_dm.db`, WAL/SHM files, and `conduit_vault_prefs.xml`.

4. **Strict TLS & Zero Dynamic Code Loading**
   - No trust-all `TrustManager`, hostname verifier bypass, or cleartext debug exemptions are shipped.
   - No external `.dex`, `.jar`, or `.so` code is downloaded or executed at runtime.

5. **Path Confinement & Least-Privilege Permissions**
   - `PathConfinement.resolveSafeChild()` enforces canonical directory prefix checks to prevent path traversal during file deletion or resolution.
   - Uses app-scoped storage only; never requests `READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, or `MANAGE_EXTERNAL_STORAGE`.
   - Permissions requested: `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`.

6. **Zero Hardcoded Secrets**
   - No API keys, Telegram API credentials, or test tokens are embedded in source code or build artifacts.
