## ✨ What's New in Conduit DM

This release delivers Phase 5 enhancements and advanced Telegram download management:

- **Multi-Part TDLib Download Engine:** Persistent queue ordering, fair non-starving priority scheduling, global and per-file speed limits, automatic file classification, and reliable duplicate detection.
- **Embedded Proxy & Tunnel Engine:**
  - Direct Telegram proxies (`MTProto`, `SOCKS5`, `HTTP`, `HTTPS`).
  - Embedded `libbox` (`sing-box`) tunnel supporting `VLESS`, `VMess`, `Shadowsocks`, `Trojan`, `Hysteria2`, `TUIC`, and `WireGuard`.
  - Dedicated `VpnService` scoped to Conduit DM traffic by default, dual-stack IPv4/IPv6 support, configurable DNS/MTU, and config import from clipboard, files, Photo Picker QR images, and HTTPS subscriptions.
- **File Management & Security:** Android Keystore secret encryption, safe orphaned `.part` cleanup, and secure sharing via `FileProvider`.

### Requirements & Upgrade Notes

- **Minimum Android Version:** Android 8.0 (API 26) or higher.
- **Release Signing:** Official release APKs are signed with Conduit DM's official release signing key. If you previously installed a debug build or a build signed with a different key, uninstall the previous version before installing this release.
- **License:** Distributed under the **GNU GPLv3** license.
