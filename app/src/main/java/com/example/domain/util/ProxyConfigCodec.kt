package com.example.domain.util

import com.example.domain.model.ParsedProxyConfig
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.ProxySourceType
import com.example.domain.model.SubscriptionPreviewItem
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/**
 * Complete parser, validator, JSON serializer, and exporter for:
 * - Telegram proxies: MTProto, SOCKS5, HTTP, HTTPS
 * - Embedded sing-box tunnel protocols: VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, WireGuard
 *
 * Security guarantees:
 * - Pure data parsing only; never executes scripts or dynamic code.
 * - Rejects malformed hosts, out-of-range ports, null bytes, and script-like injection strings.
 * - Supports redacted vs explicit full-credential export.
 */
object ProxyConfigCodec {

  const val MAX_IMPORT_BYTES = 1024 * 1024 // 1 MiB
  const val MAX_IMPORT_ENTRIES = 200
  private val hexRegex = Regex("^[0-9a-fA-F]+$")
  private val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
  private val hostRegex = Regex("^[a-zA-Z0-9._:\\[\\]-]+$")
  private val forbiddenScriptMarkers = listOf("<script", "javascript:", "eval(", "exec(", "runtime.getruntime")

  fun parseAny(raw: String, sourceType: ProxySourceType = ProxySourceType.SHARE_LINK): Result<List<ParsedProxyConfig>> {
    val clean = raw.trim()
    if (clean.isEmpty()) {
      return Result.failure(IllegalArgumentException("Configuration input is empty."))
    }
    if (clean.length > MAX_IMPORT_BYTES) {
      return Result.failure(IllegalArgumentException("Configuration exceeds maximum 1 MiB limit."))
    }
    if (containsForbiddenScriptMarker(clean)) {
      return Result.failure(IllegalArgumentException("Rejected input containing unsupported script content."))
    }

    // 1. JSON sing-box config (full config or single outbound object)
    if (clean.startsWith("{")) {
      return parseSingBoxJson(clean, sourceType)
    }

    // 2. WireGuard INI config
    if (clean.contains("[Interface]", ignoreCase = true) && clean.contains("[Peer]", ignoreCase = true)) {
      return parseWireGuardIni(clean, sourceType).map { listOf(it) }
    }

    // 3. Single or multi-line share links (or Base64-encoded link list)
    val candidates = splitOrDecodeLines(clean)
    if (candidates.size == 1) {
      return parseShareLink(candidates.first(), sourceType).map { listOf(it) }
    }

    val parsed = mutableListOf<ParsedProxyConfig>()
    var lastError: Throwable? = null
    for (line in candidates.take(MAX_IMPORT_ENTRIES)) {
      parseShareLink(line, sourceType)
        .onSuccess { parsed.add(it) }
        .onFailure { lastError = it }
    }
    return if (parsed.isNotEmpty()) {
      Result.success(parsed)
    } else {
      Result.failure(lastError ?: IllegalArgumentException("No valid proxy or tunnel links found."))
    }
  }

  fun parsePreviewItems(raw: String, sourceType: ProxySourceType = ProxySourceType.SUBSCRIPTION): List<SubscriptionPreviewItem> {
    val clean = raw.trim()
    if (clean.isEmpty() || clean.length > MAX_IMPORT_BYTES) {
      return listOf(
        SubscriptionPreviewItem(
          id = 0,
          rawLine = clean.take(80),
          config = null,
          isValid = false,
          errorReason = if (clean.isEmpty()) "Empty payload" else "Payload exceeds 1 MiB limit",
          isSelected = false
        )
      )
    }
    if (containsForbiddenScriptMarker(clean)) {
      return listOf(
        SubscriptionPreviewItem(
          id = 0,
          rawLine = "[blocked]",
          config = null,
          isValid = false,
          errorReason = "Rejected unsupported script content",
          isSelected = false
        )
      )
    }

    if (clean.startsWith("{")) {
      return parseSingBoxJson(clean, sourceType).fold(
        onSuccess = { list ->
          list.mapIndexed { idx, cfg ->
            val validation = validate(cfg)
            SubscriptionPreviewItem(
              id = idx,
              rawLine = "${cfg.protocol.label} ${cfg.host}:${cfg.port}",
              config = cfg,
              isValid = validation.isSuccess,
              errorReason = validation.exceptionOrNull()?.message,
              isSelected = validation.isSuccess
            )
          }
        },
        onFailure = { err ->
          listOf(
            SubscriptionPreviewItem(
              id = 0,
              rawLine = clean.take(80),
              config = null,
              isValid = false,
              errorReason = err.message ?: "Invalid JSON config",
              isSelected = false
            )
          )
        }
      )
    }

    val lines = splitOrDecodeLines(clean).take(MAX_IMPORT_ENTRIES)
    return lines.mapIndexed { idx, line ->
      val res = parseShareLink(line, sourceType)
      val cfg = res.getOrNull()
      val validation = cfg?.let { validate(it) }
      val ok = cfg != null && validation?.isSuccess == true
      SubscriptionPreviewItem(
        id = idx,
        rawLine = line.take(96),
        config = cfg,
        isValid = ok,
        errorReason = res.exceptionOrNull()?.message ?: validation?.exceptionOrNull()?.message,
        isSelected = ok
      )
    }
  }

  fun parseShareLink(raw: String, sourceType: ProxySourceType = ProxySourceType.SHARE_LINK): Result<ParsedProxyConfig> {
    return parseShareLinkStructural(raw, sourceType).mapCatching { cfg ->
      validate(cfg).getOrThrow()
      cfg
    }
  }

  internal fun parseShareLinkStructural(raw: String, sourceType: ProxySourceType = ProxySourceType.SHARE_LINK): Result<ParsedProxyConfig> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Link is empty."))
    if (containsForbiddenScriptMarker(trimmed)) {
      return Result.failure(IllegalArgumentException("Rejected unsupported script marker."))
    }

    return runCatching {
      val schemeEnd = trimmed.indexOf("://")
      if (schemeEnd <= 0) throw IllegalArgumentException("Missing URI scheme (e.g. vless://, tg://proxy).")
      val scheme = trimmed.substring(0, schemeEnd).lowercase()

      when (scheme) {
        "tg" -> parseTelegramUri(trimmed, sourceType)
        "http", "https" -> {
          val uri = URI(trimmed)
          val host = uri.host?.lowercase().orEmpty()
          if (host in setOf("t.me", "telegram.me") && uri.path?.startsWith("/proxy") == true) {
            parseMtprotoQuery(uri.rawQuery.orEmpty(), trimmed, sourceType)
          } else if (host in setOf("t.me", "telegram.me") && uri.path?.startsWith("/socks") == true) {
            parseTelegramSocksQuery(uri.rawQuery.orEmpty(), trimmed, sourceType)
          } else {
            parseStandardProxyUri(uri, if (scheme == "https") ProxyProtocol.HTTPS else ProxyProtocol.HTTP, trimmed, sourceType)
          }
        }
        "socks5", "socks" -> parseStandardProxyUri(URI(trimmed), ProxyProtocol.SOCKS5, trimmed, sourceType)
        "vless" -> parseVlessUri(trimmed, sourceType)
        "vmess" -> parseVmessUri(trimmed, sourceType)
        "ss" -> parseShadowsocksUri(trimmed, sourceType)
        "trojan" -> parseTrojanUri(trimmed, sourceType)
        "hysteria2", "hy2" -> parseHysteria2Uri(trimmed, sourceType)
        "tuic" -> parseTuicUri(trimmed, sourceType)
        "wireguard", "wg" -> parseWireGuardUri(trimmed, sourceType)
        else -> throw IllegalArgumentException("Unsupported protocol scheme: $scheme")
      }
    }.mapCatching { cfg ->
      CredentialValidator.validateHost(cfg.host).getOrThrow()
      CredentialValidator.validatePort(cfg.port.toString()).getOrThrow()
      cfg
    }
  }

  private fun parseTelegramUri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val uri = URI(raw)
    return when (uri.host?.lowercase()) {
      "socks" -> parseTelegramSocksQuery(uri.rawQuery.orEmpty(), raw, sourceType)
      else -> parseMtprotoQuery(uri.rawQuery.orEmpty(), raw, sourceType)
    }
  }

  private fun parseMtprotoQuery(rawQuery: String, raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val params = parseQueryParams(rawQuery)
    val host = params["server"]?.trim().orEmpty()
    val port = params["port"]?.toIntOrNull() ?: throw IllegalArgumentException("MTProto link missing valid port.")
    val secret = params["secret"]?.trim().orEmpty()
    return ParsedProxyConfig(
      label = "MTProto $host",
      protocol = ProxyProtocol.MTPROTO,
      host = host,
      port = port,
      secret = secret,
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseTelegramSocksQuery(rawQuery: String, raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val params = parseQueryParams(rawQuery)
    val host = params["server"]?.trim().orEmpty()
    val port = params["port"]?.toIntOrNull() ?: throw IllegalArgumentException("SOCKS link missing valid port.")
    return ParsedProxyConfig(
      label = "SOCKS5 $host",
      protocol = ProxyProtocol.SOCKS5,
      host = host,
      port = port,
      username = params["user"].orEmpty(),
      password = params["pass"].orEmpty(),
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseStandardProxyUri(
    uri: URI,
    protocol: ProxyProtocol,
    raw: String,
    sourceType: ProxySourceType
  ): ParsedProxyConfig {
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else protocol.defaultPort
    val parts = uri.rawUserInfo?.split(":", limit = 2)
    val user = parts?.getOrNull(0)?.let(::urlDecode).orEmpty()
    val pass = parts?.getOrNull(1)?.let(::urlDecode).orEmpty()
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let(::urlDecode) ?: "${protocol.label} $host"
    return ParsedProxyConfig(
      label = label,
      protocol = protocol,
      host = host,
      port = port,
      username = user,
      password = pass,
      tlsEnabled = protocol == ProxyProtocol.HTTPS,
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseVlessUri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val uri = URI(raw)
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else ProxyProtocol.VLESS.defaultPort
    val uuid = uri.rawUserInfo?.let(::urlDecode).orEmpty().trim()
    val params = parseQueryParams(uri.rawQuery.orEmpty())
    val security = params["security"].orEmpty().lowercase()
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let(::urlDecode) ?: "VLESS $host"
    return ParsedProxyConfig(
      label = label,
      protocol = ProxyProtocol.VLESS,
      host = host,
      port = port,
      uuid = uuid,
      tlsEnabled = security == "tls" || security == "reality",
      serverName = params["sni"].orEmpty().ifBlank { params["peer"].orEmpty() },
      alpn = params["alpn"].orEmpty(),
      fingerprint = params["fp"].orEmpty(),
      allowInsecure = params["allowinsecure"] == "1" || params["allowinsecure"].equals("true", true),
      transportType = params["type"].orEmpty().lowercase().ifBlank { "tcp" },
      transportPath = params["path"].orEmpty(),
      transportHost = params["host"].orEmpty(),
      serviceName = params["servicename"].orEmpty(),
      flow = params["flow"].orEmpty(),
      realityPublicKey = params["pbk"].orEmpty(),
      realityShortId = params["sid"].orEmpty(),
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseVmessUri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val encoded = raw.substringAfter("://").trim()
    val decoded = decodeBase64Flexible(encoded)
      ?: throw IllegalArgumentException("VMess link is not valid Base64 JSON.")
    if (containsForbiddenScriptMarker(decoded)) {
      throw IllegalArgumentException("VMess payload rejected.")
    }
    val json = JSONObject(decoded)
    val host = json.optString("add").trim()
    val port = json.optString("port").toIntOrNull() ?: json.optInt("port", 0)
    val uuid = json.optString("id").trim()
    val tls = json.optString("tls").equals("tls", ignoreCase = true)
    val net = json.optString("net", "tcp").lowercase().ifBlank { "tcp" }
    val label = json.optString("ps").trim().ifBlank { "VMess $host" }
    return ParsedProxyConfig(
      label = label,
      protocol = ProxyProtocol.VMESS,
      host = host,
      port = port,
      uuid = uuid,
      cipher = json.optString("scy", json.optString("cipher", "auto")).ifBlank { "auto" },
      alterId = json.optString("aid").toIntOrNull() ?: json.optInt("aid", 0),
      tlsEnabled = tls,
      serverName = json.optString("sni").ifBlank { json.optString("host") },
      alpn = json.optString("alpn"),
      fingerprint = json.optString("fp"),
      transportType = net,
      transportPath = json.optString("path"),
      transportHost = json.optString("host"),
      serviceName = if (net == "grpc") json.optString("path") else "",
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseShadowsocksUri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val afterScheme = raw.substringAfter("://")
    val fragment = afterScheme.substringAfter("#", "").takeIf { afterScheme.contains("#") }?.let(::urlDecode).orEmpty()
    val body = afterScheme.substringBefore("#").trim()

    val method: String
    val password: String
    val host: String
    val port: Int

    if (body.contains("@")) {
      // SIP002: base64(method:password)@host:port or plaintext method:password@host:port
      val userPart = body.substringBefore("@")
      val hostPort = body.substringAfter("@").substringBefore("/").substringBefore("?")
      val creds = if (userPart.contains(":")) userPart else (decodeBase64Flexible(userPart)
        ?: throw IllegalArgumentException("Invalid Shadowsocks Base64 credentials."))
      val credParts = creds.split(":", limit = 2)
      if (credParts.size < 2) throw IllegalArgumentException("Shadowsocks credentials must be method:password.")
      method = urlDecode(credParts[0]).trim()
      password = urlDecode(credParts[1])
      val hp = parseHostPort(hostPort)
      host = hp.first
      port = hp.second
    } else {
      // Legacy: base64(method:password@host:port)
      val decoded = decodeBase64Flexible(body)
        ?: throw IllegalArgumentException("Invalid legacy Shadowsocks Base64 link.")
      val creds = decoded.substringBeforeLast("@")
      val hostPort = decoded.substringAfterLast("@")
      val credParts = creds.split(":", limit = 2)
      if (credParts.size < 2) throw IllegalArgumentException("Shadowsocks link missing method or password.")
      method = credParts[0].trim()
      password = credParts[1]
      val hp = parseHostPort(hostPort)
      host = hp.first
      port = hp.second
    }

    return ParsedProxyConfig(
      label = fragment.ifBlank { "Shadowsocks $host" },
      protocol = ProxyProtocol.SHADOWSOCKS,
      host = host,
      port = port,
      cipher = method,
      password = password,
      secret = password,
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseTrojanUri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val uri = URI(raw)
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else ProxyProtocol.TROJAN.defaultPort
    val password = uri.rawUserInfo?.let(::urlDecode).orEmpty()
    val params = parseQueryParams(uri.rawQuery.orEmpty())
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let(::urlDecode) ?: "Trojan $host"
    return ParsedProxyConfig(
      label = label,
      protocol = ProxyProtocol.TROJAN,
      host = host,
      port = port,
      password = password,
      tlsEnabled = true,
      serverName = params["sni"].orEmpty().ifBlank { params["peer"].orEmpty() },
      alpn = params["alpn"].orEmpty(),
      fingerprint = params["fp"].orEmpty(),
      allowInsecure = params["allowinsecure"] == "1" || params["allowinsecure"].equals("true", true),
      transportType = params["type"].orEmpty().lowercase().ifBlank { "tcp" },
      transportPath = params["path"].orEmpty(),
      transportHost = params["host"].orEmpty(),
      serviceName = params["servicename"].orEmpty(),
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseHysteria2Uri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val normalized = if (raw.lowercase().startsWith("hy2://")) "hysteria2://${raw.substring(6)}" else raw
    val uri = URI(normalized)
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else ProxyProtocol.HYSTERIA2.defaultPort
    val password = uri.rawUserInfo?.let(::urlDecode).orEmpty()
    val params = parseQueryParams(uri.rawQuery.orEmpty())
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let(::urlDecode) ?: "Hysteria2 $host"
    return ParsedProxyConfig(
      label = label,
      protocol = ProxyProtocol.HYSTERIA2,
      host = host,
      port = port,
      password = password,
      tlsEnabled = true,
      serverName = params["sni"].orEmpty(),
      allowInsecure = params["insecure"] == "1" || params["insecure"].equals("true", true),
      obfsType = params["obfs"].orEmpty(),
      obfsPassword = params["obfs-password"].orEmpty(),
      alpn = params["alpn"].orEmpty(),
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseTuicUri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val uri = URI(raw)
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else ProxyProtocol.TUIC.defaultPort
    val parts = uri.rawUserInfo?.split(":", limit = 2)
    val uuid = parts?.getOrNull(0)?.let(::urlDecode).orEmpty()
    val password = parts?.getOrNull(1)?.let(::urlDecode).orEmpty()
    val params = parseQueryParams(uri.rawQuery.orEmpty())
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let(::urlDecode) ?: "TUIC $host"
    return ParsedProxyConfig(
      label = label,
      protocol = ProxyProtocol.TUIC,
      host = host,
      port = port,
      uuid = uuid,
      password = password,
      tlsEnabled = true,
      serverName = params["sni"].orEmpty(),
      alpn = params["alpn"].orEmpty().ifBlank { "h3" },
      allowInsecure = params["allow_insecure"] == "1" || params["allowinsecure"] == "1",
      congestionControl = params["congestion_control"].orEmpty().ifBlank { "bbr" },
      udpRelayMode = params["udp_relay_mode"].orEmpty().ifBlank { "native" },
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseWireGuardUri(raw: String, sourceType: ProxySourceType): ParsedProxyConfig {
    val uri = URI(raw)
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else ProxyProtocol.WIREGUARD.defaultPort
    val privateKey = uri.rawUserInfo?.let(::urlDecode).orEmpty()
    val params = parseQueryParams(uri.rawQuery.orEmpty())
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let(::urlDecode) ?: "WireGuard $host"
    return ParsedProxyConfig(
      label = label,
      protocol = ProxyProtocol.WIREGUARD,
      host = host,
      port = port,
      wgPrivateKey = privateKey,
      wgPeerPublicKey = params["publickey"].orEmpty().ifBlank { params["pubkey"].orEmpty() },
      wgPreSharedKey = params["presharedkey"].orEmpty().ifBlank { params["psk"].orEmpty() },
      wgLocalAddress = params["address"].orEmpty().ifBlank { "10.0.0.2/32" },
      wgMtu = params["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1420,
      wgReserved = params["reserved"].orEmpty(),
      rawSourceUri = raw,
      sourceType = sourceType
    )
  }

  private fun parseWireGuardIni(ini: String, sourceType: ProxySourceType): Result<ParsedProxyConfig> = runCatching {
    var section = ""
    val iface = mutableMapOf<String, String>()
    val peer = mutableMapOf<String, String>()
    ini.lineSequence().forEach { rawLine ->
      val line = rawLine.substringBefore("#").trim()
      if (line.isEmpty()) return@forEach
      when {
        line.equals("[Interface]", ignoreCase = true) -> section = "iface"
        line.equals("[Peer]", ignoreCase = true) -> section = "peer"
        line.contains("=") -> {
          val k = line.substringBefore("=").trim().lowercase()
          val v = line.substringAfter("=").trim()
          if (section == "iface") iface[k] = v
          else if (section == "peer") peer[k] = v
        }
      }
    }
    val endpoint = peer["endpoint"] ?: throw IllegalArgumentException("WireGuard config missing Peer Endpoint.")
    val (host, port) = parseHostPort(endpoint)
    val cfg = ParsedProxyConfig(
      label = "WireGuard $host",
      protocol = ProxyProtocol.WIREGUARD,
      host = host,
      port = port,
      wgPrivateKey = iface["privatekey"].orEmpty(),
      wgLocalAddress = iface["address"].orEmpty().substringBefore(",").trim().ifBlank { "10.0.0.2/32" },
      wgMtu = iface["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1420,
      wgPeerPublicKey = peer["publickey"].orEmpty(),
      wgPreSharedKey = peer["presharedkey"].orEmpty(),
      sourceType = sourceType
    )
    validate(cfg).getOrThrow()
    cfg
  }

  private fun parseSingBoxJson(raw: String, sourceType: ProxySourceType): Result<List<ParsedProxyConfig>> = runCatching {
    val root = JSONObject(raw)
    val outbounds = root.optJSONArray("outbounds")
    val objects = if (outbounds != null) {
      (0 until outbounds.length()).mapNotNull { outbounds.optJSONObject(it) }
    } else {
      listOf(root)
    }

    val skipTypes = setOf("direct", "block", "dns", "selector", "urltest")
    val results = mutableListOf<ParsedProxyConfig>()
    for (obj in objects.take(MAX_IMPORT_ENTRIES)) {
      val type = obj.optString("type").lowercase()
      if (type in skipTypes || type.isBlank()) continue
      val cfg = parseSingBoxOutboundObject(obj, type, sourceType) ?: continue
      if (validate(cfg).isSuccess) results.add(cfg)
    }
    if (results.isEmpty()) {
      throw IllegalArgumentException("No supported sing-box outbound entries found in JSON.")
    }
    results
  }

  private fun parseSingBoxOutboundObject(
    obj: JSONObject,
    type: String,
    sourceType: ProxySourceType
  ): ParsedProxyConfig? {
    val host = obj.optString("server").trim()
    val port = obj.optInt("server_port", 0)
    val tag = obj.optString("tag").trim()
    val tls = obj.optJSONObject("tls")
    val transport = obj.optJSONObject("transport")
    val reality = tls?.optJSONObject("reality")
    val utls = tls?.optJSONObject("utls")
    val alpnArray = tls?.optJSONArray("alpn")
    val alpn = if (alpnArray != null) {
      (0 until alpnArray.length()).map { alpnArray.optString(it) }.filter { it.isNotBlank() }.joinToString(",")
    } else ""

    val commonTls = tls?.optBoolean("enabled", false) ?: false
    val commonSni = tls?.optString("server_name").orEmpty()
    val commonInsecure = tls?.optBoolean("insecure", false) ?: false
    val commonFp = utls?.optString("fingerprint").orEmpty()
    val tType = transport?.optString("type").orEmpty().lowercase().ifBlank { "tcp" }
    val tPath = transport?.optString("path").orEmpty()
    val tService = transport?.optString("service_name").orEmpty()
    val headers = transport?.optJSONObject("headers")
    val tHost = headers?.optString("Host").orEmpty()

    return when (type) {
      "vless" -> ParsedProxyConfig(
        label = tag.ifBlank { "VLESS $host" },
        protocol = ProxyProtocol.VLESS,
        host = host,
        port = port,
        uuid = obj.optString("uuid"),
        flow = obj.optString("flow"),
        tlsEnabled = commonTls,
        serverName = commonSni,
        alpn = alpn,
        fingerprint = commonFp,
        allowInsecure = commonInsecure,
        realityPublicKey = reality?.optString("public_key").orEmpty(),
        realityShortId = reality?.optString("short_id").orEmpty(),
        transportType = tType,
        transportPath = tPath,
        transportHost = tHost,
        serviceName = tService,
        sourceType = sourceType
      )
      "vmess" -> ParsedProxyConfig(
        label = tag.ifBlank { "VMess $host" },
        protocol = ProxyProtocol.VMESS,
        host = host,
        port = port,
        uuid = obj.optString("uuid"),
        cipher = obj.optString("security", "auto"),
        alterId = obj.optInt("alter_id", 0),
        tlsEnabled = commonTls,
        serverName = commonSni,
        alpn = alpn,
        fingerprint = commonFp,
        allowInsecure = commonInsecure,
        transportType = tType,
        transportPath = tPath,
        transportHost = tHost,
        serviceName = tService,
        sourceType = sourceType
      )
      "shadowsocks" -> ParsedProxyConfig(
        label = tag.ifBlank { "Shadowsocks $host" },
        protocol = ProxyProtocol.SHADOWSOCKS,
        host = host,
        port = port,
        cipher = obj.optString("method", "aes-256-gcm"),
        password = obj.optString("password"),
        secret = obj.optString("password"),
        sourceType = sourceType
      )
      "trojan" -> ParsedProxyConfig(
        label = tag.ifBlank { "Trojan $host" },
        protocol = ProxyProtocol.TROJAN,
        host = host,
        port = port,
        password = obj.optString("password"),
        tlsEnabled = true,
        serverName = commonSni,
        alpn = alpn,
        fingerprint = commonFp,
        allowInsecure = commonInsecure,
        transportType = tType,
        transportPath = tPath,
        transportHost = tHost,
        serviceName = tService,
        sourceType = sourceType
      )
      "hysteria2" -> {
        val obfs = obj.optJSONObject("obfs")
        ParsedProxyConfig(
          label = tag.ifBlank { "Hysteria2 $host" },
          protocol = ProxyProtocol.HYSTERIA2,
          host = host,
          port = port,
          password = obj.optString("password"),
          tlsEnabled = true,
          serverName = commonSni,
          alpn = alpn,
          allowInsecure = commonInsecure,
          obfsType = obfs?.optString("type").orEmpty(),
          obfsPassword = obfs?.optString("password").orEmpty(),
          sourceType = sourceType
        )
      }
      "tuic" -> ParsedProxyConfig(
        label = tag.ifBlank { "TUIC $host" },
        protocol = ProxyProtocol.TUIC,
        host = host,
        port = port,
        uuid = obj.optString("uuid"),
        password = obj.optString("password"),
        tlsEnabled = true,
        serverName = commonSni,
        alpn = alpn.ifBlank { "h3" },
        allowInsecure = commonInsecure,
        congestionControl = obj.optString("congestion_control", "bbr"),
        udpRelayMode = obj.optString("udp_relay_mode", "native"),
        sourceType = sourceType
      )
      "wireguard" -> {
        val localAddrs = obj.optJSONArray("local_address")
        val localAddr = localAddrs?.optString(0).orEmpty().ifBlank { "10.0.0.2/32" }
        val reservedArr = obj.optJSONArray("reserved")
        val reserved = if (reservedArr != null) {
          (0 until reservedArr.length()).map { reservedArr.optInt(it) }.joinToString(",")
        } else ""
        ParsedProxyConfig(
          label = tag.ifBlank { "WireGuard $host" },
          protocol = ProxyProtocol.WIREGUARD,
          host = host,
          port = port,
          wgPrivateKey = obj.optString("private_key"),
          wgPeerPublicKey = obj.optString("peer_public_key"),
          wgPreSharedKey = obj.optString("pre_shared_key"),
          wgLocalAddress = localAddr,
          wgMtu = obj.optInt("mtu", 1420).coerceIn(1280, 1500),
          wgReserved = reserved,
          sourceType = sourceType
        )
      }
      "socks" -> ParsedProxyConfig(
        label = tag.ifBlank { "SOCKS5 $host" },
        protocol = ProxyProtocol.SOCKS5,
        host = host,
        port = port,
        username = obj.optString("username"),
        password = obj.optString("password"),
        sourceType = sourceType
      )
      "http" -> ParsedProxyConfig(
        label = tag.ifBlank { if (commonTls) "HTTPS $host" else "HTTP $host" },
        protocol = if (commonTls) ProxyProtocol.HTTPS else ProxyProtocol.HTTP,
        host = host,
        port = port,
        username = obj.optString("username"),
        password = obj.optString("password"),
        tlsEnabled = commonTls,
        sourceType = sourceType
      )
      else -> null
    }
  }

  fun validate(config: ParsedProxyConfig): Result<Unit> {
    val host = config.host.trim()
    if (host.isEmpty() || !hostRegex.matches(host) || host.length > 253) {
      return Result.failure(IllegalArgumentException("Enter a valid server hostname or IP address."))
    }
    if (config.port !in 1..65535) {
      return Result.failure(IllegalArgumentException("Port must be between 1 and 65535."))
    }
    if (containsForbiddenScriptMarker(config.label) || containsForbiddenScriptMarker(config.serverName)) {
      return Result.failure(IllegalArgumentException("Configuration contains unsupported characters."))
    }

    return when (config.protocol) {
      ProxyProtocol.MTPROTO -> {
        val s = config.secret.trim()
        if (s.isEmpty() || s.length < 16 || !hexRegex.matches(s)) {
          Result.failure(IllegalArgumentException("MTProto secret must be a valid hex string (at least 16 chars)."))
        } else Result.success(Unit)
      }
      ProxyProtocol.SOCKS5, ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> Result.success(Unit)
      ProxyProtocol.VLESS -> {
        if (!uuidRegex.matches(config.uuid.trim())) {
          Result.failure(IllegalArgumentException("VLESS requires a valid UUID."))
        } else Result.success(Unit)
      }
      ProxyProtocol.VMESS -> {
        if (!uuidRegex.matches(config.uuid.trim())) {
          Result.failure(IllegalArgumentException("VMess requires a valid UUID."))
        } else Result.success(Unit)
      }
      ProxyProtocol.SHADOWSOCKS -> {
        val pwd = config.password.ifBlank { config.secret }
        if (config.cipher.isBlank() || pwd.isBlank()) {
          Result.failure(IllegalArgumentException("Shadowsocks requires a cipher method and password."))
        } else Result.success(Unit)
      }
      ProxyProtocol.TROJAN -> {
        if (config.password.isBlank()) {
          Result.failure(IllegalArgumentException("Trojan requires a password."))
        } else Result.success(Unit)
      }
      ProxyProtocol.HYSTERIA2 -> {
        if (config.password.isBlank()) {
          Result.failure(IllegalArgumentException("Hysteria2 requires an auth password."))
        } else Result.success(Unit)
      }
      ProxyProtocol.TUIC -> {
        if (!uuidRegex.matches(config.uuid.trim()) || config.password.isBlank()) {
          Result.failure(IllegalArgumentException("TUIC requires a valid UUID and password."))
        } else Result.success(Unit)
      }
      ProxyProtocol.WIREGUARD -> {
        if (config.wgPrivateKey.isBlank() || config.wgPeerPublicKey.isBlank()) {
          Result.failure(IllegalArgumentException("WireGuard requires private key and peer public key."))
        } else Result.success(Unit)
      }
    }
  }

  fun validateDnsServer(raw: String): Result<String> {
    val clean = raw.trim()
    if (clean.isEmpty()) return Result.failure(IllegalArgumentException("DNS address cannot be empty."))
    if (containsForbiddenScriptMarker(clean)) {
      return Result.failure(IllegalArgumentException("Invalid DNS server address."))
    }
    if (clean.startsWith("https://") || clean.startsWith("tls://")) {
      return runCatching {
        val uri = URI(clean)
        require(!uri.host.isNullOrBlank()) { "DNS URL must include a host." }
        clean
      }
    }
    return if (hostRegex.matches(clean) && clean.length <= 253) Result.success(clean)
    else Result.failure(IllegalArgumentException("Enter a valid DNS IP, hostname, or https:// DoH URL."))
  }

  fun toEncryptedJson(config: ParsedProxyConfig): String {
    return JSONObject().apply {
      put("label", config.label)
      put("protocol", config.protocol.name)
      put("host", config.host)
      put("port", config.port)
      put("username", config.username)
      put("password", config.password)
      put("secret", config.secret)
      put("uuid", config.uuid)
      put("cipher", config.cipher)
      put("alterId", config.alterId)
      put("tlsEnabled", config.tlsEnabled)
      put("serverName", config.serverName)
      put("alpn", config.alpn)
      put("fingerprint", config.fingerprint)
      put("allowInsecure", config.allowInsecure)
      put("transportType", config.transportType)
      put("transportPath", config.transportPath)
      put("transportHost", config.transportHost)
      put("serviceName", config.serviceName)
      put("flow", config.flow)
      put("realityPublicKey", config.realityPublicKey)
      put("realityShortId", config.realityShortId)
      put("obfsType", config.obfsType)
      put("obfsPassword", config.obfsPassword)
      put("congestionControl", config.congestionControl)
      put("udpRelayMode", config.udpRelayMode)
      put("wgPrivateKey", config.wgPrivateKey)
      put("wgPeerPublicKey", config.wgPeerPublicKey)
      put("wgPreSharedKey", config.wgPreSharedKey)
      put("wgLocalAddress", config.wgLocalAddress)
      put("wgMtu", config.wgMtu)
      put("wgReserved", config.wgReserved)
      put("groupName", config.groupName)
      put("sourceType", config.sourceType.name)
    }.toString()
  }

  fun fromEncryptedJson(jsonStr: String): Result<ParsedProxyConfig> = runCatching {
    val obj = JSONObject(jsonStr)
    val protocol = ProxyProtocol.valueOf(obj.getString("protocol"))
    val source = runCatching { ProxySourceType.valueOf(obj.optString("sourceType", "MANUAL")) }
      .getOrDefault(ProxySourceType.MANUAL)
    ParsedProxyConfig(
      label = obj.optString("label"),
      protocol = protocol,
      host = obj.getString("host"),
      port = obj.getInt("port"),
      username = obj.optString("username"),
      password = obj.optString("password"),
      secret = obj.optString("secret"),
      uuid = obj.optString("uuid"),
      cipher = obj.optString("cipher"),
      alterId = obj.optInt("alterId", 0),
      tlsEnabled = obj.optBoolean("tlsEnabled", false),
      serverName = obj.optString("serverName"),
      alpn = obj.optString("alpn"),
      fingerprint = obj.optString("fingerprint"),
      allowInsecure = obj.optBoolean("allowInsecure", false),
      transportType = obj.optString("transportType", "tcp"),
      transportPath = obj.optString("transportPath"),
      transportHost = obj.optString("transportHost"),
      serviceName = obj.optString("serviceName"),
      flow = obj.optString("flow"),
      realityPublicKey = obj.optString("realityPublicKey"),
      realityShortId = obj.optString("realityShortId"),
      obfsType = obj.optString("obfsType"),
      obfsPassword = obj.optString("obfsPassword"),
      congestionControl = obj.optString("congestionControl"),
      udpRelayMode = obj.optString("udpRelayMode"),
      wgPrivateKey = obj.optString("wgPrivateKey"),
      wgPeerPublicKey = obj.optString("wgPeerPublicKey"),
      wgPreSharedKey = obj.optString("wgPreSharedKey"),
      wgLocalAddress = obj.optString("wgLocalAddress", "10.0.0.2/32"),
      wgMtu = obj.optInt("wgMtu", 1420),
      wgReserved = obj.optString("wgReserved"),
      groupName = obj.optString("groupName", "Default").ifBlank { "Default" },
      sourceType = source
    )
  }

  fun toExportText(config: ParsedProxyConfig, includeSecrets: Boolean): String {
    if (!includeSecrets) {
      return buildString {
        appendLine("Label: ${config.label}")
        appendLine("Protocol: ${config.protocol.label}")
        appendLine("Group: ${config.groupName}")
        appendLine("Server: ${config.host}:${config.port}")
        appendLine("Summary: ${config.toNonSensitiveSummary()}")
        append("Credentials: [redacted]")
      }
    }

    val tag = urlEncode(config.label.ifBlank { "${config.protocol.label} ${config.host}" })
    return when (config.protocol) {
      ProxyProtocol.MTPROTO -> "tg://proxy?server=${urlEncode(config.host)}&port=${config.port}&secret=${urlEncode(config.secret)}"
      ProxyProtocol.SOCKS5 -> {
        val auth = if (config.username.isNotBlank()) "${urlEncode(config.username)}:${urlEncode(config.password)}@" else ""
        "socks5://$auth${formatHostForUri(config.host)}:${config.port}#$tag"
      }
      ProxyProtocol.HTTP -> {
        val auth = if (config.username.isNotBlank()) "${urlEncode(config.username)}:${urlEncode(config.password)}@" else ""
        "http://$auth${formatHostForUri(config.host)}:${config.port}#$tag"
      }
      ProxyProtocol.HTTPS -> {
        val auth = if (config.username.isNotBlank()) "${urlEncode(config.username)}:${urlEncode(config.password)}@" else ""
        "https://$auth${formatHostForUri(config.host)}:${config.port}#$tag"
      }
      ProxyProtocol.VLESS -> {
        val q = buildQuery(
          "encryption" to "none",
          "security" to (if (config.realityPublicKey.isNotBlank()) "reality" else if (config.tlsEnabled) "tls" else "none"),
          "type" to config.transportType.ifBlank { "tcp" },
          "sni" to config.serverName,
          "fp" to config.fingerprint,
          "alpn" to config.alpn,
          "flow" to config.flow,
          "pbk" to config.realityPublicKey,
          "sid" to config.realityShortId,
          "path" to config.transportPath,
          "host" to config.transportHost,
          "serviceName" to config.serviceName
        )
        "vless://${urlEncode(config.uuid)}@${formatHostForUri(config.host)}:${config.port}?$q#$tag"
      }
      ProxyProtocol.VMESS -> {
        val json = JSONObject().apply {
          put("v", "2")
          put("ps", config.label)
          put("add", config.host)
          put("port", config.port.toString())
          put("id", config.uuid)
          put("aid", config.alterId.toString())
          put("scy", config.cipher.ifBlank { "auto" })
          put("net", config.transportType.ifBlank { "tcp" })
          put("host", config.transportHost)
          put("path", config.serviceName.ifBlank { config.transportPath })
          put("tls", if (config.tlsEnabled) "tls" else "")
          put("sni", config.serverName)
          put("alpn", config.alpn)
          put("fp", config.fingerprint)
        }.toString()
        "vmess://${Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))}"
      }
      ProxyProtocol.SHADOWSOCKS -> {
        val creds = "${config.cipher.ifBlank { "aes-256-gcm" }}:${config.password.ifBlank { config.secret }}"
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(creds.toByteArray(Charsets.UTF_8))
        "ss://$b64@${formatHostForUri(config.host)}:${config.port}#$tag"
      }
      ProxyProtocol.TROJAN -> {
        val q = buildQuery(
          "security" to "tls",
          "type" to config.transportType.ifBlank { "tcp" },
          "sni" to config.serverName,
          "alpn" to config.alpn,
          "fp" to config.fingerprint,
          "path" to config.transportPath,
          "host" to config.transportHost,
          "serviceName" to config.serviceName
        )
        "trojan://${urlEncode(config.password)}@${formatHostForUri(config.host)}:${config.port}?$q#$tag"
      }
      ProxyProtocol.HYSTERIA2 -> {
        val q = buildQuery(
          "sni" to config.serverName,
          "insecure" to (if (config.allowInsecure) "1" else ""),
          "obfs" to config.obfsType,
          "obfs-password" to config.obfsPassword,
          "alpn" to config.alpn
        )
        "hysteria2://${urlEncode(config.password)}@${formatHostForUri(config.host)}:${config.port}?$q#$tag"
      }
      ProxyProtocol.TUIC -> {
        val q = buildQuery(
          "sni" to config.serverName,
          "alpn" to config.alpn.ifBlank { "h3" },
          "congestion_control" to config.congestionControl.ifBlank { "bbr" },
          "udp_relay_mode" to config.udpRelayMode.ifBlank { "native" },
          "allow_insecure" to (if (config.allowInsecure) "1" else "")
        )
        "tuic://${urlEncode(config.uuid)}:${urlEncode(config.password)}@${formatHostForUri(config.host)}:${config.port}?$q#$tag"
      }
      ProxyProtocol.WIREGUARD -> {
        val q = buildQuery(
          "publickey" to config.wgPeerPublicKey,
          "presharedkey" to config.wgPreSharedKey,
          "address" to config.wgLocalAddress.ifBlank { "10.0.0.2/32" },
          "mtu" to config.wgMtu.toString(),
          "reserved" to config.wgReserved
        )
        "wireguard://${urlEncode(config.wgPrivateKey)}@${formatHostForUri(config.host)}:${config.port}?$q#$tag"
      }
    }
  }

  private fun splitOrDecodeLines(raw: String): List<String> {
    val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.size == 1 && !lines.first().contains("://")) {
      val decoded = decodeBase64Flexible(lines.first())
      if (decoded != null && decoded.contains("://")) {
        return decoded.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
      }
    }
    return lines
  }

  private fun decodeBase64Flexible(raw: String): String? {
    val compact = raw.replace("\\s".toRegex(), "").replace("-", "+").replace("_", "/")
    val padded = when (compact.length % 4) {
      2 -> "$compact=="
      3 -> "$compact="
      else -> compact
    }
    return runCatching {
      String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
    }.getOrNull()
  }

  private fun parseHostPort(hostPort: String): Pair<String, Int> {
    val clean = hostPort.trim()
    return if (clean.startsWith("[")) {
      val endBracket = clean.indexOf(']')
      if (endBracket <= 1) throw IllegalArgumentException("Malformed IPv6 address.")
      val host = clean.substring(1, endBracket)
      val port = clean.substring(endBracket + 1).removePrefix(":").toIntOrNull()
        ?: throw IllegalArgumentException("Missing valid port.")
      host to port
    } else {
      val idx = clean.lastIndexOf(':')
      if (idx <= 0) throw IllegalArgumentException("Missing host:port separator.")
      clean.substring(0, idx) to (clean.substring(idx + 1).toIntOrNull()
        ?: throw IllegalArgumentException("Invalid port number."))
    }
  }

  private fun parseQueryParams(rawQuery: String): Map<String, String> {
    if (rawQuery.isBlank()) return emptyMap()
    return rawQuery.split("&").mapNotNull { pair ->
      val idx = pair.indexOf('=')
      if (idx <= 0) null
      else urlDecode(pair.substring(0, idx)).lowercase() to urlDecode(pair.substring(idx + 1))
    }.toMap()
  }

  private fun buildQuery(vararg pairs: Pair<String, String>): String =
    pairs.filter { it.second.isNotBlank() }.joinToString("&") { "${it.first}=${urlEncode(it.second)}" }

  private fun formatHostForUri(host: String): String =
    if (host.contains(":") && !host.startsWith("[")) "[$host]" else host

  private fun urlDecode(value: String): String =
    URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name())

  private fun urlEncode(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name())

  private fun containsForbiddenScriptMarker(value: String): Boolean {
    if (value.contains('\u0000')) return true
    val lower = value.lowercase()
    return forbiddenScriptMarkers.any { lower.contains(it) }
  }
}
