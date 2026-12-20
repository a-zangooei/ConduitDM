# Privacy Policy — Conduit DM

**Last Updated:** 2026-12-20

Conduit DM is an independent, local-first Android Telegram Download Manager. It does not operate a developer backend, does not include analytics or advertising SDKs, and does not sell or share personal data.

## 1. Data Stored Locally on Your Device
- **Telegram Credentials & Sessions:** Your user-provided API ID, API Hash, and per-account 32-byte TDLib database encryption keys are encrypted via **Android Keystore (`AES/GCM/NoPadding`)**. TDLib session files live strictly inside isolated `noBackupFilesDir/tdlib/` directories.
- **Proxy & Tunnel Configurations:** Proxy passwords, tunnel configurations, and subscription URLs are encrypted at rest with Android Keystore before storage in the local Room database (`conduit_dm.db`).
- **Downloads & Metadata:** Downloaded files, `.part` resume buffers, chunk manifests, schedules, rules, statistics, and diagnostic logs remain strictly on your device inside app-scoped storage (unless you explicitly export a file via `MediaStore.Downloads`, share via `FileProvider`, or configure a Storage Access Framework folder).
- **Cloud Backup Exclusion:** `android:allowBackup="false"` and explicit `backup_rules.xml` / `data_extraction_rules.xml` rules prevent `conduit_dm.db`, Keystore preferences, TDLib sessions, and `libbox` working state from uploading to cloud backups or device transfers.

## 2. Network Traffic Paths
- **Telegram Servers:** When authenticated, Conduit DM connects directly to Telegram's servers (or through a proxy/tunnel you explicitly configure) via the bundled TDLib (`1.8.72`) client.
- **Proxy & Tunnel Endpoints:** Outbound proxy/tunnel traffic connects only to endpoints you configure. When using the embedded `libbox` VPN tunnel, routing is scoped strictly to **Conduit DM traffic only** by default (`addAllowedApplication`).
- **HTTPS Subscriptions:** Fetching a proxy subscription performs a direct HTTPS-only request to the URL you enter. Local, loopback, private, CGNAT, link-local, and IPv6 unique-local addresses are blocked.

## 3. Permissions Used
- `INTERNET` / `ACCESS_NETWORK_STATE`: Required for Telegram transfers, proxy probing, and network condition checks.
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` / `FOREGROUND_SERVICE_SPECIAL_USE`: Keeps active user-visible downloads and the per-app VPN tunnel running reliably.
- `RECEIVE_BOOT_COMPLETED`: Reconciles scheduled downloads after device restarts via `WorkManager`.
- `POST_NOTIFICATIONS` *(runtime, optional on Android 13+)*: Displays download progress and configurable event alerts (controllable per event in Settings).
- `WAKE_LOCK` *(added by AndroidX WorkManager)*: Supports deferrable scheduled background execution.
- **Permissions NOT Requested:** Zero broad storage permissions (`READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `MANAGE_EXTERNAL_STORAGE`), zero `CAMERA` permission (QR import uses Android Photo Picker), and zero exact alarm permissions (`SCHEDULE_EXACT_ALARM`, `USE_EXACT_ALARM`).

## 4. Logs, Redaction & Exports
- Diagnostic logs stay local on your device and are automatically scrubbed by `LogRedactor` (redacting API hashes, passwords, tokens, auth codes, encryption keys, phone numbers, URI credentials, and `tg://login?token=...`) before storage, display, clipboard copy, `.log`/`.json` export, or notification posting.
- Exporting logs or proxy configs happens only when you explicitly trigger an export action. Proxy exports default to redacted summaries.

## 5. Deleting Your Data
- **Logout:** Signing out of a Telegram account deletes that account's isolated TDLib directory and wrapped DB key.
- **Logs & History:** Logs and individual downloads/partials can be cleared directly inside the Logs, Downloads, and File Manager screens.
- **Full Removal:** Uninstalling Conduit DM or clearing app storage removes the database, encrypted vault keys, sessions, and app-scoped downloads.

For implementation details on encryption, redaction, and network confinement, see [`SECURITY.md`](SECURITY.md).
