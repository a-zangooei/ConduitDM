package com.example.engine

import com.example.domain.contracts.SecretCipher
import java.security.SecureRandom
import java.util.Base64

/**
 * Generates and manages per-account random 32-byte TDLib database encryption keys,
 * wrapped via SecretCipher (Android Keystore AES-256-GCM in production).
 */
class SessionKeyManager(
  private val cipher: SecretCipher,
  private val random: SecureRandom = SecureRandom()
) {
  /**
   * Returns raw 32-byte key plus newly encrypted representation if generated fresh.
   */
  fun getOrGenerateKey(existingEncryptedKey: String?): Result<Pair<ByteArray, String>> {
    if (!existingEncryptedKey.isNullOrBlank()) {
      return cipher.decrypt(existingEncryptedKey).mapCatching { b64 ->
        val decoded = Base64.getDecoder().decode(b64)
        require(decoded.size == KEY_LENGTH_BYTES) { "Invalid stored session key length." }
        decoded to existingEncryptedKey
      }
    }

    val rawKey = ByteArray(KEY_LENGTH_BYTES)
    random.nextBytes(rawKey)
    val b64 = Base64.getEncoder().encodeToString(rawKey)
    return cipher.encrypt(b64).map { encrypted ->
      rawKey to encrypted
    }
  }

  companion object {
    const val KEY_LENGTH_BYTES = 32
  }
}
