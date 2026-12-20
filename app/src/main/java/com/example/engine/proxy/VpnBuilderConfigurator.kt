package com.example.engine.proxy

import android.net.VpnService
import com.example.domain.model.TunnelNetworkConfig
import com.example.domain.util.SingBoxConfigBuilder
import java.net.InetAddress

/**
 * Pure, testable summary of the TUN interface parameters applied to VpnService.Builder.
 */
data class VpnBuilderPlan(
  val sessionName: String,
  val mtu: Int,
  val ipv4Address: String,
  val ipv4Prefix: Int,
  val ipv6Address: String?,
  val ipv6Prefix: Int?,
  val dnsServers: List<String>,
  val allowedPackageOnly: String?,
  val routesIpv4Default: Boolean,
  val routesIpv6Default: Boolean
)

object VpnBuilderConfigurator {

  private val ipv4Literal = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

  fun createPlan(
    packageName: String,
    network: TunnelNetworkConfig,
    label: String = "Conduit DM Tunnel"
  ): VpnBuilderPlan {
    val (v4Addr, v4Prefix) = splitCidr(SingBoxConfigBuilder.TUN_IPV4_CIDR, "172.19.0.1", 30)
    val (v6Addr, v6Prefix) = if (network.ipv6Enabled) {
      splitCidr(SingBoxConfigBuilder.TUN_IPV6_CIDR, "fdfe:dcba:9876::1", 126)
    } else {
      null to null
    }
    val dnsServers = extractDnsIps(network)
    return VpnBuilderPlan(
      sessionName = label.take(48).ifBlank { "Conduit DM Tunnel" },
      mtu = network.mtu.coerceIn(1280, 1500),
      ipv4Address = v4Addr,
      ipv4Prefix = v4Prefix,
      ipv6Address = v6Addr,
      ipv6Prefix = v6Prefix,
      dnsServers = dnsServers,
      // Default routing: strictly scope traffic to Conduit DM only.
      allowedPackageOnly = if (!network.routeAllApps) packageName else null,
      routesIpv4Default = true,
      routesIpv6Default = network.ipv6Enabled
    )
  }

  fun applyToBuilder(builder: VpnService.Builder, plan: VpnBuilderPlan) {
    builder.setSession(plan.sessionName)
    builder.setMtu(plan.mtu)
    builder.addAddress(plan.ipv4Address, plan.ipv4Prefix)
    if (plan.routesIpv4Default) {
      builder.addRoute("0.0.0.0", 0)
    }
    if (plan.ipv6Address != null && plan.ipv6Prefix != null) {
      builder.addAddress(plan.ipv6Address, plan.ipv6Prefix)
      if (plan.routesIpv6Default) {
        builder.addRoute("::", 0)
      }
    }
    plan.dnsServers.forEach { dns ->
      runCatching { builder.addDnsServer(dns) }
    }
    if (!plan.allowedPackageOnly.isNullOrBlank()) {
      runCatching { builder.addAllowedApplication(plan.allowedPackageOnly) }
    }
    builder.setBlocking(false)
  }

  internal fun extractDnsIps(network: TunnelNetworkConfig): List<String> {
    val candidates = listOf(network.primaryDns, network.fallbackDns)
      .map { it.trim() }
      .filter { it.isNotEmpty() }
    val ips = mutableListOf<String>()
    for (entry in candidates) {
      when {
        ipv4Literal.matches(entry) -> ips.add(entry)
        entry.contains(":") && !entry.contains("://") -> ips.add(entry)
        entry.startsWith("https://") || entry.startsWith("tls://") -> {
          // DoH/DoT resolvers run inside sing-box DNS; keep a safe IP bootstrap on the TUN interface.
          val host = runCatching { java.net.URI(entry).host }.getOrNull().orEmpty()
          if (ipv4Literal.matches(host) || (host.contains(":") && !host.contains(" "))) {
            ips.add(host)
          }
        }
      }
    }
    if (ips.isEmpty()) {
      ips.add("1.1.1.1")
      if (network.ipv6Enabled) ips.add("2606:4700:4700::1111")
    }
    return ips.distinct()
  }

  private fun splitCidr(cidr: String, defaultIp: String, defaultPrefix: Int): Pair<String, Int> {
    val parts = cidr.split("/")
    val ip = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: defaultIp
    val prefix = parts.getOrNull(1)?.toIntOrNull() ?: defaultPrefix
    return ip to prefix
  }

  internal fun isValidIpAddress(raw: String): Boolean =
    runCatching { InetAddress.getByName(raw) }.isSuccess
}
