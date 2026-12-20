# Security Policy & Architecture — Conduit DM

## Implemented Security Protections

1. **Android Keystore Credential & Session Key Encryption**
   - Telegram API Hashes, MTProto secrets, proxy passwords, full tunnel configurations (`configEncrypted`), and subscription URLs (`subscriptionUrlEncrypted`) are encrypted via `CredentialVault` using `AndroidKeyStore` and `AES/GCM/NoPadding` (256-bit key, random per-value IV, 128-bit GCM authentication tag).
   - Each TDLib account database is encrypted at rest using a unique random 32-byte key (`SessionKeyManager`, `SecureRandom`) wrapped by `CredentialVault`. Plaintext keys and API hashes are cleared from `pendingParams` in memory immediately after TDLib initialization.

2. **Isolated No-Backup TDLib Session Directories**
   - Every account stores its `db/` and `files/` subdirectories under `noBackupFilesDir/tdlib/<sessionDirName>/`, preventing cross-account contamination and cloud backups.
   - Logging out removes only the target account's directory and clears its wrapped DB key without affecting sibling accounts.

3. **TDLib Verbosity Suppression & Automatic Log Redaction**
   - `TdlibRealTransport` immediately executes `TdApi.SetLogVerbosityLevel(0)` and suppresses fatal/exception log callbacks to prevent internal TDLib dumps.
   - `ConduitVpnService` suppresses raw `libbox` debug lines (`writeDebugMessage`) and omits endpoint credentials from notifications and logs.
   - `LogRedactor` runs before every write in `ConduitLogger` (scrubbing `message`, `component`, `event`, `errorCode`, and `diagnosticContext`), before every `.log`/`.json` export in `LogFormatterAndFilter`, and before posting event notifications in `ConduitNotificationCoordinator`. It redacts 32–64 character hex strings, `api_hash=`, `secret=`, `password=`, `passcode=`, `token=`, `auth_code=`, `login_code=`, `code=`, `encryption_key=`, `db_key=`, `tg://login?token=...`, `Bearer` tokens, phone numbers, and URI userinfo credentials.

4. **Backup & Data Extraction Hardening**
   - `android:allowBackup="false"` in `AndroidManifest.xml`.
   - `backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude `conduit_dm.db`, WAL/SHM files, and `conduit_vault_prefs.xml`. `libbox` working state lives in `noBackupFilesDir/singbox/`.

5. **Safe File Handling, Path Confinement & Honest Integrity Verification**
   - `ChunkPlanner.sanitizeFileName()` strips path separators and control characters; `PathConfinement.resolveSafeChild()` enforces canonical directory prefix checks prior to every file read, write, export, or deletion.
   - Active downloads write strictly to temporary `.part` files using positional `FileChannel.write(buf, offset)` calls. Only after zero-gap/overlap chunk verification, exact byte-size validation, and streaming local SHA-256 (`128 KiB` buffer) succeed is the file atomically renamed to its final path.
   - **Honest Integrity Disclosure:** Telegram does not provide a trustworthy source SHA-256 checksum for downloaded files. Conduit DM computes and stores a **local SHA-256** digest and labels it explicitly as `"Size & range verified · Local SHA-256 (no source hash provided by Telegram)"`.

6. **Embedded Tunnel, `VpnService` & Failover Hardening**
   - **Per-App Routing Scope:** `ConduitVpnService` is declared `android:exported="false"` with `android.permission.BIND_VPN_SERVICE` and routes **only Conduit DM traffic** by default via `VpnService.Builder.addAllowedApplication(packageName)` to avoid unexpected system-wide traffic interception.
   - **Routing Loop Prevention:** Outbound tunnel sockets are protected via `VpnService.protect(fd)` inside `PlatformInterface.autoDetectInterfaceControl(fd)`.
   - **Dual-Stack & Configurable DNS:** Configures IPv4 (`172.19.0.1/30`) + optional IPv6 (`fdfe:dcba:9876::1/126`) and user-configured primary/fallback DNS (with safe IP bootstrap for DoH/DoT hostnames). No `external_controller` listener or script hooks are emitted by `SingBoxConfigBuilder`.
   - **Strict Import & Subscription Validation:** `ProxyConfigCodec` performs pure data parsing only (zero script execution) and rejects null bytes, script markers (`<script`, `javascript:`, `eval(`, `exec(`, `runtime.getruntime`), malformed hosts/UUIDs/MTProto secrets, and payloads > `1 MiB` or > `200` entries. `SubscriptionFetcher` enforces **HTTPS-only**, sets `ConduitDM/${BuildConfig.VERSION_NAME}` as `User-Agent`, blocks loopback/private/link-local/CGNAT/IPv6-ULA targets (`localhost`, `127.0.0.1`, `::1`, `0.0.0.0`, `169.254.x.x`, `10.x.x.x`, `100.64–127.x.x`, `172.16–31.x.x`, `192.168.x.x`, `fc00::/7`, `fe80::/10`), and re-validates every redirect (max 3).
   - **Tunnel Error Redaction:** `ConduitVpnService` scrubs exception messages through `LogRedactor.redact(...)` before publishing `TunnelState.Error(...)`.
   - **Export Redaction:** Proxy exports default to a redacted summary (`[redacted]`); exporting full credentials requires explicit user selection.
   - **Failover & Lease Isolation:** Active TCP/UDP/MTProto sockets never claim seamless mid-stream migration. During failover, new chunk dispatches hold via `DownloadFailoverGate`, `TdlibFileDownloadCoordinator` releases only task-scoped leases without disrupting unrelated transfers sharing the same TDLib `fileId`, completed chunks remain intact, Telegram connectivity is verified (`TELEGRAM_VERIFIED`) before resuming incomplete chunks, and anti-flap cooldowns guard against rotation thrashing.

7. **Zero-Permission Media, FileProvider Sharing & Least-Privilege Permissions**
   - Opening and sharing downloaded files with external apps uses a non-exported `androidx.core.content.FileProvider` (`${applicationId}.fileprovider`, `grantUriPermissions="true"`) scoped strictly to `Download/ConduitDM/` and `downloads/ConduitDM/` (`res/xml/file_paths.xml`).
   - QR code import uses Android's zero-permission Photo Picker (`ActivityResultContracts.PickVisualMedia`) + ZXing `MultiFormatReader` (safe `<= 1024px` downsampling) — **no `CAMERA` permission requested**.
   - Exporting completed downloads to public storage uses `MediaStore.Downloads` (`Downloads/ConduitDM/`, `IS_PENDING` atomic publish) on API 29+ and returns a Storage Access Framework (`ActivityResultContracts.CreateDocument`) fallback on API 26–28.
   - Zero broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `MANAGE_EXTERNAL_STORAGE`), zero `CAMERA` permission, and zero exact alarm permissions (`SCHEDULE_EXACT_ALARM`, `USE_EXACT_ALARM`) are requested.
   - App permissions declared in `AndroidManifest.xml`: `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_SPECIAL_USE`, `RECEIVE_BOOT_COMPLETED`, `POST_NOTIFICATIONS` (AndroidX merges `WAKE_LOCK` and `DYNAMIC_RECEIVER_NOTEXPORTED_PERMISSION`).

8. **Android Foreground Service & Background Compliance**
   - `DownloadForegroundService` declares `android:foregroundServiceType="dataSync"`, `android:exported="false"`.
   - `ConduitVpnService` declares `android:foregroundServiceType="specialUse"` (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`), `android:exported="false"`, `android:permission="android.permission.BIND_VPN_SERVICE"`.
   - `ScheduleSystemBroadcastReceiver` is declared `android:exported="false"` and delegates reboot/timezone/time-change reconciliation to deferrable `WorkManager` (`ScheduledDownloadWorker`).
   - On process restart, `SingBoxTunnelEngine.reconcileAfterRestart()` clears stale `isActiveTunnel` / `lastActiveTunnelId` flags so the UI never displays a false active tunnel.

9. **Strict TLS, Zero Dynamic Code Loading & Signed Releases**
   - No trust-all `TrustManager`, hostname verifier bypass, cleartext debug exemptions, dynamic executable loading, or hardcoded API credentials exist in the codebase.
   - Official GitHub Releases verify every APK via `apksigner verify` and every AAB via `jarsigner -verify` + `keytool -printcert -jarfile` + strict manifest entry validation, reject Android Debug signatures, and verify an identical signing certificate SHA-256 fingerprint across all distributed binaries (`scripts/release_verify.py`).
