package org.itantra.app.transport

import android.content.Context
import java.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class SealedPayload(val iv: String, val ciphertext: String)

/** End-to-end packet sealing. Relays receive only ciphertext and routing metadata. */
class NodeCrypto(
    context: Context? = null,
    identityStore: String = "itantra-crypto",
    keyPairOverride: KeyPair? = null,
) {
    private val keyPair: KeyPair = keyPairOverride ?: loadOrCreate(context, identityStore)
    val publicKey: String = encode(keyPair.public.encoded)

    fun seal(plaintext: String, recipientPublicKey: String, context: String, binary: Boolean = false, stcts: Boolean = false): SealedPayload {
        val recipient = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(recipientPublicKey)))
        val agreement = KeyAgreement.getInstance("ECDH").apply {
            init(keyPair.private)
            doPhase(recipient, true)
        }
        val key = deriveKey(agreement.generateSecret(), context)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(context.toByteArray(StandardCharsets.UTF_8))
        }
        val content = if (stcts) runCatching { org.itantra.stcts.StctsSpeechCodec.encode(plaintext) }.getOrNull() else null
        runCatching {
            if (stcts) android.util.Log.i("ITantraSTCTS", "seal actualStcts=${content != null} ivBytes=12 authenticationTagBytes=16")
        }
        return SealedPayload(encode(iv), encode(cipher.doFinal(content ?: org.itantra.wire.BinarySpeechPayload.encode(plaintext, binary))))
    }

    fun open(payload: SealedPayload, senderPublicKey: String, context: String): String {
        val sender = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(senderPublicKey)))
        val agreement = KeyAgreement.getInstance("ECDH").apply {
            init(keyPair.private)
            doPhase(sender, true)
        }
        val key = deriveKey(agreement.generateSecret(), context)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, decode(payload.iv)))
            updateAAD(context.toByteArray(StandardCharsets.UTF_8))
        }
        val content = cipher.doFinal(decode(payload.ciphertext))
        return if (org.itantra.stcts.StctsSpeechCodec.isPacket(content)) org.itantra.stcts.StctsSpeechCodec.decode(content)
        else org.itantra.wire.BinarySpeechPayload.decode(content)
    }

    private fun deriveKey(sharedSecret: ByteArray, context: String): ByteArray = MessageDigest
        .getInstance("SHA-256")
        .digest(sharedSecret + "iTantra-sealed-v1".toByteArray() + context.toByteArray())

    /** Signs a canonical authentication payload using this device's persistent EC P-256 private key. */
    fun signAuthProof(payload: String): String {
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyPair.private)
            update(payload.toByteArray(StandardCharsets.UTF_8))
        }
        return encode(signature.sign())
    }

    /** Verifies an ECDSA SHA-256 proof signature against the supplied Base64 X.509 EC public key. */
    fun verifyAuthProof(payload: String, signatureBase64: String, signerPublicKeyBase64: String = publicKey): Boolean =
        runCatching {
            val signer = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(signerPublicKeyBase64)))
            val signature = Signature.getInstance("SHA256withECDSA").apply {
                initVerify(signer)
                update(payload.toByteArray(StandardCharsets.UTF_8))
            }
            signature.verify(decode(signatureBase64))
        }.getOrDefault(false)

    private fun loadOrCreate(context: Context?, identityStore: String): KeyPair {
        if (context != null) {
            val preferences = context.getSharedPreferences(identityStore, Context.MODE_PRIVATE)
            val storedPrivateRaw = preferences.getString("ec-private", null)
            val storedPrivate = KeystoreSecretBox.unwrap(storedPrivateRaw)
            val storedPublic = preferences.getString("ec-public", null)
            if (storedPrivate != null && storedPublic != null) {
                runCatching {
                    val factory = KeyFactory.getInstance("EC")
                    val kp = KeyPair(
                        factory.generatePublic(X509EncodedKeySpec(decode(storedPublic))),
                        factory.generatePrivate(PKCS8EncodedKeySpec(decode(storedPrivate))),
                    )
                    if (!KeystoreSecretBox.isWrapped(storedPrivateRaw) && KeystoreSecretBox.isHardwareKeystoreAvailable()) {
                        preferences.edit().putString("ec-private", KeystoreSecretBox.wrap(storedPrivate)).apply()
                    }
                    return kp
                }
            }
            val generated = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
            val encodedPrivate = encode(generated.private.encoded)
            preferences.edit()
                .putString("ec-private", KeystoreSecretBox.wrap(encodedPrivate))
                .putString("ec-public", encode(generated.public.encoded))
                .apply()
            return generated
        }
        return KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    }

    private fun encode(value: ByteArray): String = Base64.getEncoder().encodeToString(value)
    private fun decode(value: String): ByteArray = Base64.getDecoder().decode(value)
}
