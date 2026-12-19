package com.example.domain.util

import com.example.domain.model.AppSettings
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverScope
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxySelectionStrategy
import java.util.Locale

data class ScoredProxyCandidate(
  val proxy: ProxyProfileModel,
  val score: Double,
  val confidenceFactor: Double,
  val effectiveLatencyMs: Long
)

sealed interface RotationDecision {
  data class Rotate(val reason: String) : RotationDecision
  data class BlockedByCooldown(val remainingMillis: Long) : RotationDecision
  data object NotRequired : RotationDecision
}

/**
 * Pure, deterministic multi-strategy proxy scoring & anti-flap rotation evaluator.
 * Never picks a proxy solely from a single uncorroborated latency measurement.
 */
object ProxySelectorEngine {

  private const val NEUTRAL_LATENCY_MS = 380L
  private const val SINGLE_SAMPLE_PENALTY_MS = 90L

  fun selectCandidates(
    proxies: List<ProxyProfileModel>,
    settings: AppSettings,
    vpnConsentGranted: Boolean,
    excludeIds: Set<Long> = emptySet(),
    includeUntested: Boolean = true
  ): List<ScoredProxyCandidate> {
    val eligible = proxies.filter { p ->
      p.isEnabled &&
        p.id !in excludeIds &&
        (includeUntested || p.healthStatus != ProxyHealthStatus.UNTESTED) &&
        when (settings.proxyFailoverScope) {
          ProxyFailoverScope.TELEGRAM_ONLY -> p.category == ProxyCategory.TELEGRAM_PROXY
          ProxyFailoverScope.PREFER_TELEGRAM_ALLOW_FALLBACK,
          ProxyFailoverScope.UNIFIED_POOL ->
            p.category == ProxyCategory.TELEGRAM_PROXY || vpnConsentGranted
        }
    }
    if (eligible.isEmpty()) return emptyList()

    val scored = eligible.map { proxy ->
      scoreCandidate(
        proxy = proxy,
        strategy = settings.proxySelectionStrategy,
        preferredGroup = settings.preferredProxyGroup
      )
    }

    return when (settings.proxyFailoverScope) {
      ProxyFailoverScope.PREFER_TELEGRAM_ALLOW_FALLBACK -> {
        val tg = scored.filter { it.proxy.category == ProxyCategory.TELEGRAM_PROXY }
          .sortedByDescending { it.score }
        val tunnels = scored.filter { it.proxy.category == ProxyCategory.TUNNEL }
          .sortedByDescending { it.score }
        tg + tunnels
      }
      ProxyFailoverScope.TELEGRAM_ONLY,
      ProxyFailoverScope.UNIFIED_POOL -> scored.sortedByDescending { it.score }
    }
  }

  fun scoreCandidate(
    proxy: ProxyProfileModel,
    strategy: ProxySelectionStrategy,
    preferredGroup: String
  ): ScoredProxyCandidate {
    val sampleCount = maxOf(
      proxy.latencySamplesCount,
      if (proxy.lastLatencyMs != null) 1 else 0
    )
    // Confidence ramps up cleanly as samples accumulate; a 1-sample probe cannot dominate proven routes.
    val confidence = when {
      sampleCount <= 0 -> 0.30
      sampleCount == 1 -> 0.55
      sampleCount == 2 -> 0.78
      sampleCount < 5 -> 0.90
      else -> 1.0
    }

    val rawLatency = proxy.averageLatencyMs ?: proxy.lastLatencyMs ?: NEUTRAL_LATENCY_MS
    val effectiveLatency = when {
      sampleCount <= 0 -> NEUTRAL_LATENCY_MS
      sampleCount == 1 -> rawLatency + SINGLE_SAMPLE_PENALTY_MS
      else -> rawLatency
    }.coerceAtLeast(1L)

    // Bayesian-smoothed reliability so 0/0 doesn't beat proven 10/10, and 1/1 sits near 66%.
    val bayesianReliability =
      (proxy.successfulConnections + 1.0) / (proxy.totalConnections + 2.0)

    val statusWeight = when (proxy.healthStatus) {
      ProxyHealthStatus.TELEGRAM_VERIFIED -> 1.0
      ProxyHealthStatus.CONFIG_VALID -> 0.85
      ProxyHealthStatus.REACHABLE -> 0.78
      ProxyHealthStatus.UNTESTED -> 0.45
      ProxyHealthStatus.TESTING -> 0.40
      ProxyHealthStatus.ENGINE_PENDING -> 0.10
      ProxyHealthStatus.UNREACHABLE -> 0.05
    }

    val latencyScore = (1000.0 / (effectiveLatency.toDouble() + 50.0)).coerceIn(0.0, 10.0) / 10.0
    val priorityScore = (1.0 - (proxy.failoverPriority.coerceIn(0, 1000) / 1000.0)).coerceIn(0.0, 1.0)
    val groupMatches = preferredGroup.isNotBlank() &&
      proxy.groupName.trim().equals(preferredGroup.trim(), ignoreCase = true)
    val groupBonus = if (groupMatches) 1.0 else 0.0

    val timeoutPenalty = (proxy.consecutiveTimeouts.coerceAtLeast(0) * 0.22).coerceAtMost(0.85)
    val unreachablePenalty = if (proxy.healthStatus == ProxyHealthStatus.UNREACHABLE) 0.75 else 0.0

    val baseComposite =
      (bayesianReliability * 0.40) +
        (latencyScore * confidence * 0.28) +
        (statusWeight * 0.20) +
        (priorityScore * 0.07) +
        (groupBonus * 0.05) -
        timeoutPenalty -
        unreachablePenalty

    val finalScore = when (strategy) {
      ProxySelectionStrategy.AUTO_BEST -> baseComposite * 100.0
      ProxySelectionStrategy.LOWEST_LATENCY -> {
        val healthGate = if (proxy.healthStatus == ProxyHealthStatus.UNREACHABLE) -60.0 else 0.0
        val latComponent = latencyScore * confidence * 70.0
        val stabComponent = bayesianReliability * 20.0 + statusWeight * 10.0
        latComponent + stabComponent - (timeoutPenalty * 50.0) + healthGate
      }
      ProxySelectionStrategy.HIGHEST_RELIABILITY -> {
        val healthGate = if (proxy.healthStatus == ProxyHealthStatus.UNREACHABLE) -60.0 else 0.0
        (bayesianReliability * 70.0) + (statusWeight * 20.0) + (latencyScore * confidence * 10.0) - (timeoutPenalty * 40.0) + healthGate
      }
      ProxySelectionStrategy.MANUAL_PRIORITY -> {
        val healthyTier = if (proxy.healthStatus == ProxyHealthStatus.UNREACHABLE || proxy.consecutiveTimeouts >= 3) 0.0 else 1000.0
        healthyTier - proxy.failoverPriority.coerceIn(0, 999).toDouble() + (statusWeight * 0.5)
      }
      ProxySelectionStrategy.PREFERRED_GROUP -> {
        val tier = if (groupMatches) 500.0 else 0.0
        tier + (baseComposite * 100.0)
      }
    }

    return ScoredProxyCandidate(
      proxy = proxy,
      score = finalScore,
      confidenceFactor = confidence,
      effectiveLatencyMs = effectiveLatency
    )
  }
}

object RotationPolicyEvaluator {

  fun evaluateFailureTrigger(
    settings: AppSettings,
    failureKind: ProxyFailureKind,
    consecutiveTimeouts: Int,
    lastRotationAtMillis: Long?,
    nowMillis: Long
  ): RotationDecision {
    if (!settings.autoFailoverProxy) return RotationDecision.NotRequired

    val shouldRotateForTimeout = failureKind == ProxyFailureKind.TIMEOUT &&
      consecutiveTimeouts >= settings.proxyTimeoutThreshold.coerceAtLeast(1)
    val shouldRotateForFailure = settings.proxyRotationOnFailure &&
      failureKind != ProxyFailureKind.NONE &&
      failureKind != ProxyFailureKind.TIMEOUT
    if (!shouldRotateForTimeout && !shouldRotateForFailure) {
      return RotationDecision.NotRequired
    }

    val cooldownRemaining = remainingCooldownMillis(settings, lastRotationAtMillis, nowMillis)
    if (cooldownRemaining > 0L) {
      return RotationDecision.BlockedByCooldown(cooldownRemaining)
    }

    val reason = when {
      shouldRotateForTimeout -> "Repeated timeouts ($consecutiveTimeouts/${settings.proxyTimeoutThreshold})"
      else -> failureKind.label
    }
    return RotationDecision.Rotate(reason)
  }

  fun evaluatePeriodicTriggers(
    settings: AppSettings,
    activeSessionStartedMillis: Long?,
    bytesSinceLastRotation: Long,
    lastRotationAtMillis: Long?,
    nowMillis: Long
  ): RotationDecision {
    if (!settings.autoFailoverProxy) return RotationDecision.NotRequired

    val intervalDue = settings.proxyRotationIntervalMinutes > 0 &&
      activeSessionStartedMillis != null &&
      (nowMillis - activeSessionStartedMillis) >= settings.proxyRotationIntervalMinutes * 60_000L

    val dataLimitBytes = settings.proxyRotationDataMb.toLong() * 1024L * 1024L
    val dataDue = settings.proxyRotationDataMb > 0 &&
      bytesSinceLastRotation >= dataLimitBytes

    if (!intervalDue && !dataDue) return RotationDecision.NotRequired

    val cooldownRemaining = remainingCooldownMillis(settings, lastRotationAtMillis, nowMillis)
    if (cooldownRemaining > 0L) {
      return RotationDecision.BlockedByCooldown(cooldownRemaining)
    }

    val reason = if (dataDue) {
      "Transferred ${String.format(Locale.US, "%.1f", bytesSinceLastRotation / (1024.0 * 1024.0))} MiB (>= ${settings.proxyRotationDataMb} MiB)"
    } else {
      "Rotation interval (${settings.proxyRotationIntervalMinutes} min) elapsed"
    }
    return RotationDecision.Rotate(reason)
  }

  fun remainingCooldownMillis(
    settings: AppSettings,
    lastRotationAtMillis: Long?,
    nowMillis: Long
  ): Long {
    if (lastRotationAtMillis == null) return 0L
    val cooldownMs = settings.proxyCooldownSeconds.coerceIn(5, 300) * 1000L
    return (cooldownMs - (nowMillis - lastRotationAtMillis)).coerceAtLeast(0L)
  }
}
