package com.example.engine.proxy

import com.example.domain.model.ProxySourceType
import com.example.domain.model.SubscriptionPreviewItem
import com.example.domain.util.ProxyConfigCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL

/**
 * Hardened HTTPS-only subscription fetcher for importing validated proxy/tunnel lists.
 * - Rejects non-HTTPS schemes and loopback/private/link-local targets.
 * - Re-validates every redirect target (max 3 redirects).
 * - Caps response body at 1 MiB and entries at 200 items.
 * - Pure data parsing only; never executes scripts.
 */
object SubscriptionFetcher {

  private const val CONNECT_TIMEOUT_MS = 10_000
  private const val READ_TIMEOUT_MS = 10_000
  private const val MAX_REDIRECTS = 3

  fun validateSubscriptionUrl(rawUrl: String): Result<URI> {
    val clean = rawUrl.trim()
    if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Enter a subscription URL."))
    return runCatching {
      val uri = URI(clean)
      val scheme = uri.scheme?.lowercase()
        ?: throw IllegalArgumentException("Subscription URL must start with https://.")
      if (scheme != "https") {
        throw IllegalArgumentException("Only HTTPS subscription URLs are permitted for security.")
      }
      val host = uri.host?.trim()?.lowercase()
        ?: throw IllegalArgumentException("Subscription URL must include a valid host.")
      if (isBlockedLocalHost(host)) {
        throw IllegalArgumentException("Local, loopback, or private subscription hosts are blocked.")
      }
      uri
    }
  }

  suspend fun fetchAndPreview(rawUrl: String): Result<List<SubscriptionPreviewItem>> = withContext(Dispatchers.IO) {
    val initialUri = validateSubscriptionUrl(rawUrl).getOrElse { return@withContext Result.failure(it) }
    runCatching {
      val body = downloadBounded(initialUri)
      val items = ProxyConfigCodec.parsePreviewItems(body, ProxySourceType.SUBSCRIPTION)
      if (items.isEmpty()) {
        throw IllegalArgumentException("Subscription returned no proxy or tunnel entries.")
      }
      items
    }
  }

  private fun downloadBounded(startUri: URI): String {
    var currentUri = startUri
    repeat(MAX_REDIRECTS + 1) { attempt ->
      val conn = (URL(currentUri.toString()).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        requestMethod = "GET"
        setRequestProperty("User-Agent", "ConduitDM/1.0")
        setRequestProperty("Accept", "text/plain, application/json")
      }
      try {
        val code = conn.responseCode
        if (code in 300..399) {
          if (attempt >= MAX_REDIRECTS) throw IllegalStateException("Too many subscription redirects.")
          val location = conn.getHeaderField("Location")
            ?: throw IllegalStateException("Redirect missing Location header.")
          val nextUri = currentUri.resolve(location)
          currentUri = validateSubscriptionUrl(nextUri.toString()).getOrThrow()
        } else if (code in 200..299) {
          val buffer = ByteArrayOutputStream()
          conn.inputStream.use { input ->
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
              val read = input.read(chunk)
              if (read == -1) break
              total += read
              if (total > ProxyConfigCodec.MAX_IMPORT_BYTES) {
                throw IllegalArgumentException("Subscription exceeds 1 MiB safety limit.")
              }
              buffer.write(chunk, 0, read)
            }
          }
          return buffer.toString(Charsets.UTF_8.name())
        } else {
          throw IllegalStateException("Subscription server returned HTTP $code.")
        }
      } finally {
        conn.disconnect()
      }
    }
    throw IllegalStateException("Subscription fetch aborted.")
  }

  internal fun isBlockedLocalHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".localhost") || host == "127.0.0.1" || host == "::1" || host == "0.0.0.0") {
      return true
    }
    if (host.startsWith("169.254.") || host.startsWith("10.") || host.startsWith("192.168.")) {
      return true
    }
    if (host.startsWith("172.")) {
      val second = host.split(".").getOrNull(1)?.toIntOrNull()
      if (second != null && second in 16..31) return true
    }
    return runCatching {
      val addr = InetAddress.getByName(host)
      addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress
    }.getOrDefault(false)
  }
}
