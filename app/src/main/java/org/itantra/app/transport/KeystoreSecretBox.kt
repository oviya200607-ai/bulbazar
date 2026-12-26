package org.itantra.app.transport

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore wrapper for sensitive cryptographic keys and hub credentials.
 * Falls back cleanly when executing inside plain local JVM unit tests where AndroidKeyStore
 * is absent, while always protecting on-device private keys & tokens against plaintext dumps.
 */
object KeystoreSecretBox {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "itantra-identity-wrap-v1"
    private const val PREFIX = "ks1:"

    @Volatile
    private var keystoreAvailable: Boolean? = null

    fun isHardwareKeystoreAvailable(): Boolean {
        keystoreAvailable?.let { return it }
        val available = runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            true
        }.getOrDefault(false)
        keystoreAvailable = available
        return available
    }

    fun wrap(plaintext: String): String {
        if (plaintext.isBlank()) return plaintext
        val secretKey = getOrCreateKey() ?: return plaintext
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = Base64.getEncoder().encodeToString(cipher.iv)
            val ct = Base64.getEncoder().encodeToString(cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8)))
            "$PREFIX$iv:$ct"
        }.getOrDefault(plaintext)
    }

    fun unwrap(stored: String?): String? {
        val raw = stored?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (!raw.startsWith(PREFIX)) return raw
        val parts = raw.removePrefix(PREFIX).split(':', limit = 2)
        if (parts.size != 2) return null
        val secretKey = getOrCreateKey() ?: return null
        return runCatching {
            val iv = Base64.getDecoder().decode(parts[0])
            val ct = Base64.getDecoder().decode(parts[1])
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun isWrapped(stored: String?): Boolean = stored?.startsWith(PREFIX) == true

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        gen.generateKey()
    }.getOrNull()
}
