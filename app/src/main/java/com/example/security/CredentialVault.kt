package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.domain.contracts.SecretCipher
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware/OS-backed Android Keystore AES-256-GCM vault for encrypting
 * Telegram API Hashes, proxy secrets, and credentials before local persistence.
 * Never logs or exposes plaintext keys.
 */
class CredentialVault(
  private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretCipher {
  private val keyStore: KeyStore by lazy {
    KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
  }

  private fun getOrCreateKey(): SecretKey {
    val existing = keyStore.getKey(keyAlias, null) as? SecretKey
    if (existing != null) return existing

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      keyAlias,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    keyGenerator.init(spec)
    return keyGenerator.generateKey()
  }

  override fun encrypt(plaintext: String): Result<String> = runCatching {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
    val iv = cipher.iv
    val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    val combined = ByteArray(1 + iv.size + ciphertext.size)
    combined[0] = iv.size.toByte()
    System.arraycopy(iv, 0, combined, 1, iv.size)
    System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
    "$FORMAT_PREFIX${Base64.encodeToString(combined, Base64.NO_WRAP)}"
  }

  override fun decrypt(encoded: String): Result<String> = runCatching {
    require(encoded.startsWith(FORMAT_PREFIX)) { "Unsupported ciphertext format." }
    val payload = encoded.removePrefix(FORMAT_PREFIX)
    val combined = Base64.decode(payload, Base64.NO_WRAP)
    val ivLen = combined[0].toInt() and 0xFF
    require(ivLen in 12..16 && combined.size > 1 + ivLen) { "Corrupted ciphertext envelope." }
    val iv = combined.copyOfRange(1, 1 + ivLen)
    val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
    String(cipher.doFinal(ciphertext), Charsets.UTF_8)
  }

  override fun checkHealth(): SecretCipher.VaultHealth {
    return try {
      val roundTrip = encrypt("conduit_vault_probe")
        .mapCatching { decrypt(it).getOrThrow() }
      if (roundTrip.getOrNull() == "conduit_vault_probe") {
        SecretCipher.VaultHealth(isHealthy = true, detail = "Android Keystore AES-256-GCM active")
      } else {
        SecretCipher.VaultHealth(isHealthy = false, detail = "Keystore round-trip mismatch")
      }
    } catch (e: Exception) {
      SecretCipher.VaultHealth(isHealthy = false, detail = "Keystore unavailable: ${e.javaClass.simpleName}")
    }
  }

  companion object {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val DEFAULT_KEY_ALIAS = "conduit_dm_master_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val FORMAT_PREFIX = "v1:"
  }
}
