# Security Policy & Architecture — Conduit DM

## Protections Implemented (Phase 1 – Phase 4)

1. **Android Keystore Credential & Session Key Encryption**
   - Telegram API Hashes, MTProto secrets, proxy passwords, and tunnel URIs are encrypted via `CredentialVault` using `AndroidKeyStore` and `AES/GCM/NoPadding` (256-bit key, random per-value IV, 128-bit GCM auth tag).
   - Each TDLib account database is encrypted at rest using a unique random 32-byte key (`SessionKeyManager`, `SecureRandom`) wrapped by `CredentialVault`. Plaintext keys and API hashes are cleared from `pendingParams` in memory immediately after TDLib initialization.

2. **Isolated No-Backup TDLib Session Directories**
   - Every account stores its `db/` and `files/` subdirectories under `noBackupFilesDir/tdlib/<sessionDirName>/`, preventing cross-account contamination and cloud backups.
   - Logging out removes only the target account's directory and clears its wrapped DB key without affecting sibling accounts.

3. **TDLib Verbosity Suppression & Automatic Log Redaction**
   - `TdlibRealTransport` immediately executes `TdApi.SetLogVerbosityLevel(0)` and suppresses fatal/exception log callbacks to prevent internal TDLib dumps.
   - `LogRedactor` executes before every write in `ConduitLogger`, scrubbing 32–64 char hex strings, `api_hash=`, `secret=`, `password=`, `passcode=`, `token=`, `auth_code=`, `login_code=`, `code=`, `encryption_key=`, `db_key=`, `tg://login?token=...`, `Bearer` tokens, phone numbers, and URI userinfo credentials.

4. **Backup & Data Extraction Hardening**
   - `android:allowBackup="false"` in `AndroidManifest.xml`.
   - `backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude `conduit_dm.db`, WAL/SHM files, and `conduit_vault_prefs.xml`.

5. **Safe File Handling, Path Confinement & Honest Integrity Verification**
   - `ChunkPlanner.sanitizeFileName()` strips path separators and control characters; `PathConfinement.resolveSafeChild()` enforces canonical directory prefix checks prior to every file read, write, export, or deletion.
   - Active downloads write strictly to temporary `.part` files using positional `FileChannel.write(buf, offset)` calls. Only after zero-gap/overlap chunk verification, exact byte-size validation, and streaming local SHA-256 (`128 KiB` buffer) succeed is the file atomically renamed to its final path.
   - **Honest Integrity Disclosure:** Telegram does not provide a trustworthy source SHA-256 checksum for downloaded files. Conduit DM computes and stores a **local SHA-256** and explicitly labels it as `"Size & range verified · Local SHA-256 (no source hash provided by Telegram)"`.

6. **FileProvider Sharing, Zero-Permission Export & Least-Privilege Permissions**
   - Opening and sharing downloaded files with external apps uses a non-exported `androidx.core.content.FileProvider` (`${applicationId}.fileprovider`, `grantUriPermissions="true"`) scoped strictly to `Download/ConduitDM/` and `downloads/ConduitDM/` (`res/xml/file_paths.xml`).
   - Exporting completed downloads to public storage uses `MediaStore.Downloads` (`Downloads/ConduitDM/`, `IS_PENDING` atomic publish) on API 29+ and returns a Storage Access Framework (`ActivityResultContracts.CreateDocument`) fallback on API 26–28. Optional custom category copies use persistable `OpenDocumentTree` URIs with streaming `128 KiB` writes and failure cleanup.
   - Zero broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `MANAGE_EXTERNAL_STORAGE`) are requested — verified automatically by `ConduitDownloadManagementTest.manifest_declaresFileProviderAndZeroBroadStoragePermissions`.
   - Duplicate detection never treats identical filenames alone as proof of duplication (`uniqueFileId` → optional local SHA-256 → specific MIME + exact size explicitly marked *not content-verified*).
   - Orphaned `.part` cleanup protects all temporary files referenced by queued, active, preparing, verifying, or paused tasks.
   - Permissions requested: `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`.

7. **Android 14/15+ Foreground Service Compliance**
   - `DownloadForegroundService` declares `android:foregroundServiceType="dataSync"`, `android:exported="false"`, and is never illegally launched from boot or silent background workers; `DownloadRecoveryWorker` safely reconciles orphaned tasks to `PAUSED` until resumed.

8. **Strict TLS, Zero Dynamic Code Loading & Zero Hardcoded Secrets**
   - No trust-all `TrustManager`, hostname verifier bypass, cleartext debug exemptions, dynamic executable loading, or hardcoded API credentials exist anywhere in the codebase.
