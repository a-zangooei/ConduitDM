package com.example.domain.util

import com.example.domain.model.ParsedProxyConfig
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.TunnelNetworkConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * Generates validated, script-free sing-box JSON configurations for libbox.
 * Supports all 7 embedded tunnel protocols:
 * VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard.
 *
 * Dual-stack IPv4/IPv6 addressing and custom DNS are applied strictly according
 * to [TunnelNetworkConfig]. No external_controller or script hooks are emitted.
 */
object SingBoxConfigBuilder {

  const val TUN_IPV4_CIDR = "172.19.0.1/30"
  const val TUN_IPV6_CIDR = "fdfe:dcba:9876::1/126"

  fun buildConfigJson(
    profile: ParsedProxyConfig,
    network: TunnelNetworkConfig
  ): Result<String> {
    ProxyConfigCodec.validate(profile).onFailure { return Result.failure(it) }
    val primaryDns = ProxyConfigCodec.validateDnsServer(network.primaryDns).getOrElse {
      return Result.failure(it)
    }
    val fallbackDns = if (network.fallbackDns.isNotBlank()) {
      ProxyConfigCodec.validateDnsServer(network.fallbackDns).getOrElse {
        return Result.failure(it)
      }
    } else ""

    val outbound = buildOutbound(profile)
      ?: return Result.failure(
        IllegalArgumentException("${profile.protocol.label} is a Telegram proxy, not a sing-box tunnel outbound.")
      )

    val root = JSONObject()
    root.put(
      "log",
      JSONObject().apply {
        put("level", "warn")
        put("timestamp", true)
      }
    )

    root.put("dns", buildDnsSection(primaryDns, fallbackDns, network.ipv6Enabled))
    root.put("inbounds", JSONArray().put(buildTunInbound(network)))
    root.put(
      "outbounds",
      JSONArray()
        .put(outbound)
        .put(JSONObject().put("type", "direct").put("tag", "direct"))
        .put(JSONObject().put("type", "block").put("tag", "block"))
        .put(JSONObject().put("type", "dns").put("tag", "dns-out"))
    )
    root.put("route", buildRouteSection())
    return Result.success(root.toString(2))
  }

  private fun buildDnsSection(
    primaryDns: String,
    fallbackDns: String,
    ipv6Enabled: Boolean
  ): JSONObject {
    val servers = JSONArray().apply {
      put(
        JSONObject().apply {
          put("tag", "dns-primary")
          put("address", primaryDns)
          put("detour", "proxy")
        }
      )
      if (fallbackDns.isNotBlank() && fallbackDns != primaryDns) {
        put(
          JSONObject().apply {
            put("tag", "dns-fallback")
            put("address", fallbackDns)
            put("detour", "proxy")
          }
        )
      }
      put(
        JSONObject().apply {
          put("tag", "dns-direct")
          put("address", "local")
          put("detour", "direct")
        }
      )
    }

    return JSONObject().apply {
      put("servers", servers)
      put("strategy", if (ipv6Enabled) "prefer_ipv4" else "ipv4_only")
      put("final", "dns-primary")
      put("independent_cache", true)
    }
  }

  private fun buildTunInbound(network: TunnelNetworkConfig): JSONObject {
    val addresses = JSONArray().put(TUN_IPV4_CIDR)
    if (network.ipv6Enabled) {
      addresses.put(TUN_IPV6_CIDR)
    }
    return JSONObject().apply {
      put("type", "tun")
      put("tag", "tun-in")
      put("address", addresses)
      put("mtu", network.mtu.coerceIn(1280, 1500))
      put("auto_route", true)
      put("strict_route", false)
      put("stack", "system")
      put("sniff", true)
      put("sniff_override_destination", false)
    }
  }

  private fun buildRouteSection(): JSONObject {
    val rules = JSONArray().apply {
      put(
        JSONObject().apply {
          put("protocol", "dns")
          put("outbound", "dns-out")
        }
      )
      put(
        JSONObject().apply {
          put("ip_is_private", true)
          put("outbound", "direct")
        }
      )
    }
    return JSONObject().apply {
      put("auto_detect_interface", true)
      put("rules", rules)
      put("final", "proxy")
    }
  }

  fun buildOutbound(profile: ParsedProxyConfig): JSONObject? {
    return when (profile.protocol) {
      ProxyProtocol.VLESS -> JSONObject().apply {
        put("type", "vless")
        put("tag", "proxy")
        put("server", profile.host)
        put("server_port", profile.port)
        put("uuid", profile.uuid.trim())
        if (profile.flow.isNotBlank()) put("flow", profile.flow.trim())
        put("packet_encoding", "xudp")
        buildTlsObject(profile, forceTls = profile.realityPublicKey.isNotBlank())?.let { put("tls", it) }
        buildTransportObject(profile)?.let { put("transport", it) }
      }

      ProxyProtocol.VMESS -> JSONObject().apply {
        put("type", "vmess")
        put("tag", "proxy")
        put("server", profile.host)
        put("server_port", profile.port)
        put("uuid", profile.uuid.trim())
        put("security", profile.cipher.ifBlank { "auto" })
        put("alter_id", profile.alterId.coerceAtLeast(0))
        buildTlsObject(profile, forceTls = false)?.let { put("tls", it) }
        buildTransportObject(profile)?.let { put("transport", it) }
      }

      ProxyProtocol.SHADOWSOCKS -> JSONObject().apply {
        put("type", "shadowsocks")
        put("tag", "proxy")
        put("server", profile.host)
        put("server_port", profile.port)
        put("method", profile.cipher.ifBlank { "aes-256-gcm" })
        put("password", profile.password.ifBlank { profile.secret })
      }

      ProxyProtocol.TROJAN -> JSONObject().apply {
        put("type", "trojan")
        put("tag", "proxy")
        put("server", profile.host)
        put("server_port", profile.port)
        put("password", profile.password)
        buildTlsObject(profile, forceTls = true)?.let { put("tls", it) }
        buildTransportObject(profile)?.let { put("transport", it) }
      }

      ProxyProtocol.HYSTERIA2 -> JSONObject().apply {
        put("type", "hysteria2")
        put("tag", "proxy")
        put("server", profile.host)
        put("server_port", profile.port)
        put("password", profile.password)
        if (profile.obfsType.isNotBlank()) {
          put(
            "obfs",
            JSONObject().apply {
              put("type", profile.obfsType)
              put("password", profile.obfsPassword)
            }
          )
        }
        buildTlsObject(profile, forceTls = true)?.let { put("tls", it) }
      }

      ProxyProtocol.TUIC -> JSONObject().apply {
        put("type", "tuic")
        put("tag", "proxy")
        put("server", profile.host)
        put("server_port", profile.port)
        put("uuid", profile.uuid.trim())
        put("password", profile.password)
        put("congestion_control", profile.congestionControl.ifBlank { "bbr" })
        put("udp_relay_mode", profile.udpRelayMode.ifBlank { "native" })
        buildTlsObject(profile, forceTls = true, defaultAlpn = listOf("h3"))?.let { put("tls", it) }
      }

      ProxyProtocol.WIREGUARD -> JSONObject().apply {
        put("type", "wireguard")
        put("tag", "proxy")
        put("server", profile.host)
        put("server_port", profile.port)
        val addrs = JSONArray()
        profile.wgLocalAddress.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
          addrs.put(it)
        }
        if (addrs.length() == 0) addrs.put("10.0.0.2/32")
        put("local_address", addrs)
        put("private_key", profile.wgPrivateKey.trim())
        put("peer_public_key", profile.wgPeerPublicKey.trim())
        if (profile.wgPreSharedKey.isNotBlank()) put("pre_shared_key", profile.wgPreSharedKey.trim())
        put("mtu", profile.wgMtu.coerceIn(1280, 1500))
        if (profile.wgReserved.isNotBlank()) {
          val reserved = JSONArray()
          profile.wgReserved.split(",").mapNotNull { it.trim().toIntOrNull() }.forEach { reserved.put(it) }
          if (reserved.length() == 3) put("reserved", reserved)
        }
      }

      ProxyProtocol.MTPROTO, ProxyProtocol.SOCKS5, ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> null
    }
  }

  private fun buildTlsObject(
    profile: ParsedProxyConfig,
    forceTls: Boolean,
    defaultAlpn: List<String> = emptyList()
  ): JSONObject? {
    if (!forceTls && !profile.tlsEnabled) return null
    return JSONObject().apply {
      put("enabled", true)
      val sni = profile.serverName.ifBlank { profile.host }
      put("server_name", sni)
      if (profile.allowInsecure) put("insecure", true)
      val alpnList = profile.alpn.split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { defaultAlpn }
      if (alpnList.isNotEmpty()) {
        put("alpn", JSONArray(alpnList))
      }
      if (profile.fingerprint.isNotBlank()) {
        put(
          "utls",
          JSONObject().apply {
            put("enabled", true)
            put("fingerprint", profile.fingerprint.trim())
          }
        )
      }
      if (profile.realityPublicKey.isNotBlank()) {
        put(
          "reality",
          JSONObject().apply {
            put("enabled", true)
            put("public_key", profile.realityPublicKey.trim())
            if (profile.realityShortId.isNotBlank()) put("short_id", profile.realityShortId.trim())
          }
        )
      }
    }
  }

  private fun buildTransportObject(profile: ParsedProxyConfig): JSONObject? {
    return when (profile.transportType.lowercase()) {
      "ws" -> JSONObject().apply {
        put("type", "ws")
        put("path", profile.transportPath.ifBlank { "/" })
        if (profile.transportHost.isNotBlank()) {
          put("headers", JSONObject().put("Host", profile.transportHost))
        }
      }
      "grpc" -> JSONObject().apply {
        put("type", "grpc")
        put("service_name", profile.serviceName.ifBlank { profile.transportPath })
      }
      "http", "h2" -> JSONObject().apply {
        put("type", "http")
        if (profile.transportHost.isNotBlank()) put("host", JSONArray().put(profile.transportHost))
        if (profile.transportPath.isNotBlank()) put("path", profile.transportPath)
      }
      else -> null
    }
  }
}
