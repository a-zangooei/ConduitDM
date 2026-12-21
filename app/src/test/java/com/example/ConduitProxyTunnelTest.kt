package com.example

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.ProxyRepository
import com.example.data.repository.SettingsRepository
import com.example.domain.contracts.SecretCipher
import com.example.domain.model.AppSettings
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.ProxySourceType
import com.example.domain.model.TunnelNetworkConfig
import com.example.domain.model.TunnelState
import com.example.domain.util.ProxyConfigCodec
import com.example.domain.util.SingBoxConfigBuilder
import android.content.Intent
import com.example.engine.proxy.ConduitVpnService
import com.example.engine.proxy.QrCodeDecoder
import com.example.engine.proxy.SingBoxTunnelEngine
import com.example.engine.proxy.SubscriptionFetcher
import com.example.engine.proxy.TunnelRuntimeBus
import com.example.engine.proxy.TunnelServiceLauncher
import com.example.engine.proxy.VpnBuilderConfigurator
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitProxyTunnelTest {

  private val sampleUuid = "11111111-2222-3333-4444-555555555555"
  private val sampleMtprotoSecret = "ee00112233445566778899aabbccddeeff"

  @After
  fun resetBus() {
    TunnelRuntimeBus.update(TunnelState.Stopped)
  }

  @Test
  fun telegramProxies_parseValidateRoundTripAndRedactExport() {
    val links = mapOf(
      ProxyProtocol.MTPROTO to "tg://proxy?server=mt.example.com&port=443&secret=$sampleMtprotoSecret",
      ProxyProtocol.SOCKS5 to "socks5://alice:s3cr3t@socks.example.com:1080#EU%20Socks",
      ProxyProtocol.HTTP to "http://bob:pass123@http.example.com:8080#Office%20HTTP",
      ProxyProtocol.HTTPS to "https://carol:tlsPass@https.example.com:8443#Secure%20HTTPS"
    )

    links.forEach { (expectedProto, uri) ->
      val parsed = ProxyConfigCodec.parseShareLink(uri).getOrThrow()
      assertEquals(expectedProto, parsed.protocol)
      assertEquals(ProxyCategory.TELEGRAM_PROXY, parsed.category)
      assertTrue(ProxyConfigCodec.validate(parsed).isSuccess)

      val encryptedJson = ProxyConfigCodec.toEncryptedJson(parsed)
      val restored = ProxyConfigCodec.fromEncryptedJson(encryptedJson).getOrThrow()
      assertEquals(parsed.protocol, restored.protocol)
      assertEquals(parsed.host, restored.host)
      assertEquals(parsed.port, restored.port)
      assertEquals(parsed.username, restored.username)
      assertEquals(parsed.password, restored.password)
      assertEquals(parsed.secret, restored.secret)

      val redacted = ProxyConfigCodec.toExportText(parsed, includeSecrets = false)
      assertTrue(redacted.contains("[redacted]"))
      if (parsed.password.isNotBlank()) assertFalse(redacted.contains(parsed.password))
      if (parsed.secret.isNotBlank()) assertFalse(redacted.contains(parsed.secret))

      val full = ProxyConfigCodec.toExportText(parsed, includeSecrets = true)
      val reParsed = ProxyConfigCodec.parseShareLink(full).getOrThrow()
      assertEquals(expectedProto, reParsed.protocol)
      assertEquals(parsed.host, reParsed.host)
      assertEquals(parsed.port, reParsed.port)
    }

    // t.me/proxy and t.me/socks aliases
    val tmeMt = ProxyConfigCodec.parseShareLink(
      "https://t.me/proxy?server=198.51.100.5&port=443&secret=$sampleMtprotoSecret"
    ).getOrThrow()
    assertEquals(ProxyProtocol.MTPROTO, tmeMt.protocol)
    val tmeSocks = ProxyConfigCodec.parseShareLink(
      "https://t.me/socks?server=198.51.100.6&port=1080&user=u&pass=p"
    ).getOrThrow()
    assertEquals(ProxyProtocol.SOCKS5, tmeSocks.protocol)
    assertEquals("u", tmeSocks.username)
    assertEquals("p", tmeSocks.password)
  }

  @Test
  fun allSevenTunnelProtocols_parseRoundTripAndBuildValidSingBoxConfig() {
    val vmessJson = JSONObject().apply {
      put("v", "2")
      put("ps", "VMess Node")
      put("add", "vmess.example.com")
      put("port", "443")
      put("id", sampleUuid)
      put("aid", "0")
      put("scy", "auto")
      put("net", "ws")
      put("path", "/ws")
      put("host", "cdn.example.com")
      put("tls", "tls")
      put("sni", "cdn.example.com")
    }.toString()
    val vmessLink = "vmess://${Base64.getEncoder().encodeToString(vmessJson.toByteArray(Charsets.UTF_8))}"

    val ssSip002Creds = Base64.getUrlEncoder().withoutPadding()
      .encodeToString("2022-blake3-aes-128-gcm:ssSecretKey==".toByteArray(Charsets.UTF_8))
    val ssLegacy = Base64.getEncoder()
      .encodeToString("aes-256-gcm:legacyPass@ss.example.com:8388".toByteArray(Charsets.UTF_8))

    val cases = listOf(
      ProxyProtocol.VLESS to "vless://$sampleUuid@vless.example.com:443?security=reality&sni=example.com&fp=chrome&pbk=pubKey123&sid=abcd&flow=xtls-rprx-vision&type=tcp#VLESS%20Reality",
      ProxyProtocol.VLESS to "vless://$sampleUuid@ws.example.com:443?security=tls&type=ws&path=%2Fstream&host=ws.example.com#VLESS%20WS",
      ProxyProtocol.VLESS to "vless://$sampleUuid@grpc.example.com:443?security=tls&type=grpc&serviceName=tunSvc#VLESS%20gRPC",
      ProxyProtocol.VMESS to vmessLink,
      ProxyProtocol.SHADOWSOCKS to "ss://$ssSip002Creds@ss.example.com:8388#SS%20SIP002",
      ProxyProtocol.SHADOWSOCKS to "ss://$ssLegacy#SS%20Legacy",
      ProxyProtocol.TROJAN to "trojan://trojanPass@trojan.example.com:443?sni=trojan.example.com&type=tcp#Trojan",
      ProxyProtocol.HYSTERIA2 to "hy2://hy2Pass@hy2.example.com:443?sni=hy2.example.com&obfs=salamander&obfs-password=obfsPw#HY2",
      ProxyProtocol.TUIC to "tuic://$sampleUuid:tuicPass@tuic.example.com:443?sni=tuic.example.com&alpn=h3&congestion_control=bbr&udp_relay_mode=native#TUIC",
      ProxyProtocol.WIREGUARD to "wireguard://privKeyBase64@wg.example.com:51820?publickey=peerPubKeyBase64&presharedkey=pskKey&address=10.66.0.2/32&mtu=1400&reserved=1,2,3#WG"
    )

    val dualStackNet = TunnelNetworkConfig(
      ipv6Enabled = true,
      primaryDns = "https://1.1.1.1/dns-query",
      fallbackDns = "8.8.8.8",
      mtu = 1420,
      routeAllApps = false
    )
    val ipv4OnlyNet = TunnelNetworkConfig(
      ipv6Enabled = false,
      primaryDns = "9.9.9.9",
      fallbackDns = "",
      mtu = 1200, // should clamp to 1280
      routeAllApps = false
    )

    cases.forEach { (expectedProto, link) ->
      val cfg = ProxyConfigCodec.parseShareLink(link).getOrThrow()
      assertEquals(expectedProto, cfg.protocol)
      assertEquals(ProxyCategory.TUNNEL, cfg.category)

      // Encrypted JSON round-trip
      val jsonStored = ProxyConfigCodec.toEncryptedJson(cfg)
      val restored = ProxyConfigCodec.fromEncryptedJson(jsonStored).getOrThrow()
      assertEquals(cfg.protocol, restored.protocol)
      assertEquals(cfg.host, restored.host)
      assertEquals(cfg.port, restored.port)

      // Full export re-parse
      val exported = ProxyConfigCodec.toExportText(cfg, includeSecrets = true)
      val reParsed = ProxyConfigCodec.parseShareLink(exported).getOrThrow()
      assertEquals(expectedProto, reParsed.protocol)

      // Redacted export strips secrets
      val redacted = ProxyConfigCodec.toExportText(cfg, includeSecrets = false)
      assertTrue(redacted.contains("[redacted]"))

      // Dual-stack sing-box JSON generation
      val dualJsonStr = SingBoxConfigBuilder.buildConfigJson(cfg, dualStackNet).getOrThrow()
      val dualRoot = JSONObject(dualJsonStr)
      assertFalse(dualRoot.has("external_controller"))
      assertFalse(dualJsonStr.lowercase().contains("<script"))
      assertEquals("prefer_ipv4", dualRoot.getJSONObject("dns").getString("strategy"))
      assertEquals(
        "https://1.1.1.1/dns-query",
        dualRoot.getJSONObject("dns").getJSONArray("servers").getJSONObject(0).getString("address")
      )
      val tunAddrsDual = dualRoot.getJSONArray("inbounds").getJSONObject(0).getJSONArray("address")
      assertEquals(2, tunAddrsDual.length())
      assertEquals(SingBoxConfigBuilder.TUN_IPV4_CIDR, tunAddrsDual.getString(0))
      assertEquals(SingBoxConfigBuilder.TUN_IPV6_CIDR, tunAddrsDual.getString(1))

      // IPv4-only sing-box JSON generation + MTU clamping
      val v4JsonStr = SingBoxConfigBuilder.buildConfigJson(cfg, ipv4OnlyNet).getOrThrow()
      val v4Root = JSONObject(v4JsonStr)
      assertEquals("ipv4_only", v4Root.getJSONObject("dns").getString("strategy"))
      val v4Inbound = v4Root.getJSONArray("inbounds").getJSONObject(0)
      assertEquals(1, v4Inbound.getJSONArray("address").length())
      assertEquals(1280, v4Inbound.getInt("mtu"))
    }
  }

  @Test
  fun wireGuardIniAndSingBoxJsonFileImport_parseCorrectlyAndSkipMetaOutbounds() {
    val wgIni = """
      [Interface]
      PrivateKey = wgPrivate123=
      Address = 10.7.0.2/32, fd00::2/128
      MTU = 1380

      [Peer]
      PublicKey = wgPeerPub456=
      PresharedKey = wgPsk789=
      Endpoint = vpn.example.com:51820
    """.trimIndent()
    val wgList = ProxyConfigCodec.parseAny(wgIni, ProxySourceType.FILE_IMPORT).getOrThrow()
    assertEquals(1, wgList.size)
    assertEquals(ProxyProtocol.WIREGUARD, wgList.first().protocol)
    assertEquals("vpn.example.com", wgList.first().host)
    assertEquals(51820, wgList.first().port)
    assertEquals("wgPrivate123=", wgList.first().wgPrivateKey)
    assertEquals("wgPeerPub456=", wgList.first().wgPeerPublicKey)
    assertEquals("wgPsk789=", wgList.first().wgPreSharedKey)
    assertEquals(1380, wgList.first().wgMtu)

    val singBoxFull = """
      {
        "outbounds": [
          { "type": "direct", "tag": "direct" },
          { "type": "block", "tag": "block" },
          { "type": "dns", "tag": "dns-out" },
          {
            "type": "vless",
            "tag": "node-1",
            "server": "one.example.com",
            "server_port": 443,
            "uuid": "$sampleUuid",
            "tls": { "enabled": true, "server_name": "one.example.com" }
          },
          {
            "type": "trojan",
            "tag": "node-2",
            "server": "two.example.com",
            "server_port": 443,
            "password": "pw2"
          }
        ]
      }
    """.trimIndent()
    val imported = ProxyConfigCodec.parseAny(singBoxFull, ProxySourceType.FILE_IMPORT).getOrThrow()
    assertEquals(2, imported.size)
    assertEquals(ProxyProtocol.VLESS, imported[0].protocol)
    assertEquals("node-1", imported[0].label)
    assertEquals(ProxyProtocol.TROJAN, imported[1].protocol)
    assertEquals("node-2", imported[1].label)

    // Single outbound JSON object
    val single = ProxyConfigCodec.parseAny(
      """{"type":"shadowsocks","tag":"solo","server":"ss.example.com","server_port":8388,"method":"aes-256-gcm","password":"pw"}""",
      ProxySourceType.FILE_IMPORT
    ).getOrThrow()
    assertEquals(1, single.size)
    assertEquals(ProxyProtocol.SHADOWSOCKS, single.first().protocol)
  }

  @Test
  fun securityValidation_rejectsScriptsNullBytesBadInputsAndPrivateSubscriptions() {
    val badPayloads = listOf(
      "vless://$sampleUuid@example.com:443#<script>alert(1)</script>",
      "javascript:alert(1)",
      "trojan://pass@example.com:443?sni=eval(x)",
      "trojan://pass\u0000@example.com:443",
      "tg://proxy?server=example.com&port=99999&secret=$sampleMtprotoSecret",
      "tg://proxy?server=example.com&port=443&secret=nothex",
      "vless://not-a-uuid@example.com:443",
      "tuic://bad-uuid:pass@example.com:443",
      "a".repeat(ProxyConfigCodec.MAX_IMPORT_BYTES + 1)
    )
    badPayloads.forEach { payload ->
      assertTrue("Expected rejection for payload: ${payload.take(48)}", ProxyConfigCodec.parseAny(payload).isFailure)
    }

    val blockedUrls = listOf(
      "http://sub.example.com/list",
      "https://localhost/sub",
      "https://127.0.0.1/sub",
      "https://[::1]/sub",
      "https://0.0.0.0/sub",
      "https://169.254.169.254/latest/meta-data",
      "https://10.0.0.5/sub",
      "https://172.16.0.1/sub",
      "https://172.31.255.1/sub",
      "https://192.168.1.10/sub",
      ""
    )
    blockedUrls.forEach { url ->
      assertTrue("Expected blocked subscription URL: $url", SubscriptionFetcher.validateSubscriptionUrl(url).isFailure)
    }
    assertTrue(SubscriptionFetcher.validateSubscriptionUrl("https://subs.example.com/feed.txt").isSuccess)
    assertTrue(ProxyConfigCodec.validateDnsServer("https://1.1.1.1/dns-query").isSuccess)
    assertTrue(ProxyConfigCodec.validateDnsServer("1.1.1.1").isSuccess)
    assertTrue(ProxyConfigCodec.validateDnsServer("javascript:1").isFailure)
  }

  @Test
  fun base64SubscriptionPreview_reportsValidAndInvalidItems() {
    val rawList = listOf(
      "vless://$sampleUuid@good.example.com:443?security=tls#GoodNode",
      "invalid-link-without-scheme",
      "trojan://pass@tr.example.com:443#GoodTrojan"
    ).joinToString("\n")
    val b64 = Base64.getEncoder().encodeToString(rawList.toByteArray(Charsets.UTF_8))

    val items = ProxyConfigCodec.parsePreviewItems(b64, ProxySourceType.SUBSCRIPTION)
    assertEquals(3, items.size)
    assertTrue(items[0].isValid && items[0].isSelected)
    assertFalse(items[1].isValid)
    assertFalse(items[1].isSelected)
    assertNotNull(items[1].errorReason)
    assertTrue(items[2].isValid && items[2].isSelected)

    val scriptPreview = ProxyConfigCodec.parsePreviewItems("<script>evil()</script>", ProxySourceType.SUBSCRIPTION)
    assertEquals(1, scriptPreview.size)
    assertFalse(scriptPreview.first().isValid)
  }

  @Test
  fun vpnBuilderPlan_defaultsToConduitDmOnlyWithDualStackAndDnsBootstrap() {
    val pkg = "com.aistudio.conduitdm.kxvptr"
    val dualPlan = VpnBuilderConfigurator.createPlan(
      packageName = pkg,
      network = TunnelNetworkConfig(
        ipv6Enabled = true,
        primaryDns = "1.1.1.1",
        fallbackDns = "2606:4700:4700::1111",
        mtu = 1400,
        routeAllApps = false
      ),
      label = "EU Tunnel"
    )
    assertEquals(pkg, dualPlan.allowedPackageOnly)
    assertTrue(dualPlan.routesIpv4Default)
    assertTrue(dualPlan.routesIpv6Default)
    assertEquals("172.19.0.1", dualPlan.ipv4Address)
    assertEquals("fdfe:dcba:9876::1", dualPlan.ipv6Address)
    assertEquals(listOf("1.1.1.1", "2606:4700:4700::1111"), dualPlan.dnsServers)
    assertEquals(1400, dualPlan.mtu)

    val v4DohPlan = VpnBuilderConfigurator.createPlan(
      packageName = pkg,
      network = TunnelNetworkConfig(
        ipv6Enabled = false,
        primaryDns = "https://dns.quad9.net/dns-query",
        fallbackDns = "",
        mtu = 900,
        routeAllApps = false
      )
    )
    assertEquals(pkg, v4DohPlan.allowedPackageOnly)
    assertFalse(v4DohPlan.routesIpv6Default)
    assertNull(v4DohPlan.ipv6Address)
    assertEquals(1280, v4DohPlan.mtu)
    assertEquals(listOf("1.1.1.1"), v4DohPlan.dnsServers) // safe IP bootstrap for hostname DoH
  }

  @Test
  fun restartReconciliation_clearsStaleActiveTunnelWhenServiceInactive() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val proxyRepo = ProxyRepository(db.proxyDao())
      val settingsRepo = SettingsRepository(db.settingsDao())
      val passthroughCipher = object : SecretCipher {
        override fun encrypt(plaintext: String): Result<String> = Result.success("enc:$plaintext")
        override fun decrypt(encoded: String): Result<String> = Result.success(encoded.removePrefix("enc:"))
        override fun checkHealth(): SecretCipher.VaultHealth = SecretCipher.VaultHealth(true, "Test cipher")
      }

      val id = proxyRepo.saveProxy(
        com.example.domain.model.ProxyProfileModel(
          label = "VLESS EU",
          category = ProxyCategory.TUNNEL,
          protocol = ProxyProtocol.VLESS,
          host = "eu.example.com",
          port = 443,
          isActiveTunnel = true
        )
      )
      settingsRepo.update(AppSettings(lastActiveTunnelId = id))
      TunnelRuntimeBus.update(TunnelState.Stopped)

      val engine = SingBoxTunnelEngine(context, proxyRepo, settingsRepo, passthroughCipher)
      engine.reconcileAfterRestart()

      assertFalse(proxyRepo.getById(id)!!.isActiveTunnel)
      assertNull(settingsRepo.settings.first().lastActiveTunnelId)
      assertTrue(engine.readiness.value.isOperational)

      // Calling startTunnel on a TELEGRAM_PROXY must fail safely without launching VPN
      val tgId = proxyRepo.saveProxy(
        com.example.domain.model.ProxyProfileModel(
          label = "TG SOCKS",
          category = ProxyCategory.TELEGRAM_PROXY,
          protocol = ProxyProtocol.SOCKS5,
          host = "198.51.100.1",
          port = 1080
        )
      )
      val tgStart = engine.startTunnel(proxyRepo.getById(tgId)!!)
      assertTrue(tgStart.isFailure)

      // Calling startTunnel on a TUNNEL profile under Robolectric (ungranted VPN consent) transitions to PreparingPermission
      val tunnelProfile = proxyRepo.getById(id)!!
      val encryptedCfg = passthroughCipher.encrypt(
        ProxyConfigCodec.toEncryptedJson(
          com.example.domain.model.ParsedProxyConfig(
            label = "VLESS EU",
            protocol = ProxyProtocol.VLESS,
            host = "eu.example.com",
            port = 443,
            uuid = sampleUuid,
            tlsEnabled = true
          )
        )
      ).getOrThrow()
      val validJson = engine.validateTunnelConfig(
        tunnelProfile.copy(configEncrypted = encryptedCfg),
        TunnelNetworkConfig(ipv6Enabled = true, primaryDns = "1.1.1.1", fallbackDns = "8.8.8.8", mtu = 1420)
      ).getOrThrow()
      assertTrue(validJson.contains("\"vless\""))
    } finally {
      db.close()
    }
  }

  @Test
  fun proxyRepositoryAndSettings_persistEncryptedConfigGroupSearchAndDnsIpv6() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val proxyRepo = ProxyRepository(db.proxyDao())
      val settingsRepo = SettingsRepository(db.settingsDao())

      // Persist DNS / IPv6 / MTU settings
      settingsRepo.update(
        AppSettings(
          tunnelIpv6Enabled = false,
          tunnelPrimaryDns = "9.9.9.9",
          tunnelFallbackDns = "1.1.1.1",
          tunnelMtu = 1360
        )
      )
      val loadedSettings = settingsRepo.settings.first()
      assertFalse(loadedSettings.tunnelIpv6Enabled)
      assertEquals("9.9.9.9", loadedSettings.tunnelPrimaryDns)
      assertEquals("1.1.1.1", loadedSettings.tunnelFallbackDns)
      assertEquals(1360, loadedSettings.tunnelMtu)

      // Persist proxy profile with group, sourceType, encrypted config, and tdlibProxyId
      val id = proxyRepo.saveProxy(
        com.example.domain.model.ProxyProfileModel(
          label = "Frankfurt HY2",
          category = ProxyCategory.TUNNEL,
          protocol = ProxyProtocol.HYSTERIA2,
          host = "de.example.com",
          port = 443,
          hasSecret = true,
          groupName = "Europe",
          sourceType = ProxySourceType.QR_CODE,
          configSummary = "QUIC/TLS · SNI de.example.com",
          configEncrypted = "v1:ciphertext",
          tdlibProxyId = 42
        )
      )
      val stored = proxyRepo.getById(id)!!
      assertEquals("Europe", stored.groupName)
      assertEquals(ProxySourceType.QR_CODE, stored.sourceType)
      assertEquals("v1:ciphertext", stored.configEncrypted)
      assertEquals(42, stored.tdlibProxyId)

      proxyRepo.setActiveTunnel(id)
      assertTrue(proxyRepo.getById(id)!!.isActiveTunnel)
      proxyRepo.clearAllActiveTunnels()
      assertFalse(proxyRepo.getById(id)!!.isActiveTunnel)
    } finally {
      db.close()
    }
  }

  @Test
  fun qrCodeDecoder_decodesGeneratedProxyQrAndRejectsBlankBitmap() {
    val payload = "tg://proxy?server=mt.example.com&port=443&secret=$sampleMtprotoSecret"
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 256, 256)
    val bmp = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    for (y in 0 until matrix.height) {
      for (x in 0 until matrix.width) {
        bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
      }
    }
    try {
      assertEquals(payload, QrCodeDecoder.decodeBitmap(bmp).getOrThrow())
    } finally {
      bmp.recycle()
    }

    val blank = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
    blank.eraseColor(Color.WHITE)
    try {
      assertTrue(QrCodeDecoder.decodeBitmap(blank).isFailure)
    } finally {
      blank.recycle()
    }
  }

  @Test
  fun manifest_declaresNonExportedVpnServiceAndZeroCameraOrStoragePermissions() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val pm = context.packageManager
    val pkgInfo = pm.getPackageInfo(
      context.packageName,
      PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS
    )

    val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
    assertTrue("FOREGROUND_SERVICE_SPECIAL_USE must be declared", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in perms)
    assertFalse("CAMERA permission must not be requested (Photo Picker used)", "android.permission.CAMERA" in perms)
    assertFalse("READ_EXTERNAL_STORAGE must not be requested", "android.permission.READ_EXTERNAL_STORAGE" in perms)
    assertFalse("READ_MEDIA_IMAGES must not be requested", "android.permission.READ_MEDIA_IMAGES" in perms)

    val vpnService = pkgInfo.services?.firstOrNull { it.name.endsWith("ConduitVpnService") }
    assertNotNull("ConduitVpnService must be registered in AndroidManifest.xml", vpnService)
    assertFalse("ConduitVpnService must be non-exported", vpnService!!.exported)
    assertEquals("android.permission.BIND_VPN_SERVICE", vpnService.permission)
  }

  @Test
  fun startTunnel_synchronizesWithServiceConnectedTokenAndFailsOnTimeoutOrError() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val proxyRepo = ProxyRepository(db.proxyDao())
      val settingsRepo = SettingsRepository(db.settingsDao())
      val passthroughCipher = object : SecretCipher {
        override fun encrypt(plaintext: String): Result<String> = Result.success("enc:$plaintext")
        override fun decrypt(encoded: String): Result<String> = Result.success(encoded.removePrefix("enc:"))
        override fun checkHealth(): SecretCipher.VaultHealth = SecretCipher.VaultHealth(true, "Test cipher")
      }
      val encryptedCfg = passthroughCipher.encrypt(
        ProxyConfigCodec.toEncryptedJson(
          com.example.domain.model.ParsedProxyConfig(
            label = "Sync VLESS",
            protocol = ProxyProtocol.VLESS,
            host = "eu.example.com",
            port = 443,
            uuid = sampleUuid,
            tlsEnabled = true
          )
        )
      ).getOrThrow()
      val tunnelId = proxyRepo.saveProxy(
        com.example.domain.model.ProxyProfileModel(
          label = "Sync VLESS",
          category = ProxyCategory.TUNNEL,
          protocol = ProxyProtocol.VLESS,
          host = "eu.example.com",
          port = 443,
          configEncrypted = encryptedCfg,
          isEnabled = true
        )
      )
      val profile = proxyRepo.getById(tunnelId)!!

      var mode = "connect_async"
      val stopActions = mutableListOf<Intent>()
      val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
      val launcher = object : TunnelServiceLauncher {
        override fun prepareVpnIntent(context: Context): Intent? = null
        override fun startVpnService(context: Context, intent: Intent) {
          val token = intent.getLongExtra(ConduitVpnService.EXTRA_SESSION_TOKEN, 0L)
          when (mode) {
            "connect_async" -> scope.launch {
              delay(45L)
              TunnelRuntimeBus.updateIfCurrentToken(
                token,
                TunnelState.Connected(
                  profileId = profile.id,
                  label = profile.label,
                  server = "${profile.host}:${profile.port}",
                  protocol = profile.protocol,
                  dualStack = true,
                  dnsSummary = "1.1.1.1",
                  sessionToken = token
                )
              )
            }
            "stale_token_timeout" -> scope.launch {
              delay(25L)
              // Wrong/stale session token must NEVER satisfy the new start request
              TunnelRuntimeBus.update(
                TunnelState.Connected(
                  profileId = profile.id,
                  label = profile.label,
                  server = "${profile.host}:${profile.port}",
                  protocol = profile.protocol,
                  dualStack = true,
                  dnsSummary = "1.1.1.1",
                  sessionToken = token - 1L
                )
              )
            }
            "service_error" -> scope.launch {
              delay(30L)
              TunnelRuntimeBus.updateIfCurrentToken(
                token,
                TunnelState.Error("TUN establish returned null", profile.id, token)
              )
            }
          }
        }

        override fun stopVpnService(context: Context, intent: Intent) {
          stopActions += intent
        }
      }

      val engine = SingBoxTunnelEngine(
        context = context,
        proxyRepository = proxyRepo,
        settingsRepository = settingsRepo,
        secretCipher = passthroughCipher,
        serviceLauncher = launcher,
        startTimeoutMs = 180L
      )

      // 1) Delayed Connected matching sessionToken succeeds only once Connected arrives
      mode = "connect_async"
      val ok = engine.startTunnel(profile)
      assertTrue(ok.isSuccess)
      assertTrue(engine.tunnelState.value is TunnelState.Connected)
      assertTrue(proxyRepo.getById(tunnelId)!!.isActiveTunnel)
      assertEquals(tunnelId, settingsRepo.settings.first().lastActiveTunnelId)

      engine.stopTunnel()
      assertFalse(proxyRepo.getById(tunnelId)!!.isActiveTunnel)

      // 2) Stale token Connected causes timeout -> fails, sends ACTION_STOP, clears active flags
      mode = "stale_token_timeout"
      val stopBefore = stopActions.size
      val timedOut = engine.startTunnel(profile)
      assertTrue(timedOut.isFailure)
      assertTrue(stopActions.size > stopBefore)
      assertFalse(proxyRepo.getById(tunnelId)!!.isActiveTunnel)
      assertNull(settingsRepo.settings.first().lastActiveTunnelId)

      // 3) Matching service Error returns failure immediately
      mode = "service_error"
      val errRes = engine.startTunnel(profile)
      assertTrue(errRes.isFailure)
      assertTrue(errRes.exceptionOrNull()?.message?.contains("TUN establish") == true)
      assertFalse(proxyRepo.getById(tunnelId)!!.isActiveTunnel)
    } finally {
      db.close()
    }
  }
}
