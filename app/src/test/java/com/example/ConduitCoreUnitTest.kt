package com.example

import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyProtocol
import com.example.domain.util.CredentialValidator
import com.example.domain.util.Formatters
import com.example.domain.util.PathConfinement
import com.example.domain.util.ProxyUriParser
import com.example.domain.util.ScheduleEvaluator
import com.example.security.LogRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

class ConduitCoreUnitTest {

  @Test
  fun logRedactor_scrubsSecretsHashesPhonesAndUriCredentials() {
    val raw = "api_hash=0123456789abcdef0123456789abcdef password=mySecret! auth_code=48291 Bearer abc.def.ghi phone=+14155552671 socks5://alice:s3cr3t@10.0.0.1:1080"
    val redacted = LogRedactor.redact(raw)

    assertFalse(redacted.contains("0123456789abcdef0123456789abcdef"))
    assertFalse(redacted.contains("mySecret!"))
    assertFalse(redacted.contains("48291"))
    assertFalse(redacted.contains("abc.def.ghi"))
    assertFalse(redacted.contains("+14155552671"))
    assertFalse(redacted.contains("alice:s3cr3t"))
    assertTrue(redacted.contains("[REDACTED]"))
  }

  @Test
  fun proxyUriParser_parsesTelegramAndStandardAndTunnelUris() {
    val mtproto = ProxyUriParser.parse("tg://proxy?server=1.2.3.4&port=443&secret=dd0011223344").getOrThrow()
    assertEquals(ProxyProtocol.MTPROTO, mtproto.protocol)
    assertEquals(ProxyCategory.TELEGRAM_PROXY, mtproto.category)
    assertEquals("1.2.3.4", mtproto.host)
    assertEquals(443, mtproto.port)

    val tme = ProxyUriParser.parse("https://t.me/proxy?server=example.org&port=8443&secret=ee11").getOrThrow()
    assertEquals(ProxyProtocol.MTPROTO, tme.protocol)
    assertEquals(8443, tme.port)

    val socks = ProxyUriParser.parse("socks5://user:pass@proxy.local:1080#Home").getOrThrow()
    assertEquals(ProxyProtocol.SOCKS5, socks.protocol)
    assertEquals("user", socks.username)
    assertEquals("pass", socks.secret)
    assertEquals("Home", socks.label)

    val vless = ProxyUriParser.parse("vless://uuid@edge.example.com:443#Edge").getOrThrow()
    assertEquals(ProxyProtocol.VLESS, vless.protocol)
    assertEquals(ProxyCategory.TUNNEL, vless.category)

    assertTrue(ProxyUriParser.parse("ftp://bad.example.com").isFailure)
    assertTrue(ProxyUriParser.parse("   ").isFailure)
  }

  @Test
  fun credentialValidator_validatesApiIdHashHostAndPort() {
    assertTrue(CredentialValidator.validateApiId("123456").isSuccess)
    assertTrue(CredentialValidator.validateApiId("0").isFailure)
    assertTrue(CredentialValidator.validateApiId("abc").isFailure)

    assertTrue(CredentialValidator.validateApiHash("0123456789abcdef0123456789ABCDEF").isSuccess)
    assertTrue(CredentialValidator.validateApiHash("too_short").isFailure)

    assertTrue(CredentialValidator.validateHost("proxy.example.com").isSuccess)
    assertTrue(CredentialValidator.validateHost("").isFailure)

    assertTrue(CredentialValidator.validatePort("443").isSuccess)
    assertTrue(CredentialValidator.validatePort("70000").isFailure)
  }

  @Test
  fun pathConfinement_allowsSafeChildAndRejectsTraversal() {
    val base = File(System.getProperty("java.io.tmpdir"), "conduit_test_root")
    assertTrue(PathConfinement.resolveSafeChild(base, "video.mp4").isSuccess)
    assertTrue(PathConfinement.resolveSafeChild(base, "folder/archive.zip").isSuccess)
    assertTrue(PathConfinement.resolveSafeChild(base, "../escape.txt").isFailure)
    assertTrue(PathConfinement.resolveSafeChild(base, "..").isFailure)
    assertTrue(PathConfinement.resolveSafeChild(base, "").isFailure)
  }

  @Test
  fun scheduleEvaluator_handlesDayAndOvernightWindows() {
    val monday10am = Calendar.getInstance().apply {
      set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
      set(Calendar.HOUR_OF_DAY, 10)
      set(Calendar.MINUTE, 0)
    }.timeInMillis

    val monday2am = Calendar.getInstance().apply {
      set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
      set(Calendar.HOUR_OF_DAY, 2)
      set(Calendar.MINUTE, 0)
    }.timeInMillis

    assertTrue(ScheduleEvaluator.isWindowActiveNow(9 * 60, 12 * 60, 0b0000001, monday10am))
    assertFalse(ScheduleEvaluator.isWindowActiveNow(11 * 60, 12 * 60, 0b0000001, monday10am))
    // Sunday overnight window 23:00 -> 04:00 covers Monday 02:00
    assertTrue(ScheduleEvaluator.isWindowActiveNow(23 * 60, 4 * 60, 0b1000000, monday2am))
    assertFalse(ScheduleEvaluator.isWindowActiveNow(23 * 60, 4 * 60, 0b0000001, monday2am))
  }

  @Test
  fun formatters_formatMetricsAndMasks() {
    assertEquals("0 B", Formatters.formatBytes(0))
    assertEquals("1.0 KB", Formatters.formatBytes(1024))
    assertEquals("Unlimited", Formatters.formatSpeedKbps(0))
    assertEquals("1.0 MB/s", Formatters.formatSpeedKbps(1024))
    assertEquals("01:05", Formatters.formatMinuteOfDay(65))
    assertEquals("Every day", Formatters.formatDaysMask(0b1111111))
    assertEquals("Weekdays", Formatters.formatDaysMask(0b0011111))
    assertEquals("abcd••••wxyz", Formatters.maskApiHash("abcd000011112222333344445555wxyz"))
  }
}
